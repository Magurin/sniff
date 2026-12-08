package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import app.sniff.trade.TradeService
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything the buy and vote screens need from the wallet stream (W). The screens only call
 * this; [DefaultTradeActions] forwards to [TradeService] and [WalletGateway], so W changes
 * behavior in `trade/` and `wallet/` without touching the UI.
 *
 * All methods throw [app.sniff.core.model.SniffApiException] or [WalletException].
 */
interface TradeActions {
    val session: StateFlow<WalletSession?>

    suspend fun connect(host: ComponentActivity): WalletSession

    /** Preview of a buy: expected output and price impact. Needs a connected wallet (taker). */
    suspend fun quote(mint: String, lamports: Long): SwapOrderResponse

    /** Order → sign in wallet (no send) → execute. */
    suspend fun buy(host: ComponentActivity, mint: String, lamports: Long): SwapExecuteResponse

    /** Nonce → signed message → /flags. */
    suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse
}

class DefaultTradeActions(
    private val api: SniffApi,
    private val wallet: WalletGateway,
    private val trade: TradeService,
) : TradeActions {
    override val session: StateFlow<WalletSession?> get() = wallet.session

    override suspend fun connect(host: ComponentActivity): WalletSession = wallet.connect(host)

    override suspend fun quote(mint: String, lamports: Long): SwapOrderResponse {
        val taker = wallet.session.value?.address
            ?: throw WalletException(WalletErrorKind.FAILED, "Connect a wallet to get a quote")
        return api.swapOrder(mint, lamports, taker)
    }

    override suspend fun buy(host: ComponentActivity, mint: String, lamports: Long): SwapExecuteResponse =
        trade.buy(host, mint, lamports)

    override suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse =
        trade.vote(host, mint, vote)
}
