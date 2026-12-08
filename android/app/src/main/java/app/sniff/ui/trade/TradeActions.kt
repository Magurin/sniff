package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import app.sniff.trade.BuyQuote
import app.sniff.trade.BuyResult
import app.sniff.trade.TradeService
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything the buy and vote screens need from the wallet stream (W). The screens only call
 * this; [DefaultTradeActions] forwards to [TradeService] and [WalletGateway], so W changes
 * behavior in `trade/` and `wallet/` without touching the UI.
 *
 * Methods throw [app.sniff.trade.TradeException], [app.sniff.core.model.SniffApiException] or
 * [app.sniff.core.model.WalletException]; screens map them with `toUiError()`.
 */
interface TradeActions {
    val session: StateFlow<WalletSession?>

    suspend fun connect(host: ComponentActivity): WalletSession

    /** Preview of a buy: SOL pre-check, then expected output and price impact. Needs a connected wallet. */
    suspend fun quote(mint: String, lamports: Long): SwapOrderResponse

    /** Signs the last quote shown for this mint and amount (re-quotes if it expired) → execute. */
    suspend fun buy(host: ComponentActivity, mint: String, lamports: Long): BuyResult

    /** Nonce → signed message → /flags. */
    suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse
}

class DefaultTradeActions(
    private val wallet: WalletGateway,
    private val trade: TradeService,
    private val clock: () -> Long = System::currentTimeMillis,
) : TradeActions {
    /** The quote on screen, so the wallet signs exactly what the user saw. */
    @Volatile private var lastQuote: BuyQuote? = null

    override val session: StateFlow<WalletSession?> get() = wallet.session

    override suspend fun connect(host: ComponentActivity): WalletSession = wallet.connect(host)

    override suspend fun quote(mint: String, lamports: Long): SwapOrderResponse {
        val q = trade.quoteBuy(mint, lamports)
        lastQuote = q
        return q.order
    }

    override suspend fun buy(host: ComponentActivity, mint: String, lamports: Long): BuyResult {
        val cached = lastQuote?.takeIf { it.mint == mint && it.lamports == lamports && !it.isStale(clock()) }
        val q = cached ?: trade.quoteBuy(mint, lamports)
        lastQuote = null // A Jupiter order is single-use.
        return trade.executeBuy(host, q)
    }

    override suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse =
        trade.vote(host, mint, vote)
}
