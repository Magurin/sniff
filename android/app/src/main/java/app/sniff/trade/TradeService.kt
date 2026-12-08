package app.sniff.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SwapExecuteRequest
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.VoteMessage
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import app.sniff.wallet.WalletMessages
import com.funkatronics.encoders.Base58
import kotlinx.coroutines.CancellationException
import java.util.Base64

/**
 * Vote (`/auth/nonce` → sign message → `/flags`) and buy (balance → `/swap/order` → `signTransactions`
 * → `/swap/execute`). Owner: stream W. Screens (stream U) use [VoteViewModel] / [BuyViewModel], or
 * this class directly.
 *
 * Every failure is a [TradeException] with a user-facing message. Cancellation passes through.
 */
class TradeService(
    private val api: SniffApi,
    private val wallet: WalletGateway,
    private val balances: BalanceSource,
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
     * Checks the wallet can sign swaps and holds enough SOL, then asks the backend for a Jupiter order.
     * Show [BuyQuote.outAmountUi], [BuyQuote.priceImpactText] and [BuyQuote.feeText] before [executeBuy].
     */
    suspend fun quoteBuy(mint: String, lamports: Long): BuyQuote {
        require(lamports > 0) { "lamports must be positive" }
        val session = requireSession()
        if (!session.supportsSignTransactions) {
            throw TradeException(TradeErrorKind.CANT_SIGN_SWAPS, WalletMessages.CANT_SIGN_SWAPS)
        }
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
        if (order.transaction.isBlank()) {
            throw TradeException(TradeErrorKind.FAILED, "Jupiter returned no transaction. Try again.")
        }
        return BuyQuote(mint, lamports, order, balance, clock())
    }

    /**
     * Opens the wallet to sign the quoted transaction exactly as Jupiter built it, then hands it to
     * `/swap/execute` (Jupiter broadcasts). Never retried automatically.
     */
    suspend fun executeBuy(host: ComponentActivity, quote: BuyQuote, onSigned: () -> Unit = {}): BuyResult =
        executeWith(quote, onSigned) { wallet.signTransaction(host, it) }

    /** [executeBuy] without the Android host, for tests. [sign] returns the signed transaction bytes. */
    internal suspend fun executeWith(
        quote: BuyQuote,
        onSigned: () -> Unit = {},
        sign: suspend (ByteArray) -> ByteArray,
    ): BuyResult {
        val unsigned = try {
            Base64.getDecoder().decode(quote.order.transaction)
        } catch (e: IllegalArgumentException) {
            throw TradeException(TradeErrorKind.FAILED, "Jupiter returned a broken transaction. Try again.", e)
        }
        val signed = callWallet { sign(unsigned) }
        verifyOnlySigned(unsigned, signed)
        onSigned()

        val response: SwapExecuteResponse = try {
            api.swapExecute(SwapExecuteRequest(quote.order.requestId, Base64.getEncoder().encodeToString(signed)))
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
                        "check your wallet before buying again.",
                    e,
                )
                ApiErrorCode.INSUFFICIENT_SOL ->
                    TradeException(TradeErrorKind.INSUFFICIENT_SOL, insufficientMessage(quote.lamports, null), e)
                else -> e.toTradeException()
            }
        }
        if (!response.status.equals("Success", ignoreCase = true) || response.signature.isBlank()) {
            throw TradeException(TradeErrorKind.FAILED, "The swap didn't go through (${response.status}).")
        }
        return BuyResult(quote.mint, response.signature, quote.outAmountUi, response.outAmount)
    }

    /** One-shot quote + sign + execute, without showing the quote. Prefer the two-step flow in UI. */
    suspend fun buy(host: ComponentActivity, mint: String, lamports: Long): BuyResult =
        executeBuy(host, quoteBuy(mint, lamports))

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

        internal fun insufficientMessage(lamports: Long, balance: Long?): String {
            val need = "This buy needs ${formatSol(lamports)} SOL plus network fees"
            return if (balance == null) {
                "Not enough SOL. $need. Add SOL to your wallet or pick a smaller amount."
            } else {
                "Not enough SOL. $need; your wallet has ${formatSol(balance)} SOL. " +
                    "Add SOL or pick a smaller amount."
            }
        }

        /**
         * The wallet must only add signatures: the message (what gets executed) must be byte-identical
         * to Jupiter's, and at least one more signature slot must be filled.
         */
        internal fun verifyOnlySigned(unsigned: ByteArray, signed: ByteArray) {
            val ok = try {
                SolanaTransaction.messageOf(unsigned).contentEquals(SolanaTransaction.messageOf(signed)) &&
                    filledSignatures(signed) > filledSignatures(unsigned)
            } catch (_: IllegalArgumentException) {
                false
            }
            if (!ok) {
                throw TradeException(
                    TradeErrorKind.FAILED,
                    "The wallet returned a different transaction than the one quoted. Nothing was sent.",
                )
            }
        }

        private fun filledSignatures(tx: ByteArray): Int {
            val (count, _) = SolanaTransaction.signatureCount(tx)
            return (0 until count).count { i -> SolanaTransaction.signatureAt(tx, i).any { it != 0.toByte() } }
        }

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
