package app.sniff.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.Skr
import app.sniff.core.model.SwapExecuteRequest
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.VoteMessage
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import app.sniff.wallet.WalletMessages
import com.funkatronics.encoders.Base58
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.math.BigInteger
import java.util.Base64

/**
 * A wallet that can sign AND broadcast in one step (MWA `sign_and_send_transactions`). Used only when
 * the wallet lacks `solana:signTransactions` and the route allows it ([BroadcastPlan]).
 */
interface TransactionSender {
    /** Returns the 64-byte transaction signature. After a lost session the transaction may have landed. */
    suspend fun signAndSendTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray
}

/**
 * Vote (`/auth/nonce` → sign message → `/flags`), buy (balance → `/swap/order` → check →
 * `signTransactions` → `/swap/execute`) and sell (holding → `/swap/sell` → check → sign → execute).
 * Screens reach it through `ui/trade/TradeActions`.
 *
 * Every swap transaction passes [TxGuard] (static checks over every instruction with lookup tables
 * resolved, plus a Solana dry run) when quoted, and the static checks again right before the wallet
 * opens; a refusal never opens the wallet. When `/execute`'s answer is lost, the outcome is read
 * from chain ([LandingWatcher]). Every failure is a [TradeException] with a user-facing message.
 * Cancellation passes through.
 */
class TradeService(
    private val api: SniffApi,
    private val wallet: WalletGateway,
    private val balances: BalanceSource,
    private val tokens: TokenBalanceSource = TokenBalanceSource { _, _ -> throw java.io.IOException("no token source") },
    /** Optional: lets us refuse a transaction whose blockhash already expired. Fails open. */
    private val blockHeights: BlockHeightSource? = null,
    /** Lookup tables and simulation for [TxGuard]. Null: lookup-table transactions are refused. */
    chain: ChainReader? = null,
    /** Lets a lost `/execute` answer be resolved on chain. Null: it stays "outcome unknown". */
    statuses: SignatureStatusSource? = null,
    /** Sign-and-send for wallets without `signTransactions`; null when the wallet can't. */
    private val sender: TransactionSender? = wallet as? TransactionSender,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val guard = TxGuard(chain)
    private val watcher = statuses?.let { LandingWatcher(it, blockHeights) }

    // ---------------------------------------------------------------- vote

    /** Signs a vote for [mint] in the wallet and submits it. Returns the updated community counts. */
    suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse =
        castVote(mint, vote) { wallet.signMessage(host, it) }

    /** [vote] without the Android host, so the flow is unit-testable. [sign] returns a 64-byte signature. */
    internal suspend fun castVote(mint: String, vote: Vote, sign: suspend (ByteArray) -> ByteArray): FlagResponse {
        val session = requireSession()
        val nonce = callApi { api.nonce(session.address) }
        val message = VoteMessage.build(mint, vote, nonce.nonce, nonce.issuedAt)
        val signature = callWallet { sign(message.encodeToByteArray()) }
        if (signature.size != SolanaTransaction.SIGNATURE_LEN) {
            throw TradeException(TradeErrorKind.FAILED, "The wallet returned an invalid signature.")
        }
        return callApi {
            api.flag(
                FlagRequest(
                    mint = mint,
                    vote = vote,
                    wallet = session.address,
                    message = message,
                    signature = Base58.encodeToString(signature),
                ),
            )
        }
    }

    // ---------------------------------------------------------------- buy

    /**
     * Checks the wallet can sign swaps and holds enough SOL, asks the backend for a Jupiter order and
     * runs [TxGuard] on it. Show the amounts and [BuyQuote.check] before [executeBuy].
     */
    suspend fun quoteBuy(mint: String, lamports: Long): BuyQuote {
        require(lamports > 0) { "lamports must be positive" }
        val session = requireSwapSession()
        val balance = try {
            balances.balanceLamports(session.address)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // The RPC is only a pre-check; Jupiter checks funds again on /order.
        }
        if (balance != null && balance < lamports + MIN_FEE_LAMPORTS) {
            throw TradeException(TradeErrorKind.INSUFFICIENT_SOL, insufficientMessage(lamports, balance))
        }
        val order = try {
            api.swapOrder(mint, lamports, session.address)
        } catch (e: SniffApiException) {
            throw when (e.code) {
                ApiErrorCode.INSUFFICIENT_SOL ->
                    TradeException(TradeErrorKind.INSUFFICIENT_SOL, insufficientMessage(lamports, balance), e)
                ApiErrorCode.BAD_REQUEST, ApiErrorCode.NOT_FOUND ->
                    TradeException(TradeErrorKind.FAILED, "Jupiter can't route a buy for this token right now.", e)
                else -> e.toTradeException()
            }
        }
        val check = inspect(order, session, SwapSide.BUY, mint, lamports.toString())
        return BuyQuote(mint, lamports, order.withUiAmounts(check.outDecimals), balance, clock(), check)
    }

    /**
     * Checks the quoted transaction again, opens the wallet to sign it exactly as Jupiter built it,
     * then hands it to `/swap/execute` (Jupiter broadcasts), or lets the wallet send it when it can't
     * sign without sending. Never retried automatically.
     */
    suspend fun executeBuy(host: ComponentActivity, quote: BuyQuote, onSigned: () -> Unit = {}): BuyResult =
        executeWith(quote, onSigned, sendWith(host)) { wallet.signTransaction(host, it) }

    /** [executeBuy] without the Android host, for tests. [sign] returns the signed bytes, [send] the signature. */
    internal suspend fun executeWith(
        quote: BuyQuote,
        onSigned: () -> Unit = {},
        send: (suspend (ByteArray) -> ByteArray)? = null,
        sign: suspend (ByteArray) -> ByteArray,
    ): BuyResult {
        val response = signAndExecute(
            quote.order, SwapSide.BUY, quote.mint, quote.inAmountRaw, quote.check, onSigned, sign, send, quote.payMint,
        ) {
            if (quote.paysWithSkr) skrInsufficient(it) else TradeException(TradeErrorKind.INSUFFICIENT_SOL, insufficientMessage(quote.lamports, null), it)
        }
        return BuyResult(quote.mint, response.signature, quote.outAmountUi, response.outAmount)
    }

    /**
     * A buy paid with [skrRaw] raw units of SKR (v1.3 `/swap/order?inputMint=`). Pre-checks the
     * SKR balance on Solana and that some SOL is left for network fees, then runs [TxGuard] with SKR
     * as the input asset: the dry run may take at most [skrRaw] SKR, and SOL only for fees and rent.
     */
    suspend fun quoteBuyWithSkr(mint: String, skrRaw: BigInteger): BuyQuote {
        require(skrRaw.signum() > 0) { "amount must be positive" }
        if (mint == Skr.MINT) throw TradeException(TradeErrorKind.FAILED, "To buy SKR itself, pay with SOL.")
        val session = requireSwapSession()
        val skr = try {
            tokens.tokenBalance(session.address, Skr.MINT)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // Only a pre-check; Jupiter checks funds again on /order.
        }
        if (skr != null && skr.amountRaw < skrRaw) {
            throw TradeException(TradeErrorKind.INSUFFICIENT_SOL, skrInsufficientMessage(skrRaw, skr.amountRaw), title = NOT_ENOUGH_SKR)
        }
        val balance = try {
            balances.balanceLamports(session.address)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (balance != null && balance < MIN_FEE_LAMPORTS) {
            throw TradeException(TradeErrorKind.INSUFFICIENT_SOL, SKR_NEEDS_SOL, title = "Not enough SOL for fees")
        }
        val order = try {
            api.swapOrder(mint, Skr.MINT, skrRaw.toString(), session.address)
        } catch (e: SniffApiException) {
            throw when (e.code) {
                ApiErrorCode.INSUFFICIENT_SOL -> skrInsufficient(e)
                ApiErrorCode.BAD_REQUEST, ApiErrorCode.NOT_FOUND ->
                    TradeException(TradeErrorKind.FAILED, "Paying with SKR isn't available for this token right now. Pay with SOL instead.", e)
                else -> e.toTradeException()
            }
        } catch (e: NotImplementedError) {
            throw TradeException(TradeErrorKind.FAILED, "Paying with SKR isn't available in this build yet.", e)
        }
        val check = inspect(order, session, SwapSide.BUY, mint, skrRaw.toString(), Skr.MINT)
        return BuyQuote(mint, 0L, order.withUiAmounts(check.outDecimals), balance, clock(), check, skrRaw = skrRaw)
    }

    /** One-shot quote + sign + execute, without showing the quote. Prefer the two-step flow in UI. */
    suspend fun buy(host: ComponentActivity, mint: String, lamports: Long): BuyResult =
        executeBuy(host, quoteBuy(mint, lamports))

    // ---------------------------------------------------------------- sell

    /** What the connected wallet holds of [mint], read from Solana RPC. */
    suspend fun holding(mint: String): TokenBalance {
        val session = requireSession()
        return try {
            tokens.tokenBalance(session.address, mint)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw TradeException(TradeErrorKind.FAILED, "Couldn't read your token balance from Solana. Try again.", e)
        }
    }

    /**
     * Asks the backend for a Jupiter order selling [amountRaw] units of [mint] for SOL and runs
     * [TxGuard] on it. Jupiter checks the balance; insufficient funds come back as information.
     */
    suspend fun quoteSell(mint: String, amountRaw: BigInteger): SellQuote {
        require(amountRaw.signum() > 0) { "amount must be positive" }
        val session = requireSwapSession()
        val order = try {
            api.swapSell(mint, amountRaw.toString(), session.address)
        } catch (e: SniffApiException) {
            throw when (e.code) {
                ApiErrorCode.INSUFFICIENT_SOL -> sellInsufficient(e)
                ApiErrorCode.BAD_REQUEST, ApiErrorCode.NOT_FOUND ->
                    TradeException(TradeErrorKind.FAILED, "Jupiter can't route a sell for this token right now.", e)
                else -> e.toTradeException()
            }
        } catch (e: NotImplementedError) {
            throw TradeException(TradeErrorKind.FAILED, "Selling isn't available in this build yet.", e)
        }
        val check = inspect(order, session, SwapSide.SELL, mint, amountRaw.toString())
        return SellQuote(mint, amountRaw, order.withUiAmounts(check.outDecimals), clock(), check)
    }

    suspend fun executeSell(host: ComponentActivity, quote: SellQuote, onSigned: () -> Unit = {}): SellResult =
        executeSellWith(quote, onSigned, sendWith(host)) { wallet.signTransaction(host, it) }

    /** [executeSell] without the Android host, for tests. */
    internal suspend fun executeSellWith(
        quote: SellQuote,
        onSigned: () -> Unit = {},
        send: (suspend (ByteArray) -> ByteArray)? = null,
        sign: suspend (ByteArray) -> ByteArray,
    ): SellResult {
        val response = signAndExecute(
            quote.order, SwapSide.SELL, quote.mint, quote.amountRaw.toString(), quote.check, onSigned, sign, send, insufficient = ::sellInsufficient,
        )
        return SellResult(quote.mint, response.signature, quote.outSolUi, response.outAmount)
    }

    // ---------------------------------------------------------------- shared swap path

    private suspend fun inspect(
        order: SwapOrderResponse,
        session: WalletSession,
        side: SwapSide,
        mint: String,
        inAmount: String,
        payMint: String = PreSignCheck.WSOL_MINT,
    ): TxCheck {
        val check = guard.inspect(decode(order), walletKey(session), side, mint, order, inAmount, payMint)
        return check.copy(broadcast = BroadcastPlan.decide(session.supportsSignTransactions, sender != null, order.router, check))
    }

    private fun sendWith(host: ComponentActivity): (suspend (ByteArray) -> ByteArray)? =
        sender?.let { s -> { tx: ByteArray -> s.signAndSendTransaction(host, tx) } }

    /**
     * Check → expiry → wallet signs → post-sign check → `/swap/execute` (or the wallet sends). The
     * wallet is only opened after the checks pass; after it returns nothing is retried.
     */
    private suspend fun signAndExecute(
        order: SwapOrderResponse,
        side: SwapSide,
        mint: String,
        inAmount: String,
        previous: TxCheck?,
        onSigned: () -> Unit,
        sign: suspend (ByteArray) -> ByteArray,
        send: (suspend (ByteArray) -> ByteArray)?,
        payMint: String = PreSignCheck.WSOL_MINT,
        insufficient: (SniffApiException) -> TradeException,
    ): SwapExecuteResponse {
        val session = requireSwapSession()
        val unsigned = decode(order)
        val check = guard.recheck(unsigned, walletKey(session), side, mint, order, inAmount, previous, payMint)
        val broadcast = BroadcastPlan.decide(session.supportsSignTransactions, send != null, order.router, check)
        refuseIfExpired(order)
        val again = if (side == SwapSide.BUY) "buying" else "selling"

        if (broadcast == Broadcast.WALLET) return sendFromWallet(unsigned, order, again, onSigned, send!!)

        val signed = callWallet { sign(unsigned) }
        PreSignCheck.verifySigned(unsigned, signed, check.walletSlot)
        onSigned()

        val response: SwapExecuteResponse = try {
            api.swapExecute(SwapExecuteRequest(order.requestId, Base64.getEncoder().encodeToString(signed)))
        } catch (e: SniffApiException) {
            when (e.code) {
                ApiErrorCode.SWAP_FAILED -> throw TradeException(
                    TradeErrorKind.FAILED,
                    "The swap didn't go through: ${e.message}. Get a new quote to try again.",
                    e,
                )
                ApiErrorCode.NETWORK, ApiErrorCode.UPSTREAM -> return resolveLost(signed, order, again, e)
                ApiErrorCode.INSUFFICIENT_SOL -> throw insufficient(e)
                else -> throw e.toTradeException()
            }
        }
        if (!response.status.equals("Success", ignoreCase = true) || response.signature.isBlank()) {
            throw TradeException(TradeErrorKind.FAILED, "The swap didn't go through (${response.status}).")
        }
        return response
    }

    /**
     * `/execute`'s answer was lost. The transaction id is the first signature: ours when the wallet pays
     * the fee. Watch the chain for it until its blockhash expires; Jupiter Z (maker signs slot 0 at
     * execute) can't be looked up, so it stays unknown.
     */
    private suspend fun resolveLost(signed: ByteArray, order: SwapOrderResponse, again: String, cause: Exception): SwapExecuteResponse {
        val signature = SolanaTransaction.signatureAt(signed, 0).takeIf { sig -> sig.any { it != 0.toByte() } }?.toBase58()
        val w = watcher
        if (signature == null || w == null) throw lostConnection(again, signature, cause)
        return landed(w.await(signature, order.lastValidBlockHeight.toLongOrNull()?.takeIf { it > 0 }), again, cause)
    }

    /** The wallet signs and broadcasts; we only learn the signature, then watch the chain. */
    private suspend fun sendFromWallet(
        unsigned: ByteArray,
        order: SwapOrderResponse,
        again: String,
        onSigned: () -> Unit,
        send: suspend (ByteArray) -> ByteArray,
    ): SwapExecuteResponse {
        val raw = callWallet(sending = true) { send(unsigned) }
        onSigned()
        if (raw.size != SolanaTransaction.SIGNATURE_LEN) {
            throw TradeException(
                TradeErrorKind.OUTCOME_UNKNOWN,
                "Your wallet sent the swap but returned an unreadable signature. Check your wallet before $again again.",
            )
        }
        val signature = raw.toBase58()
        val w = watcher ?: throw TradeException(
            TradeErrorKind.OUTCOME_UNKNOWN,
            "Your wallet sent the swap; it isn't confirmed yet. Check it before $again again: ${solscanTxUrl(signature)}",
        )
        return landed(w.await(signature, order.lastValidBlockHeight.toLongOrNull()?.takeIf { it > 0 }), again, null)
    }

    private fun landed(landing: Landing, again: String, cause: Exception?): SwapExecuteResponse = when (landing) {
        is Landing.Landed -> SwapExecuteResponse("Success", landing.signature, null)
        is Landing.FailedOnChain -> throw TradeException(
            TradeErrorKind.FAILED,
            "The swap reached Solana but failed, so nothing was swapped; only the network fee was spent. " +
                "Get a new quote to try again. ${solscanTxUrl(landing.signature)}",
            cause,
            title = "Swap failed",
        )
        is Landing.NotLanded -> throw TradeException(
            TradeErrorKind.FAILED,
            "The swap didn't reach Solana before the quote expired, so nothing was swapped. Get a new quote to try again.",
            cause,
            title = "Swap not sent",
        )
        is Landing.Unknown -> throw lostConnection(again, landing.signature, cause)
    }

    private fun lostConnection(again: String, signature: String?, cause: Exception?) = TradeException(
        TradeErrorKind.OUTCOME_UNKNOWN,
        "We lost the connection while the swap was sent. It may have gone through: " +
            "check your wallet before $again again." + (signature?.let { " ${solscanTxUrl(it)}" } ?: ""),
        cause,
    )

    /** Refuses when the chain is already past the order's `lastValidBlockHeight`. Unknown height = go on. */
    private suspend fun refuseIfExpired(order: SwapOrderResponse) {
        val source = blockHeights ?: return
        val lastValid = order.lastValidBlockHeight.toLongOrNull()?.takeIf { it > 0 } ?: return
        val height = try {
            withTimeoutOrNull(BLOCK_HEIGHT_TIMEOUT_MS) { source.blockHeight() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return
        if (height > lastValid) {
            throw TradeException(
                TradeErrorKind.FAILED,
                "This quote expired before signing. Nothing was signed. Get a new quote to try again.",
                title = "Quote expired",
            )
        }
    }

    private fun decode(order: SwapOrderResponse): ByteArray {
        if (order.transaction.isBlank()) {
            throw TradeException(TradeErrorKind.FAILED, "Jupiter returned no transaction. Try again.")
        }
        return try {
            Base64.getDecoder().decode(order.transaction)
        } catch (e: IllegalArgumentException) {
            throw TradeException(TradeErrorKind.FAILED, "Jupiter returned a broken transaction. Try again.", e)
        }
    }

    private fun walletKey(session: WalletSession): ByteArray =
        session.publicKey.takeIf { it.size == SolanaMessage.KEY_LEN } ?: Base58.decode(session.address)

    // ---------------------------------------------------------------- helpers

    private suspend fun requireSession(): WalletSession =
        wallet.session.value
            ?: try {
                wallet.restore()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            ?: throw TradeException(TradeErrorKind.NOT_CONNECTED, WalletMessages.NOT_CONNECTED)

    /** A session that can swap at all: sign-only, or sign-and-send (route permitting, see [BroadcastPlan]). */
    private suspend fun requireSwapSession(): WalletSession {
        val session = requireSession()
        if (!session.supportsSignTransactions && sender == null) {
            throw TradeException(TradeErrorKind.CANT_SIGN_SWAPS, WalletMessages.CANT_SIGN_SWAPS)
        }
        return session
    }

    private inline fun <T> callApi(block: () -> T): T = try {
        block()
    } catch (e: SniffApiException) {
        throw e.toTradeException()
    }

    /** [sending]: the wallet broadcasts, so a dropped session may still have sent the transaction. */
    private inline fun <T> callWallet(sending: Boolean = false, block: () -> T): T = try {
        block()
    } catch (e: WalletException) {
        val kind = when (e.kind) {
            WalletErrorKind.DECLINED, WalletErrorKind.CANCELLED -> TradeErrorKind.DECLINED
            WalletErrorKind.SESSION_CLOSED -> if (sending) TradeErrorKind.OUTCOME_UNKNOWN else TradeErrorKind.FAILED
            else -> TradeErrorKind.FAILED
        }
        throw TradeException(kind, e.message ?: "The wallet couldn't complete the request.", e)
    }

    companion object {
        /**
         * Lamports kept aside for the base network fee in the local pre-check. Deliberately small:
         * rent for a new token account and priority fees are checked by Jupiter (INSUFFICIENT_SOL).
         */
        const val MIN_FEE_LAMPORTS = 10_000L

        /** How long we wait for the block height before opening the wallet anyway. */
        const val BLOCK_HEIGHT_TIMEOUT_MS = 2_500L

        internal fun insufficientMessage(lamports: Long, balance: Long?): String {
            val need = "This buy needs ${formatSol(lamports)} SOL plus network fees"
            return if (balance == null) {
                "Not enough SOL. $need. Add SOL to your wallet or pick a smaller amount."
            } else {
                "Not enough SOL. $need; your wallet has ${formatSol(balance)} SOL. " +
                    "Add SOL or pick a smaller amount."
            }
        }

        private const val NOT_ENOUGH_SKR = "Not enough SKR"
        private const val SKR_NEEDS_SOL =
            "Paying with SKR still needs a little SOL for network fees. Add some SOL, then try again. Nothing was sent."

        internal fun skrInsufficientMessage(need: BigInteger, have: BigInteger): String =
            "This buy needs ${rawToUi(need, Skr.DECIMALS)} SKR; your wallet has ${rawToUi(have, Skr.DECIMALS)} SKR. " +
                "Pick a smaller amount or pay with SOL."

        /** The backend's message says which asset is short (SKR, or SOL for fees). */
        internal fun skrInsufficient(e: SniffApiException): TradeException = TradeException(
            TradeErrorKind.INSUFFICIENT_SOL,
            (e.message?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }?.let { "$it." }
                ?: "Your wallet doesn't have enough SKR, or enough SOL for network fees.") +
                " Nothing was sent.",
            e,
            title = "Can't pay this amount in SKR",
        )

        /** The backend's message says which asset is short (the token, or SOL for fees). */
        internal fun sellInsufficient(e: SniffApiException): TradeException = TradeException(
            TradeErrorKind.INSUFFICIENT_SOL,
            (e.message?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }?.let { "$it." }
                ?: "Your wallet doesn't have enough of this token, or enough SOL for network fees.") +
                " Nothing was sent.",
            e,
            title = "Can't sell this amount",
        )

        internal fun SniffApiException.toTradeException(): TradeException = when (code) {
            ApiErrorCode.RATE_LIMITED -> TradeException(
                TradeErrorKind.RATE_LIMITED,
                retryAfterSec?.let { "Too many requests. Try again in $it s." } ?: "Too many requests. Try again shortly.",
                this,
            )
            ApiErrorCode.INVALID_SIGNATURE -> TradeException(
                TradeErrorKind.FAILED,
                "The server didn't accept the signature (the request may have expired). Try again.",
                this,
            )
            ApiErrorCode.NETWORK -> TradeException(
                TradeErrorKind.FAILED,
                "Can't reach the Sniff server. Check your connection and try again.",
                this,
            )
            ApiErrorCode.UPSTREAM -> TradeException(
                TradeErrorKind.FAILED,
                "A data provider didn't respond. Try again in a moment.",
                this,
            )
            ApiErrorCode.INSUFFICIENT_SOL ->
                TradeException(TradeErrorKind.INSUFFICIENT_SOL, "Not enough SOL for this buy and network fees.", this)
            else -> TradeException(TradeErrorKind.FAILED, message ?: "Something went wrong. Try again.", this)
        }
    }
}
