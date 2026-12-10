package app.sniff.ui.home

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.DiscoverList
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SniffApi
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.components.Load
import kotlinx.coroutines.test.TestScope
import app.sniff.core.model.TokenListResponse
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverFeedTest {
    private val api = ListApi()
    private val trending = list(DiscoverList.TRENDING, item("Trend1"), item("Trend2", level = VerdictLevel.NO_RED_FLAGS))
    private val fresh = list(DiscoverList.NEW, item("New1"), item("New2", "RUG", VerdictLevel.CAUTION), item("New3", "SCAM", VerdictLevel.DANGER))

    private fun TestScope.feed(api: SniffApi = this@DiscoverFeedTest.api) = DiscoverFeed(api, this)

    @Test
    fun loadsBothListsUpFront() = runTest {
        api.discoverAnswer = { if (it == DiscoverList.TRENDING) trending else fresh }
        val feed = feed()
        assertTrue("visible while loading", feed.state.value.visible)
        feed.start()
        assertEquals(Load.Loading, feed.state.value.current)
        advanceUntilIdle()
        assertEquals(listOf(DiscoverList.TRENDING, DiscoverList.NEW), api.discoverCalls)
        assertEquals(trending, feed.state.value.current?.valueOrNull)
        feed.select(DiscoverList.NEW)
        assertEquals(fresh, feed.state.value.current?.valueOrNull)
        assertEquals("no extra call on tab switch", 2, api.discoverCalls.size)
        feed.start()
        advanceUntilIdle()
        assertEquals("start is idempotent", 2, api.discoverCalls.size)
    }

    @Test
    fun endpointErrorHidesTheSection() = runTest {
        val feed = feed()
        feed.start()
        advanceUntilIdle()
        assertTrue(feed.state.value.current is Load.Failed)
        assertFalse(feed.state.value.visible)
    }

    @Test
    fun notImplementedApiHidesTheSection() = runTest {
        val bare = object : SniffApi by api {
            override suspend fun discover(list: DiscoverList) = throw NotImplementedError("discover")
        }
        val feed = feed(bare)
        feed.start()
        advanceUntilIdle()
        assertFalse(feed.state.value.visible)
    }

    @Test
    fun oneFailingListKeepsTheSection() = runTest {
        api.discoverAnswer = { if (it == DiscoverList.TRENDING) trending else throw SniffApiException(ApiErrorCode.UPSTREAM, "x", 502) }
        val feed = feed()
        feed.start()
        advanceUntilIdle()
        assertTrue(feed.state.value.visible)
        feed.select(DiscoverList.NEW)
        advanceUntilIdle()
        assertTrue("retried on select", api.discoverCalls.count { it == DiscoverList.NEW } == 2)
        assertTrue(feed.state.value.current is Load.Failed)
        assertTrue(feed.state.value.visible)
    }

    @Test
    fun failedRefreshKeepsTheListOnScreen() = runTest {
        api.discoverAnswer = { if (it == DiscoverList.TRENDING) trending else fresh }
        val feed = feed()
        feed.start()
        advanceUntilIdle()
        api.discoverAnswer = { throw SniffApiException(ApiErrorCode.RATE_LIMITED, "slow down", 429) }
        feed.refresh()
        assertTrue(feed.state.value.refreshing)
        assertSame("old data stays while refreshing", trending, feed.state.value.current?.valueOrNull)
        advanceUntilIdle()
        assertFalse(feed.state.value.refreshing)
        assertSame(trending, feed.state.value.current?.valueOrNull)
        assertEquals(4, api.discoverCalls.size)
    }

    @Test
    fun riskyNewTokenPrefersDanger() = runTest {
        api.discoverAnswer = { if (it == DiscoverList.TRENDING) trending else fresh }
        val feed = feed()
        assertNull(feed.riskyNewToken())
        feed.start()
        advanceUntilIdle()
        assertEquals("New3", feed.riskyNewToken()?.mint)
        assertEquals("New3", feed.state.value.riskyNew?.mint)
    }

    @Test
    fun awaitRiskyWaitsForTheNewList() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = object : SniffApi by api {
            override suspend fun discover(list: DiscoverList): TokenListResponse {
                if (list == DiscoverList.NEW) gate.await()
                return if (list == DiscoverList.TRENDING) trending else fresh
            }
        }
        val feed = feed(slow)
        feed.start()
        val pick = async { feed.awaitRiskyNewToken(timeoutMs = 10_000) }
        advanceTimeBy(1_000)
        assertFalse("still waiting", pick.isCompleted)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("New3", pick.await()?.mint)
    }

    @Test
    fun awaitRiskyGivesUpAfterTheTimeout() = runTest {
        val never = object : SniffApi by api {
            override suspend fun discover(list: DiscoverList): TokenListResponse = kotlinx.coroutines.awaitCancellation()
        }
        val feed = feed(never)
        feed.start()
        val pick = async { feed.awaitRiskyNewToken(timeoutMs = 2_000) }
        advanceTimeBy(2_001)
        runCurrent()
        assertTrue(pick.isCompleted)
        assertNull(pick.await())
        coroutineContext.cancelChildren()
    }
}
