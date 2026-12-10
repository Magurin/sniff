package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import app.sniff.trade.BuyQuote
import app.sniff.trade.BuyResult
import app.sniff.trade.SellQuote
import app.sniff.trade.SellResult
import app.sniff.trade.TokenBalance
import app.sniff.trade.TradeErrorKind
import app.sniff.trade.TradeException
import app.sniff.trade.TradeService
import app.sniff.ui.components.UiError
import app.sniff.ui.components.toUiError
import kotlinx.coroutines.flow.StateFlow
import java.math.BigInteger

/**
 * Everything the buy, sell and vote screens need from the wallet side. The screens only call
 * this; [DefaultTradeActions] forwards to [TradeService] and [WalletGateway].
 *
 * Methods throw [app.sniff.trade.TradeException], [app.sniff.core.model.SniffApiException] or
 * [app.sniff.core.model.WalletException]; screens map them with [toTradeUiError].
 */
interface TradeActions {
    val session: StateFlow<WalletSession?>

    suspend fun connect(host: ComponentActivity): WalletSession

    /** Preview of a buy: SOL pre-check, Jupiter order, pre-sign check. Needs a connected wallet. */
    suspend fun quote(mint: String, lamports: Long): BuyQuote

    /**
     * Signs the last quote shown for this mint and amount (re-quotes if it expired) → execute.
     * [onSigned] runs once the wallet has signed, while the swap is being sent and confirmed.
     */
    suspend fun buy(host: ComponentActivity, mint: String, lamports: Long, onSigned: () -> Unit = {}): BuyResult

    /**
     * Preview of a buy paid with [skrRaw] raw SKR units: SKR pre-check, Jupiter order with
     * `inputMint` = SKR, pre-sign check with SKR as the input asset.
     */
    suspend fun quoteSkr(mint: String, skrRaw: BigInteger): BuyQuote =
        throw TradeException(TradeErrorKind.FAILED, "Paying with SKR isn't available.")

    /** [buy], paid with SKR: signs the last SKR quote shown for this mint and amount (re-quotes if it expired). */
    suspend fun buySkr(host: ComponentActivity, mint: String, skrRaw: BigInteger, onSigned: () -> Unit = {}): BuyResult =
        throw TradeException(TradeErrorKind.FAILED, "Paying with SKR isn't available.")

    /** What the connected wallet holds of [mint]. */
    suspend fun holding(mint: String): TokenBalance

    /** Preview of a sell of [amountRaw] units: Jupiter order and pre-sign check. */
    suspend fun quoteSell(mint: String, amountRaw: BigInteger): SellQuote

    /** Signs the last sell quote shown for this mint and amount (re-quotes if it expired) → execute. */
    suspend fun sell(host: ComponentActivity, mint: String, amountRaw: BigInteger, onSigned: () -> Unit = {}): SellResult

    /** Nonce → signed message → /flags. */
    suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse
}

class DefaultTradeActions(
    private val wallet: WalletGateway,
    private val trade: TradeService,
    private val clock: () -> Long = System::currentTimeMillis,
) : TradeActions {
    /** The quotes on screen, so the wallet signs exactly what the user saw. */
    @Volatile private var lastQuote: BuyQuote? = null
    @Volatile private var lastSellQuote: SellQuote? = null

    override val session: StateFlow<WalletSession?> get() = wallet.session

    override suspend fun connect(host: ComponentActivity): WalletSession = wallet.connect(host)

    override suspend fun quote(mint: String, lamports: Long): BuyQuote =
        trade.quoteBuy(mint, lamports).also { lastQuote = it }

    override suspend fun buy(host: ComponentActivity, mint: String, lamports: Long, onSigned: () -> Unit): BuyResult {
        val cached = lastQuote?.takeIf { !it.paysWithSkr && it.mint == mint && it.lamports == lamports && !it.isStale(clock()) }
        val q = cached ?: trade.quoteBuy(mint, lamports)
        lastQuote = null // A Jupiter order is single-use.
        return trade.executeBuy(host, q, onSigned)
    }

    override suspend fun quoteSkr(mint: String, skrRaw: BigInteger): BuyQuote =
        trade.quoteBuyWithSkr(mint, skrRaw).also { lastQuote = it }

    override suspend fun buySkr(host: ComponentActivity, mint: String, skrRaw: BigInteger, onSigned: () -> Unit): BuyResult {
        val cached = lastQuote?.takeIf { it.mint == mint && it.skrRaw == skrRaw && !it.isStale(clock()) }
        val q = cached ?: trade.quoteBuyWithSkr(mint, skrRaw)
        lastQuote = null
        return trade.executeBuy(host, q, onSigned)
    }

    override suspend fun holding(mint: String): TokenBalance = trade.holding(mint)

    override suspend fun quoteSell(mint: String, amountRaw: BigInteger): SellQuote =
        trade.quoteSell(mint, amountRaw).also { lastSellQuote = it }

    override suspend fun sell(host: ComponentActivity, mint: String, amountRaw: BigInteger, onSigned: () -> Unit): SellResult {
        val cached = lastSellQuote?.takeIf { it.mint == mint && it.amountRaw == amountRaw && !it.isStale(clock()) }
        val q = cached ?: trade.quoteSell(mint, amountRaw)
        lastSellQuote = null
        return trade.executeSell(host, q, onSigned)
    }

    override suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse =
        trade.vote(host, mint, vote)
}

/** [toUiError], plus the trade layer's own headings (e.g. "Stopped before signing"). */
fun Throwable.toTradeUiError(): UiError {
    val base = toUiError()
    val e = this as? TradeException ?: return base
    val title = e.title ?: return base
    return base.copy(
        title = title,
        message = e.message ?: base.message,
        retryable = e.kind != TradeErrorKind.OUTCOME_UNKNOWN && e.kind != TradeErrorKind.INSUFFICIENT_SOL,
    )
}
