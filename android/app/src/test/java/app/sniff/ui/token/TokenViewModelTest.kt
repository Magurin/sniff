package app.sniff.ui.token

import app.sniff.capture.FakeHistory
import app.sniff.capture.Fixtures
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Depth
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse
import app.sniff.trade.FakeApi
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The full report keeps what it has when the full check fails, and says that it failed. */
@OptIn(ExperimentalCoroutinesApi::class)
class TokenViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setMain() = Dispatchers.setMain(dispatcher)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private val mint = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"
    private val fast = Fixtures.verdictFor(mint, "caution").let { it.copy(verdict = it.verdict.copy(depth = Depth.FAST)) }
    private val full = Fixtures.verdictFor(mint, "danger").let { it.copy(verdict = it.verdict.copy(depth = Depth.FULL)) }

    private class Verdicts(private val cache: VerdictResponse?, var answer: () -> VerdictResponse) : VerdictRepository {
        val calls = mutableListOf<Pair<Depth, Boolean>>()

        override suspend fun get(address: String, depth: Depth, forceRefresh: Boolean): VerdictResponse {
            calls += depth to forceRefresh
            return answer()
        }

        override fun cached(address: String): VerdictResponse? = cache
    }

    private fun offline(): Nothing = throw SniffApiException(ApiErrorCode.NETWORK, "Unable to resolve host \"api.example\"")

    // Chart, holders and activity fail in FakeApi: the cards show their own error, not this test's concern.
    private fun viewModel(verdicts: Verdicts) = TokenViewModel(mint, verdicts, FakeApi(), FakeHistory())

    @Test
    fun failedFullCheckKeepsTheQuickOneAndSaysSo() = runTest(dispatcher) {
        val verdicts = Verdicts(cache = fast) { offline() }
        val vm = viewModel(verdicts)
        assertTrue("the quick check is on screen while the full one loads", vm.state.value.deepening)
        assertEquals("Quick check · loading the full check…", vm.state.value.depthNote(fast))
        advanceUntilIdle()

        val failed = vm.state.value
        assertEquals("the verdict is kept", Load.Ready(fast), failed.verdict)
        assertFalse(failed.deepening)
        assertEquals(UiError.Kind.OFFLINE, failed.refreshError?.kind)
        assertEquals("Full check didn't load (Can't reach Sniff). Tap to retry", failed.refreshNotice)
        assertEquals("Quick check only", failed.depthNote(fast))
        assertEquals(listOf(Depth.FULL to false), verdicts.calls)

        // Tap to retry: the notice goes away while it loads, and stays away after a success.
        verdicts.answer = { full }
        vm.refresh()
        assertNull(vm.state.value.refreshError)
        assertNull(vm.state.value.refreshNotice)
        assertTrue(vm.state.value.deepening)
        advanceUntilIdle()

        val loaded = vm.state.value
        assertEquals(Load.Ready(full), loaded.verdict)
        assertNull(loaded.refreshError)
        assertFalse(loaded.deepening)
        assertEquals("Full check", loaded.depthNote(full))
        assertEquals(Depth.FULL to true, verdicts.calls.last())
    }

    @Test
    fun failedRefreshOfAFullCheckKeepsItAndSaysSo() = runTest(dispatcher) {
        val verdicts = Verdicts(cache = null) { full }
        val vm = viewModel(verdicts)
        assertEquals(Load.Loading, vm.state.value.verdict)
        advanceUntilIdle()
        assertEquals(Load.Ready(full), vm.state.value.verdict)
        assertNull(vm.state.value.refreshNotice)

        verdicts.answer = { throw SniffApiException(ApiErrorCode.UPSTREAM, "CoinGecko down", 502) }
        vm.refresh()
        assertFalse("a full check is not 'deepening'", vm.state.value.deepening)
        advanceUntilIdle()

        val failed = vm.state.value
        assertEquals(Load.Ready(full), failed.verdict)
        assertEquals("Couldn't refresh (Market data is not responding). Tap to retry", failed.refreshNotice)
        assertEquals("Full check", failed.depthNote(full))

        // The same failure again: still one notice, still the verdict.
        vm.refresh()
        advanceUntilIdle()
        assertEquals(Load.Ready(full), vm.state.value.verdict)
        assertEquals(UiError.Kind.UPSTREAM, vm.state.value.refreshError?.kind)

        verdicts.answer = { full }
        vm.refresh()
        advanceUntilIdle()
        assertNull(vm.state.value.refreshError)
    }

    @Test
    fun withNothingToKeepTheFailureIsTheWholeScreen() = runTest(dispatcher) {
        val vm = viewModel(Verdicts(cache = null) { offline() })
        advanceUntilIdle()
        val state = vm.state.value
        assertTrue(state.verdict is Load.Failed)
        assertNull("the error panel already says it", state.refreshError)
        assertNull(state.refreshNotice)
    }
}
