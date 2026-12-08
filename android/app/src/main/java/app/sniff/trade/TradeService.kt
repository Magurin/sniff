package app.sniff.trade

import androidx.activity.ComponentActivity
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.WalletGateway

/**
 * Vote (nonce -> sign message -> /flags) and buy (/swap/order -> signTransaction -> /swap/execute).
 * Stub; owner: stream W. Screens (stream U) call this.
 */
class TradeService(
    private val api: SniffApi,
    private val wallet: WalletGateway,
) {
    suspend fun vote(host: ComponentActivity, mint: String, vote: Vote): FlagResponse = TODO("Stream W")

    suspend fun buy(host: ComponentActivity, mint: String, lamports: Long): SwapExecuteResponse = TODO("Stream W")
}
