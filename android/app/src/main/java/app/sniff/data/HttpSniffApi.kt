package app.sniff.data

import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Depth
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.HealthResponse
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.NonceResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SwapExecuteRequest
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictResponse
import okhttp3.OkHttpClient

/** [SniffApi] over OkHttp + kotlinx.serialization (SniffJson). Stub; owner: stream U. */
class HttpSniffApi(
    private val baseUrl: String,
    private val client: OkHttpClient,
) : SniffApi {
    override suspend fun health(): HealthResponse = TODO("Stream U")
    override suspend fun verdict(address: String, depth: Depth): VerdictResponse = TODO("Stream U")
    override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse = TODO("Stream U")
    override suspend fun holders(mint: String): HoldersResponse = TODO("Stream U")
    override suspend fun activity(mint: String): ActivityResponse = TODO("Stream U")
    override suspend fun nonce(wallet: String): NonceResponse = TODO("Stream U")
    override suspend fun flag(request: FlagRequest): FlagResponse = TODO("Stream U")
    override suspend fun swapOrder(mint: String, lamports: Long, taker: String): SwapOrderResponse = TODO("Stream U")
    override suspend fun swapExecute(request: SwapExecuteRequest): SwapExecuteResponse = TODO("Stream U")
}
