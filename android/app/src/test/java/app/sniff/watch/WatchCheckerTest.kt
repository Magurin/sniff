package app.sniff.watch

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Depth
import app.sniff.core.model.Severity
import app.sniff.core.model.SignalIds
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictLevel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchCheckerTest {

    private var now = 1_000L
    private val store = WatchlistStore(memoryStore(), clock = { now })
    private val verdicts = FakeVerdicts()
    private val posted = mutableListOf<Pair<WatchedToken, WatchAlert>>()
    private val checker = WatchChecker(store, verdicts, { t, a -> posted += t to a }, clock = { now }, concurrency = 2)

    @Test
    fun emptyListDoesNothing() = runBlocking {
        val r = checker.checkAll()
        assertEquals(0, r.total)
        assertTrue(verdicts.calls.isEmpty())
    }

    @Test
    fun firstCheckRecordsThenSecondAlertsOnce() = runBlocking {
        store.watch("A", symbol = "AAA")
        verdicts.answers = mapOf("A" to verdict(VerdictLevel.CAUTION, mint = "A"))

        now = 2_000
        val first = checker.checkAll()
        assertEquals(1, first.checked)
        assertTrue(posted.isEmpty())
        assertEquals(2_000L, store.current().single().lastCheckedAt)

        verdicts.answers = mapOf("A" to verdict(VerdictLevel.DANGER, signal(SignalIds.LIQUIDITY_REMOVED, Severity.DANGER, "Liquidity removed"), mint = "A", depth = Depth.FULL))
        now = 3_000
        val second = checker.checkAll()
        assertEquals(1, second.alerts.size)
        assertEquals(1, posted.size)
        val (token, alert) = posted.single()
        assertEquals("A", token.mint)
        assertEquals(VerdictLevel.DANGER, token.level)
        assertEquals("Liquidity removed", alert.reason)
        assertEquals(true, store.current().single().change?.worse)

        // Same verdict again: no repeat.
        checker.checkAll()
        assertEquals(1, posted.size)
    }

    @Test
    fun failuresAreCountedAndOthersStillChecked() = runBlocking {
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "A"))
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "B"))
        val offline = SniffApiException(ApiErrorCode.NETWORK, "offline")
        verdicts.answers = mapOf("A" to offline, "B" to verdict(VerdictLevel.CAUTION, mint = "B"))
        val r = checker.checkAll()
        assertEquals(2, r.total)
        assertEquals(1, r.checked)
        assertEquals(1, r.failed)
        assertEquals(offline, r.firstError)
        assertEquals(listOf("B"), posted.map { it.first.mint })
        // A failed token keeps its old state.
        assertEquals(VerdictLevel.NO_RED_FLAGS, store.current().first { it.mint == "A" }.level)
    }

    @Test
    fun usesFullDepthForShortListsAndFastForLong() = runBlocking {
        repeat(WatchChecker.FULL_DEPTH_MAX_TOKENS) { store.watch("M$it") }
        verdicts.answers = (0 until 10).associate { "M$it" to verdict(VerdictLevel.CAUTION, mint = "M$it") }
        checker.checkAll()
        assertTrue(verdicts.calls.all { it.second == Depth.FULL })

        verdicts.calls.clear()
        store.watch("M9")
        checker.checkAll()
        assertTrue(verdicts.calls.all { it.second == Depth.FAST })
    }

    @Test
    fun concurrencyIsBounded() = runBlocking {
        repeat(8) { store.watch("M$it") }
        verdicts.answers = (0 until 8).associate { "M$it" to verdict(VerdictLevel.CAUTION, mint = "M$it") }
        val r = checker.checkAll()
        assertEquals(8, r.checked)
        assertTrue("max in flight ${verdicts.maxInFlight}", verdicts.maxInFlight <= 2)
    }

    @Test
    fun skipsWhenListIsTooLong() = runBlocking {
        repeat(WatchChecker.MAX_TOKENS + 1) { store.watch("M$it") }
        val r = checker.checkAll()
        assertTrue(r.skipped)
        assertEquals(0, r.checked)
        assertTrue(verdicts.calls.isEmpty())
    }

    @Test
    fun removedDuringCheckIsNotResurrected() = runBlocking {
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "A"))
        verdicts.answers = mapOf("A" to verdict(VerdictLevel.DANGER, mint = "A"))
        verdicts.onCall = { store.remove(it) }
        val r = checker.checkAll()
        assertEquals(1, r.total)
        assertTrue(store.current().isEmpty())
        assertTrue(posted.isEmpty())
    }
}
