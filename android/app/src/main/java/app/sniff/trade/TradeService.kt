package app.sniff.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SniffApiException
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
 * Vote (`/auth/nonce` → sign message → `/flags`), buy (balance → `/swap/order` → check →
 * `signTransactions` → `/swap/execute`) and sell (holding → `/swap/sell` → check → sign → execute).
 * Screens reach it through `ui/trade/TradeActions`.
 *
 * Every swap transaction passes [PreSignCheck] when quoted and again right before the wallet opens;
 * a refusal never opens the wallet. Every failure is a [TradeException] with a user-facing message.
 * Cancellation passes through.
 */
class TradeService(
    private val api: SniffApi,
    private val wallet: WalletGateway,
    private val balances: BalanceSource,
    private val tokens: TokenBalanceSource = TokenBalanceSource { _, _ -> throw java.io.IOException("no token source") },
    /** Optional: lets us refuse a transaction whose blockhash already expired. Fails open. */
    private val blockHeights: BlockHeightSource? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {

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
     * runs [PreSignCheck] on it. Show the amounts and [BuyQuote.check] before [executeBuy].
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
        val check = PreSignCheck.check(decode(order), walletKey(session), SwapSide.BUY, mint, order, lamports.toString())
        return BuyQuote(mint, lamports, order, balance, clock(), check)
    }

    /**
     * Checks the quoted transaction again, opens the wallet to sign it exactly as Jupiter built it,
     * then hands it to `/swap/execute` (Jupiter broadcasts). Never retried automatically.
     */
    suspend fun executeBuy(host: ComponentActivity, quote: BuyQuote, onSigned: () -> Unit = {}): BuyResult =
        executeWith(quote, onSigned) { wallet.signTransaction(host, it) }

    /** [executeBuy] without the Android host, for tests. [sign] returns the signed transaction bytes. */
    internal suspend fun executeWith(
        quote: BuyQuote,
        onSigned: () -> Unit = {},
        sign: suspend (ByteArray) -> ByteArray,
    ): BuyResult {
        val response = signAndExecute(quote.order, SwapSide.BUY, quote.mint, quote.lamports.toString(), onSigned, sign) {
            TradeException(TradeErrorKind.INSUFFICIENT_SOL, insufficientMessage(quote.lamports, null), it)
        }
        return BuyResult(quote.mint, response.signature, quote.outAmountUi, response.outAmount)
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
     * [PreSignCheck] on it. Jupiter checks the balance; insufficient funds come back as information.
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
        val check = PreSignCheck.check(decode(order), walletKey(session), SwapSide.SELL, mint, order, amountRaw.toString())
        return SellQuote(mint, amountRaw, order, clock(), check)
    }

    suspend fun executeSell(host: ComponentActivity, quote: SellQuote, onSigned: () -> Unit = {}): SellResult =
        executeSellWith(quote, onSigned) { wallet.signTransaction(host, it) }

    /** [executeSell] without the Android host, for tests. */
    internal suspend fun executeSellWith(
        quote: SellQuote,
        onSigned: () -> Unit = {},
        sign: suspend (ByteArray) -> ByteArray,
    ): SellResult {
        val response = signAndExecute(quote.order, SwapSide.SELL, quote.mint, quote.amountRaw.toString(), onSigned, sign, ::sellInsufficient)
        return SellResult(quote.mint, response.signature, quote.outSolUi, response.outAmount)
    }

    // ---------------------------------------------------------------- shared swap path

    /**
     * Check → expiry → wallet signs → post-sign check → `/swap/execute`. The wallet is only opened
     * after both checks pass; after it returns nothing is retried.
     */
    private suspend fun signAndExecute(
        order: SwapOrderResponse,
        side: SwapSide,
        mint: String,
        inAmount: String,
        onSigned: () -> Unit,
        sign: suspend (ByteArray) -> ByteArray,
        insufficient: (SniffApiException) -> TradeException,
    ): SwapExecuteResponse {
        val session = requireSwapSession()
        val unsigned = decode(order)
        val check = PreSignCheck.check(unsigned, walletKey(session), side, mint, order, inAmount)
        refuseIfExpired(order)

        val signed = callWallet { sign(unsigned) }
        PreSignCheck.verifySigned(unsigned, signed, check.walletSlot)
        onSigned()

        val again = if (side == SwapSide.BUY) "buying" else "selling"
        val response: SwapExecuteResponse = try {
            api.swapExecute(SwapExecuteRequest(order.requestId, Base64.getEncoder().encodeToString(signed)))
        } catch (e: SniffApiException) {
            throw when (e.code) {
                ApiErrorCode.SWAP_FAILED -> TradeException(
                    TradeErrorKind.FAILED,
                    "The swap didn't go through: ${e.message}. Get a new quote to try again.",
                    e,
                )
                ApiErrorCode.NETWORK, ApiErrorCode.UPSTREAM -> TradeException(
                    TradeErrorKind.OUTCOME_UNKNOWN,
                    "We lost the connection while the swap was sent. It may have gone through: " +
                        "check your wallet before $again again.",
                    e,
                )
                ApiErrorCode.INSUFFICIENT_SOL -> insufficient(e)
                else -> e.toTradeException()
            }
        }
        if (!response.status.equals("Success", ignoreCase = true) || response.signature.isBlank()) {
            throw TradeException(TradeErrorKind.FAILED, "The swap didn't go through (${response.status}).")
        }
        return response
    }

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

    private suspend fun requireSwapSession(): WalletSession {
        val session = requireSession()
        if (!session.supportsSignTransactions) {
            throw TradeException(TradeErrorKind.CANT_SIGN_SWAPS, WalletMessages.CANT_SIGN_SWAPS)
        }
        return session
    }

    private inline fun <T> callApi(block: () -> T): T = try {
        block()
    } catch (e: SniffApiException) {
        throw e.toTradeException()
    }

    private inline fun <T> callWallet(block: () -> T): T = try {
        block()
    } catch (e: WalletException) {
        val kind = when (e.kind) {
            WalletErrorKind.DECLINED, WalletErrorKind.CANCELLED -> TradeErrorKind.DECLINED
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
