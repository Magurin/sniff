package app.sniff.ui.search

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.TokenListResponse
import app.sniff.ui.components.Load
import app.sniff.ui.home.ATTRIBUTION
import app.sniff.ui.home.ListApi
import app.sniff.ui.home.item
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchModelTest {
    private val api = ListApi()
    private val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"

    private fun TestScope.model() = SearchModel(api, this)

    @Test
    fun debouncesTyping() = runTest {
        api.searchAnswer = { q -> TokenListResponse(q = q, items = listOf(item("Mint$q", q)), attribution = ATTRIBUTION) }
        val m = model()
        m.onQuery("b")
        m.onQuery("bo")
        advanceTimeBy(100)
        m.onQuery("bon")
        advanceTimeBy(100)
        m.onQuery("bonk")
        advanceUntilIdle()
        assertEquals(listOf("bonk"), api.searchCalls)
        val ready = m.state.value.results as Load.Ready
        assertEquals("bonk", ready.value.items.single().symbol)
        assertFalse(m.state.value.loading)
        assertNull(m.state.value.address)
    }

    @Test
    fun prefillSearchesRightAwayOnce() = runTest {
        api.searchAnswer = { q -> TokenListResponse(q = q, items = listOf(item("Mint$q", q)), attribution = ATTRIBUTION) }
        val m = model()
        m.prefill("  ")
        assertEquals("", m.state.value.query)
        m.prefill("bonk")
        assertEquals("bonk", m.state.value.query)
        runCurrent()
        assertEquals("no debounce", listOf("bonk"), api.searchCalls)
        m.prefill("wif")
        advanceUntilIdle()
        assertEquals("a second prefill does not override", listOf("bonk"), api.searchCalls)
        assertEquals("bonk", (m.state.value.results as Load.Ready).value.items.single().symbol)
    }

    @Test
    fun suggestionSearchesRightAwayAndReplacesTheQuery() = runTest {
        api.searchAnswer = { q -> TokenListResponse(q = q, items = listOf(item("Mint$q", q)), attribution = ATTRIBUTION) }
        val m = model()
        m.onQuery("wi")
        m.suggest("jup")
        assertEquals("jup", m.state.value.query)
        runCurrent()
        assertEquals("no debounce, the half-typed query is dropped", listOf("jup"), api.searchCalls)
        advanceUntilIdle()
        assertEquals("jup", (m.state.value.results as Load.Ready).value.items.single().symbol)
    }

    @Test
    fun suggestionsAreSearchableTerms() {
        assertEquals(listOf("bonk", "jup", "SKR"), SearchModel.SUGGESTIONS)
        SearchModel.SUGGESTIONS.forEach { assertEquals(it, SearchModel.searchTerm(it)) }
    }

    @Test
    fun shortQueriesDoNotSearch() = runTest {
        val m = model()
        m.onQuery(" a ")
        advanceUntilIdle()
        assertTrue(api.searchCalls.isEmpty())
        assertNull(m.state.value.results)
        m.onQuery("ab")
        m.onQuery("a")
        advanceUntilIdle()
        assertTrue("clearing cancels the pending search", api.searchCalls.isEmpty())
    }

    @Test
    fun addressIsOfferedAndSearchedBare() = runTest {
        val m = model()
        m.onQuery("https://pump.fun/coin/$bonk")
        assertEquals(bonk, m.state.value.address)
        advanceUntilIdle()
        assertEquals(listOf(bonk), api.searchCalls)
    }

    @Test
    fun addressNeeds32Bytes() {
        assertNull(SearchModel.addressIn("1111111111111111111111111111111111111111")) // base58, wrong length when decoded
        assertEquals(bonk, SearchModel.addressIn("  $bonk "))
        assertEquals("x".repeat(64), SearchModel.searchTerm("x".repeat(80)))
        assertNull(SearchModel.searchTerm(" z "))
    }

    @Test
    fun errorThenRetry() = runTest {
        api.searchAnswer = { throw SniffApiException(ApiErrorCode.UPSTREAM, "down", 502) }
        val m = model()
        m.onQuery("wif")
        advanceUntilIdle()
        assertTrue(m.state.value.results is Load.Failed)
        api.searchAnswer = { q -> TokenListResponse(q = q, items = listOf(item("WifMint", "WIF")), attribution = ATTRIBUTION) }
        m.retry()
        advanceUntilIdle()
        assertEquals(listOf("wif", "wif"), api.searchCalls)
        assertTrue(m.state.value.results is Load.Ready)
    }
}
