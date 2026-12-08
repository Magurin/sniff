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
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CachingVerdictRepositoryTest {

    private class CountingApi(private val respond: (String, Depth) -> VerdictResponse) : SniffApi {
        val calls = mutableListOf<Pair<String, Depth>>()
        override suspend fun verdict(address: String, depth: Depth): VerdictResponse {
            calls += address to depth
            return respond(address, depth)
        }
        override suspend fun health(): HealthResponse = error("unused")
        override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse = error("unused")
        override suspend fun holders(mint: String): HoldersResponse = error("unused")
        override suspend fun activity(mint: String): ActivityResponse = error("unused")
        override suspend fun nonce(wallet: String): NonceResponse = error("unused")
        override suspend fun flag(request: FlagRequest): FlagResponse = error("unused")
        override suspend fun swapOrder(mint: String, lamports: Long, taker: String): SwapOrderResponse = error("unused")
        override suspend fun swapExecute(request: SwapExecuteRequest): SwapExecuteResponse = error("unused")
    }

    private var now = 1_000_000L

    private fun withDepth(v: VerdictResponse, depth: Depth) = v.copy(verdict = v.verdict.copy(depth = depth))

    @Test
    fun servesFromCacheWithinTtl() = runTest {
        val api = CountingApi { _, d -> withDepth(Fixtures.danger, d) } // ttl 60 s
        val repo = CachingVerdictRepository(api, clock = { now })
        val mint = Fixtures.danger.mint
        repo.get(mint, Depth.FAST)
        now += 59_000
        repo.get(mint, Depth.FAST)
        assertEquals(1, api.calls.size)
        now += 2_000
        repo.get(mint, Depth.FAST)
        assertEquals(2, api.calls.size)
    }

    @Test
    fun fullAnswersFastButNotTheOtherWay() = runTest {
        val api = CountingApi { _, d -> withDepth(Fixtures.caution, d) }
        val repo = CachingVerdictRepository(api, clock = { now })
        val mint = Fixtures.caution.mint
        repo.get(mint, Depth.FAST)
        repo.get(mint, Depth.FULL)
        assertEquals(listOf(mint to Depth.FAST, mint to Depth.FULL), api.calls)
        repo.get(mint, Depth.FAST)
        repo.get(mint, Depth.FULL)
        assertEquals(2, api.calls.size)
    }

    @Test
    fun forceRefreshSkipsCache() = runTest {
        val api = CountingApi { _, d -> withDepth(Fixtures.noRedFlags, d) }
        val repo = CachingVerdictRepository(api, clock = { now })
        repo.get("A", Depth.FAST)
        repo.get("A", Depth.FAST, forceRefresh = true)
        assertEquals(2, api.calls.size)
    }

    @Test
    fun poolAddressAlsoCachesTheMint() = runTest {
        val pool = "PoolAddress11111111111111111111111111111111"
        val api = CountingApi { _, d -> withDepth(Fixtures.caution, d) }
        val repo = CachingVerdictRepository(api, clock = { now })
        repo.get(pool, Depth.FULL)
        assertNotNull(repo.cached(Fixtures.caution.mint))
        repo.get(Fixtures.caution.mint, Depth.FULL)
        assertEquals(1, api.calls.size)
    }

    @Test
    fun fastLookupByPoolDoesNotEvictFullMintEntry() = runTest {
        val pool = "PoolAddress11111111111111111111111111111111"
        val api = CountingApi { _, d -> withDepth(Fixtures.caution, d) }
        val repo = CachingVerdictRepository(api, clock = { now })
        repo.get(Fixtures.caution.mint, Depth.FULL)
        repo.get(pool, Depth.FAST)
        assertEquals(Depth.FULL, repo.cached(Fixtures.caution.mint)!!.verdict.depth)
    }

    @Test
    fun cachedHonorsShortTtl() = runTest {
        val api = CountingApi { _, d -> withDepth(Fixtures.unknown, d) } // ttl 30 s
        val repo = CachingVerdictRepository(api, clock = { now })
        assertNull(repo.cached("U"))
        repo.get("U", Depth.FAST)
        assertNotNull(repo.cached("U"))
        now += 31_000
        assertNull(repo.cached("U"))
    }

    @Test
    fun errorsPropagateAndAreNotCached() = runTest {
        var fail = true
        val api = CountingApi { _, d ->
            if (fail) throw app.sniff.core.model.SniffApiException("UPSTREAM", "down", 502)
            withDepth(Fixtures.danger, d)
        }
        val repo = CachingVerdictRepository(api, clock = { now })
        try {
            repo.get("A", Depth.FAST)
        } catch (e: app.sniff.core.model.SniffApiException) {
            assertEquals("UPSTREAM", e.code)
        }
        fail = false
        repo.get("A", Depth.FAST)
        assertEquals(2, api.calls.size)
    }
}
