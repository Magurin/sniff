package app.sniff.ui.watch

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictLevel
import app.sniff.watch.WatchAlert
import app.sniff.watch.WatchCheckResult
import app.sniff.watch.WatchedToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchlistSummaryTest {

    private val alert = WatchedToken("A", addedAt = 0) to WatchAlert(VerdictLevel.CAUTION, VerdictLevel.DANGER, true, emptyList(), "x")

    @Test
    fun nothingToCheck() {
        assertNull(WatchlistViewModel.summarize(WatchCheckResult(0, 0, 0)))
    }

    @Test
    fun allFine() {
        val m = WatchlistViewModel.summarize(WatchCheckResult(3, 3, 0))!!
        assertEquals("Checked 3 tokens · nothing got worse", m.text)
        assertFalse(m.isError)
        assertEquals("Checked 1 token · nothing got worse", WatchlistViewModel.summarize(WatchCheckResult(1, 1, 0))!!.text)
    }

    @Test
    fun someGotWorse() {
        assertEquals("Checked 2 tokens · 1 got worse", WatchlistViewModel.summarize(WatchCheckResult(2, 2, 0, listOf(alert)))!!.text)
        assertEquals("Checked 2 tokens · 2 got worse", WatchlistViewModel.summarize(WatchCheckResult(2, 2, 0, listOf(alert, alert)))!!.text)
    }

    @Test
    fun partialFailure() {
        val m = WatchlistViewModel.summarize(WatchCheckResult(3, 2, 1))!!
        assertEquals("Checked 2 of 3 tokens · 1 failed", m.text)
        assertTrue(m.isError)
    }

    @Test
    fun totalFailureExplainsTheError() {
        val m = WatchlistViewModel.summarize(WatchCheckResult(2, 0, 2, firstError = SniffApiException(ApiErrorCode.RATE_LIMITED, "slow", 429, retryAfterSec = 30)))!!
        assertEquals("Too many checks. Try again in 30 s.", m.text)
        assertTrue(m.isError)
    }

    @Test
    fun overTheCapSaysHowManyWereChecked() {
        val m = WatchlistViewModel.summarize(WatchCheckResult(55, 50, 0, deferred = 5))!!
        assertEquals("Checked 50 of 55 tokens · nothing got worse", m.text)
        assertFalse(m.isError)
    }

    @Test
    fun noVerdictRightNowIsNotAnError() {
        val all = WatchlistViewModel.summarize(WatchCheckResult(2, 0, 0, pending = 2))!!
        assertFalse(all.isError)
        assertTrue(all.text, all.text.contains("next check"))
        val some = WatchlistViewModel.summarize(WatchCheckResult(3, 2, 0, pending = 1))!!
        assertEquals("Checked 2 of 3 tokens · nothing got worse", some.text)
        assertFalse(some.isError)
    }
}
