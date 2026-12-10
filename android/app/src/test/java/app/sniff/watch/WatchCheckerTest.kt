package app.sniff.watch

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Depth
import app.sniff.core.model.Severity
import app.sniff.core.model.SignalIds
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.WatchCheckItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchCheckerTest {

    private var now = 1_000L
    private val store = WatchlistStore(memoryStore(), clock = { now })
    private val api = FakeWatchApi()
    private val posted = mutableListOf<Pair<WatchedToken, WatchAlert>>()
    private val checker = WatchChecker(store, api, { t, a -> posted += t to a }, clock = { now }, concurrency = 2)

    @Test
    fun emptyListDoesNothing() = runBlocking {
        val r = checker.checkAll()
        assertEquals(0, r.total)
        assertTrue(api.calls.isEmpty())
        assertTrue(api.batchCalls.isEmpty())
    }

    @Test
    fun firstCheckRecordsThenSecondAlertsOnce() = runBlocking {
        store.watch("A", symbol = "AAA")
        api.answers = mapOf("A" to verdict(VerdictLevel.CAUTION, mint = "A"))

        now = 2_000
        val first = checker.checkAll()
        assertEquals(1, first.checked)
        assertTrue(posted.isEmpty())
        assertEquals(2_000L, store.current().single().lastCheckedAt)
        assertEquals(Depth.FAST, store.current().single().lastDepth)

        api.answers = mapOf("A" to verdict(VerdictLevel.DANGER, signal(SignalIds.HONEYPOT, Severity.DANGER, "Can't sell"), mint = "A"))
        now = 3_000
        val second = checker.checkAll()
        assertEquals(1, second.alerts.size)
        assertEquals(1, posted.size)
        val (token, alert) = posted.single()
        assertEquals("A", token.mint)
        assertEquals(VerdictLevel.DANGER, token.level)
        assertEquals("Can't sell", alert.reason)
        assertEquals(true, store.current().single().change?.worse)

        // Same verdict again: the batch answer matches the baseline, so no verdict call and no repeat.
        val callsBefore = api.calls.size
        now = 4_000
        val third = checker.checkAll()
        assertEquals(1, third.checked)
        assertEquals(callsBefore, api.calls.size)
        assertEquals(1, posted.size)
        assertEquals(4_000L, store.current().single().lastCheckedAt)
        assertEquals(3, api.batchCalls.size)
    }

    @Test
    fun unchangedTokensCostOnlyTheBatchCall() = runBlocking {
        repeat(5) { store.watch(verdict(VerdictLevel.CAUTION, signal(SignalIds.TOP10_SHARE, Severity.WARN), mint = "M$it")) }
        api.answers = (0 until 5).associate { "M$it" to verdict(VerdictLevel.CAUTION, signal(SignalIds.TOP10_SHARE, Severity.WARN), mint = "M$it") }
        val r = checker.checkAll()
        assertEquals(5, r.checked)
        assertTrue("no single verdicts: ${api.calls}", api.calls.isEmpty())
        assertEquals(listOf((0 until 5).map { "M$it" }.toSet()), api.batchCalls.map { it.toSet() })
    }

    @Test
    fun alwaysFastDepth() = runBlocking {
        repeat(3) { store.watch("M$it") }
        api.answers = (0 until 3).associate { "M$it" to verdict(VerdictLevel.CAUTION, mint = "M$it") }
        checker.checkAll()
        assertEquals(3, api.calls.size)
        assertTrue(api.calls.all { it.second == Depth.FAST })
    }

    @Test
    fun fullBaselineBecomesFastWithoutFalseAlertOrMarker() = runBlocking {
        // Watched from the token screen: a full verdict with full-only red flags.
        store.watch(
            verdict(
                VerdictLevel.DANGER,
                signal(SignalIds.LIQUIDITY_REMOVED, Severity.DANGER),
                signal(SignalIds.TOP10_SHARE, Severity.WARN),
                mint = "A",
                depth = Depth.FULL,
            ),
        )
        api.answers = mapOf("A" to verdict(VerdictLevel.CAUTION, signal(SignalIds.TOP10_SHARE, Severity.DANGER), mint = "A"))
        val r = checker.checkAll()
        assertEquals(1, r.checked)
        assertTrue(posted.isEmpty())
        val stored = store.current().single()
        assertEquals(Depth.FAST, stored.lastDepth)
        assertEquals(VerdictLevel.CAUTION, stored.level)
        assertNull("a depth change is a new baseline, not news", stored.change)
    }

    @Test
    fun noVerdictRightNowIsPendingNotAFailure() = runBlocking {
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "A"))
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "B"))
        val offline = SniffApiException(ApiErrorCode.NETWORK, "offline")
        // A has no verdict in the batch (null level) and B got worse.
        api.answers = mapOf("A" to offline, "B" to verdict(VerdictLevel.CAUTION, mint = "B"))
        now = 5_000
        val r = checker.checkAll()
        assertEquals(2, r.total)
        assertEquals(1, r.checked)
        assertEquals(0, r.failed)
        assertEquals(1, r.pending)
        assertNull(r.firstError)
        assertEquals(listOf("B"), posted.map { it.first.mint })
        // A keeps its old state and is not marked checked, so it is first in line next run.
        val a = store.current().first { it.mint == "A" }
        assertEquals(VerdictLevel.NO_RED_FLAGS, a.level)
        assertEquals(1_000L, a.lastCheckedAt)
        assertFalse("no single verdict for a null batch item", api.calls.any { it.first == "A" })
    }

    @Test
    fun aMintLeftOutOfTheBatchIsAFailure() = runBlocking {
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "A"))
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "B"))
        api.answers = mapOf("A" to verdict(VerdictLevel.NO_RED_FLAGS, mint = "A"), "B" to verdict(VerdictLevel.NO_RED_FLAGS, mint = "B"))
        api.omit = setOf("A")
        val r = checker.checkAll()
        assertEquals(1, r.checked)
        assertEquals(1, r.failed)
        assertTrue(r.firstError is SniffApiException)
    }

    @Test
    fun partialVerdictNeitherAlertsNorBecomesTheBaseline() = runBlocking {
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, signal(SignalIds.MINT_AUTHORITY, Severity.OK), mint = "A"))
        val baseline = store.current().single()
        // Token info failed upstream: the backend answers CAUTION "Some checks could not run right now".
        val partial = verdict(VerdictLevel.CAUTION, mint = "A", headline = "Some checks could not run right now")
            .let { it.copy(verdict = it.verdict.copy(partial = true)) }
        api.answers = mapOf("A" to partial)
        now = 9_000
        val r = checker.checkAll()
        assertTrue(posted.isEmpty())
        assertEquals(0, r.checked)
        assertEquals(0, r.failed)
        assertEquals(1, r.pending)
        assertEquals(baseline, store.current().single())
        assertEquals(listOf("A" to Depth.FAST), api.calls)

        // Once every check runs again, the real answer is compared with the old baseline.
        api.answers = mapOf("A" to verdict(VerdictLevel.NO_RED_FLAGS, signal(SignalIds.MINT_AUTHORITY, Severity.OK), mint = "A"))
        val next = checker.checkAll()
        assertEquals(1, next.checked)
        assertTrue(posted.isEmpty())
    }

    @Test
    fun failedSingleVerdictIsCounted() = runBlocking {
        store.watch("A")
        val offline = SniffApiException(ApiErrorCode.NETWORK, "offline")
        api.answers = mapOf("A" to verdict(VerdictLevel.CAUTION, mint = "A"))
        api.onCall = { throw offline }
        val r = checker.checkAll()
        assertEquals(0, r.checked)
        assertEquals(1, r.failed)
        assertEquals(offline, r.firstError)
        assertNull(store.current().single().lastCheckedAt)
    }

    @Test
    fun batchFailureFailsTheRunWithoutSingleCalls() = runBlocking {
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "A"))
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "B"))
        val limited = SniffApiException(ApiErrorCode.RATE_LIMITED, "slow down", 429, retryAfterSec = 60)
        api.batch = limited
        val r = checker.checkAll()
        assertEquals(2, r.failed)
        assertEquals(0, r.checked)
        assertEquals(limited, r.firstError)
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun fallsBackToSingleFastVerdictsWhenTheBatchEndpointIsMissing() = runBlocking {
        repeat(12) { store.watch("M$it") }
        api.answers = (0 until 12).associate { "M$it" to verdict(VerdictLevel.CAUTION, mint = "M$it") }
        api.batch = SniffApiException(ApiErrorCode.NOT_FOUND, "HTTP 404", 404)

        now = 2_000
        val first = checker.checkAll()
        assertEquals(WatchChecker.MAX_VERDICTS_PER_RUN, first.checked)
        assertEquals(2, first.deferred)
        assertEquals(0, first.failed)
        assertTrue(api.calls.all { it.second == Depth.FAST })
        val unchecked = store.current().filter { it.lastCheckedAt == null }.map { it.mint }.toSet()
        assertEquals(2, unchecked.size)

        // The next run starts with the two that waited.
        api.calls.clear()
        now = 3_000
        val second = checker.checkAll()
        assertEquals(WatchChecker.MAX_VERDICTS_PER_RUN, api.calls.size)
        assertTrue(api.calls.map { it.first }.containsAll(unchecked))
        assertEquals(2, second.deferred)
        assertTrue(store.current().all { it.lastCheckedAt != null })
    }

    @Test
    fun fallsBackWhenTheApiHasNoBatchMethod() = runBlocking {
        store.watch("A")
        api.answers = mapOf("A" to verdict(VerdictLevel.CAUTION, mint = "A"))
        api.batch = NotImplementedError("watchCheck")
        val r = checker.checkAll()
        assertEquals(1, r.checked)
        assertEquals(listOf("A" to Depth.FAST), api.calls)
    }

    @Test
    fun changedTokensAreFetchedWithinTheBudget() = runBlocking {
        repeat(12) { store.watch("M$it") }
        api.answers = (0 until 12).associate { "M$it" to verdict(VerdictLevel.CAUTION, mint = "M$it") }
        val r = checker.checkAll()
        assertEquals(1, api.batchCalls.size)
        assertEquals(WatchChecker.MAX_VERDICTS_PER_RUN, api.calls.size)
        assertEquals(WatchChecker.MAX_VERDICTS_PER_RUN, r.checked)
        assertEquals(2, r.deferred)
    }

    @Test
    fun needsVerdictOnlyWhenTheBaselineCannotVouch() {
        val base = WatchedToken(
            "A",
            level = VerdictLevel.CAUTION,
            dangerSignalIds = listOf("x"),
            warnSignalIds = listOf("y"),
            lastDepth = Depth.FAST,
            addedAt = 1,
            lastCheckedAt = 2,
        )
        val same = WatchCheckItem("A", VerdictLevel.CAUTION, signalIds = listOf("y", "x"))
        assertFalse(WatchChecker.needsVerdict(base, same))
        assertTrue(WatchChecker.needsVerdict(base.copy(lastCheckedAt = null), same))
        assertTrue(WatchChecker.needsVerdict(base.copy(lastDepth = Depth.FULL), same))
        assertTrue(WatchChecker.needsVerdict(base.copy(lastDepth = null), same))
        assertTrue(WatchChecker.needsVerdict(base, same.copy(level = VerdictLevel.DANGER)))
        assertTrue(WatchChecker.needsVerdict(base, same.copy(signalIds = listOf("x", "y", "z"))))
        assertTrue(WatchChecker.needsVerdict(base, same.copy(signalIds = listOf("x"))))
    }

    @Test
    fun batchUnavailableOnlyForMissingEndpoint() {
        assertTrue(WatchChecker.batchUnavailable(SniffApiException(ApiErrorCode.NOT_FOUND, "x", 404)))
        assertTrue(WatchChecker.batchUnavailable(SniffApiException(ApiErrorCode.UPSTREAM, "x", 405)))
        assertFalse(WatchChecker.batchUnavailable(SniffApiException(ApiErrorCode.RATE_LIMITED, "x", 429)))
        assertFalse(WatchChecker.batchUnavailable(SniffApiException(ApiErrorCode.NETWORK, "x")))
        assertFalse(WatchChecker.batchUnavailable(SniffApiException(ApiErrorCode.UPSTREAM, "x", 502)))
    }

    @Test
    fun concurrencyIsBounded() = runBlocking {
        repeat(8) { store.watch("M$it") }
        api.answers = (0 until 8).associate { "M$it" to verdict(VerdictLevel.CAUTION, mint = "M$it") }
        val r = checker.checkAll()
        assertEquals(8, r.checked)
        assertTrue("max in flight ${api.maxInFlight}", api.maxInFlight <= 2)
    }

    @Test
    fun overTheCapChecksTheLeastRecentlyCheckedFifty() = runBlocking {
        // A list from an older version, longer than adds now allow (restoring an entry does not cap).
        val n = WatchChecker.MAX_TOKENS + 5
        repeat(n) { i ->
            val v = verdict(VerdictLevel.CAUTION, mint = "M$i")
            // M0..M4 were checked most recently; the others longer ago.
            store.restore(WatchedToken.fromVerdict(v, now = if (i < 5) 900L else 100L + i))
        }
        assertEquals(n, store.current().size)
        api.answers = (0 until n).associate { "M$it" to verdict(VerdictLevel.CAUTION, mint = "M$it") }
        now = 2_000
        val r = checker.checkAll()
        assertEquals(n, r.total)
        assertEquals(WatchChecker.MAX_TOKENS, r.checked)
        assertEquals(5, r.deferred)
        assertEquals(1, api.batchCalls.size)
        assertEquals(WatchChecker.MAX_TOKENS, api.batchCalls.single().size)
        val recent = setOf("M0", "M1", "M2", "M3", "M4")
        assertTrue("most recently checked wait", api.batchCalls.single().none { it in recent })

        // Next run: the five that waited are now the least recently checked.
        now = 3_000
        val second = checker.checkAll()
        assertTrue(api.batchCalls[1].containsAll(recent))
        assertEquals(5, second.deferred)
    }

    @Test
    fun removedDuringCheckIsNotResurrected() = runBlocking {
        store.watch(verdict(VerdictLevel.NO_RED_FLAGS, mint = "A"))
        api.answers = mapOf("A" to verdict(VerdictLevel.DANGER, mint = "A"))
        api.onCall = { store.remove(it) }
        val r = checker.checkAll()
        assertEquals(1, r.total)
        assertTrue(store.current().isEmpty())
        assertTrue(posted.isEmpty())
    }
}
