package app.sniff.ui.home

import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Attribution
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Depth
import app.sniff.core.model.DiscoverList
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.HealthResponse
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.NonceResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SwapExecuteRequest
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.TokenListResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse

val ATTRIBUTION = Attribution("Data provided by CoinGecko", "https://www.coingecko.com")

fun item(mint: String, symbol: String = mint.take(4), level: VerdictLevel? = null) =
    TokenListItem(mint = mint, name = "$symbol token", symbol = symbol, priceUsd = "1.5", priceChangeH24 = "-3.2", liquidityUsd = "1200000", dex = "raydium", level = level)

fun list(which: DiscoverList, vararg items: TokenListItem) = TokenListResponse(list = which, items = items.toList(), attribution = ATTRIBUTION)

/** Only the v1.1 list endpoints; everything else fails loudly. */
class ListApi : SniffApi {
    var discoverAnswer: (DiscoverList) -> TokenListResponse = { throw SniffApiException(ApiErrorCode.NOT_FOUND, "not deployed", 404) }
    var searchAnswer: (String) -> TokenListResponse = { q -> TokenListResponse(q = q, items = emptyList(), attribution = ATTRIBUTION) }
    val discoverCalls = mutableListOf<DiscoverList>()
    val searchCalls = mutableListOf<String>()

    override suspend fun discover(list: DiscoverList): TokenListResponse {
        discoverCalls += list
        return discoverAnswer(list)
    }

    override suspend fun search(query: String): TokenListResponse {
        searchCalls += query
        return searchAnswer(query)
    }

    override suspend fun health(): HealthResponse = error("unused")
    override suspend fun verdict(address: String, depth: Depth): VerdictResponse = error("unused")
    override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse = error("unused")
    override suspend fun holders(mint: String): HoldersResponse = error("unused")
    override suspend fun activity(mint: String): ActivityResponse = error("unused")
    override suspend fun nonce(wallet: String): NonceResponse = error("unused")
    override suspend fun flag(request: FlagRequest): FlagResponse = error("unused")
    override suspend fun swapOrder(mint: String, lamports: Long, taker: String): SwapOrderResponse = error("unused")
    override suspend fun swapExecute(request: SwapExecuteRequest): SwapExecuteResponse = error("unused")
}
