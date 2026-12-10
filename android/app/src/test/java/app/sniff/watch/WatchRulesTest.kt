package app.sniff.watch

import app.sniff.core.model.Depth
import app.sniff.core.model.Severity
import app.sniff.core.model.SignalIds
import app.sniff.core.model.VerdictLevel.CAUTION
import app.sniff.core.model.VerdictLevel.DANGER
import app.sniff.core.model.VerdictLevel.NO_RED_FLAGS
import app.sniff.core.model.VerdictLevel.UNKNOWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRulesTest {

    // --- level transitions ---

    @Test
    fun everyLevelTransitionMatchesTheTable() {
        // from -> to -> alert?
        val expected = mapOf(
            (NO_RED_FLAGS to NO_RED_FLAGS) to false,
            (NO_RED_FLAGS to CAUTION) to true,
            (NO_RED_FLAGS to DANGER) to true,
            (NO_RED_FLAGS to UNKNOWN) to false,
            (CAUTION to NO_RED_FLAGS) to false,
            (CAUTION to CAUTION) to false,
            (CAUTION to DANGER) to true,
            (CAUTION to UNKNOWN) to false,
            (DANGER to NO_RED_FLAGS) to false,
            (DANGER to CAUTION) to false,
            (DANGER to DANGER) to false,
            (DANGER to UNKNOWN) to false,
            (UNKNOWN to NO_RED_FLAGS) to false,
            (UNKNOWN to CAUTION) to false,
            (UNKNOWN to DANGER) to true,
            (UNKNOWN to UNKNOWN) to false,
        )
        assertEquals(16, expected.size)
        expected.forEach { (transition, alert) ->
            val (from, to) = transition
            val result = WatchRules.assess(snapshot(from), verdict(to))
            assertEquals("$from -> $to", alert, result != null)
            if (result != null) {
                assertTrue("$from -> $to is a level alert", result.levelWorsened)
                assertEquals(from, result.from)
                assertEquals(to, result.to)
            }
        }
    }

    @Test
    fun firstCheckNeverAlerts() {
        assertNull(WatchRules.assess(null, verdict(DANGER, signal(SignalIds.HONEYPOT, Severity.DANGER))))
    }

    @Test
    fun snapshotWithoutLevelNeverAlerts() {
        assertNull(WatchRules.assess(snapshot(null), verdict(DANGER, signal(SignalIds.HONEYPOT, Severity.DANGER))))
    }

    @Test
    fun rankAndHelpers() {
        assertEquals(0, WatchRules.rank(NO_RED_FLAGS))
        assertEquals(2, WatchRules.rank(DANGER))
        assertNull(WatchRules.rank(UNKNOWN))
        assertNull(WatchRules.rank(null))
        assertTrue(WatchRules.levelImproved(DANGER, CAUTION))
        assertFalse(WatchRules.levelImproved(UNKNOWN, NO_RED_FLAGS))
        assertFalse(WatchRules.levelWorsened(null, DANGER))
        assertFalse(WatchRules.levelWorsened(DANGER, null))
    }

    // --- new red flags ---

    @Test
    fun newDangerSignalAtSameLevelAlerts() {
        val prev = snapshot(DANGER, danger = setOf(SignalIds.TOP10_SHARE))
        val now = verdict(
            DANGER,
            signal(SignalIds.TOP10_SHARE, Severity.DANGER),
            signal(SignalIds.HONEYPOT, Severity.DANGER, "Can't sell"),
        )
        val alert = assertNotNull(WatchRules.assess(prev, now))
        assertFalse(alert.levelWorsened)
        assertEquals(listOf(SignalIds.HONEYPOT), alert.newSignals.map { it.id })
        assertEquals("Can't sell", alert.reason)
    }

    @Test
    fun sameDangerSignalsDoNotAlert() {
        val prev = snapshot(DANGER, danger = setOf(SignalIds.TOP10_SHARE, SignalIds.LIQUIDITY))
        val now = verdict(DANGER, signal(SignalIds.LIQUIDITY, Severity.DANGER), signal(SignalIds.TOP10_SHARE, Severity.DANGER))
        assertNull(WatchRules.assess(prev, now))
    }

    @Test
    fun warnEscalatingToDangerIsNew() {
        val prev = snapshot(CAUTION, warn = setOf(SignalIds.SELL_PRESSURE))
        val now = verdict(CAUTION, signal(SignalIds.SELL_PRESSURE, Severity.DANGER, "Heavy selling"))
        val alert = assertNotNull(WatchRules.assess(prev, now))
        assertEquals("Heavy selling", alert.reason)
    }

    @Test
    fun ordinaryNewWarnDoesNotAlert() {
        val prev = snapshot(CAUTION)
        val now = verdict(CAUTION, signal(SignalIds.FDV_LIQUIDITY, Severity.WARN))
        assertNull(WatchRules.assess(prev, now))
    }

    @Test
    fun criticalNewWarnAlerts() {
        for (id in WatchRules.CRITICAL_SIGNAL_IDS) {
            val prev = snapshot(CAUTION, depth = Depth.FULL)
            val alert = WatchRules.assess(prev, verdict(CAUTION, signal(id, Severity.WARN), depth = Depth.FULL))
            assertNotNull(id, alert)
        }
    }

    @Test
    fun criticalWarnAlreadyKnownDoesNotAlert() {
        val prev = snapshot(CAUTION, warn = setOf(SignalIds.MINT_AUTHORITY))
        assertNull(WatchRules.assess(prev, verdict(CAUTION, signal(SignalIds.MINT_AUTHORITY, Severity.WARN))))
    }

    @Test
    fun criticalDangerDroppingToWarnDoesNotAlert() {
        val prev = snapshot(DANGER, danger = setOf(SignalIds.MINT_AUTHORITY))
        assertNull(WatchRules.assess(prev, verdict(DANGER, signal(SignalIds.MINT_AUTHORITY, Severity.WARN))))
    }

    @Test
    fun okAndInfoSignalsNeverAlert() {
        val prev = snapshot(NO_RED_FLAGS)
        val now = verdict(NO_RED_FLAGS, signal(SignalIds.HONEYPOT, Severity.OK), signal(SignalIds.LIQUIDITY_REMOVED, Severity.INFO))
        assertNull(WatchRules.assess(prev, now))
    }

    @Test
    fun liquidityRemovedAndLargeSellsAlertBetweenFullChecks() {
        val prev = snapshot(CAUTION, depth = Depth.FULL)
        val now = verdict(
            CAUTION,
            signal(SignalIds.LARGE_SELLS, Severity.WARN, "Large sells"),
            signal(SignalIds.LIQUIDITY_REMOVED, Severity.DANGER, "Liquidity removed"),
            depth = Depth.FULL,
        )
        val alert = assertNotNull(WatchRules.assess(prev, now))
        // Danger first, then warn.
        assertEquals(listOf(SignalIds.LIQUIDITY_REMOVED, SignalIds.LARGE_SELLS), alert.newSignals.map { it.id })
        assertEquals("Liquidity removed", alert.reason)
    }

    @Test
    fun fullOnlySignalIsNotNewWhenPreviousCheckWasFast() {
        val prev = snapshot(CAUTION, depth = Depth.FAST)
        val now = verdict(CAUTION, signal(SignalIds.LIQUIDITY_REMOVED, Severity.DANGER), depth = Depth.FULL)
        assertNull(WatchRules.assess(prev, now))
    }

    @Test
    fun deeperCheckThanTheBaselineNeverAlerts() {
        // A full check sees more than the fast baseline by design: neither the level nor a
        // signal is news (the old behavior raised false "got worse" alerts here).
        val prev = snapshot(CAUTION, depth = Depth.FAST)
        assertNull(WatchRules.assess(prev, verdict(DANGER, signal(SignalIds.LIQUIDITY_REMOVED, Severity.DANGER), depth = Depth.FULL)))
        assertNull(WatchRules.assess(prev, verdict(CAUTION, signal(SignalIds.HONEYPOT, Severity.DANGER), depth = Depth.FULL)))
        assertNull(WatchRules.assess(snapshot(CAUTION, depth = null), verdict(DANGER, depth = Depth.FULL)))
    }

    @Test
    fun shallowerCheckAlertsOnLevelButNotOnSignals() {
        val prev = snapshot(CAUTION, warn = setOf(SignalIds.TOP10_SHARE), depth = Depth.FULL)
        // Same level, a signal whose severity differs by depth: not comparable, no alert.
        assertNull(WatchRules.assess(prev, verdict(CAUTION, signal(SignalIds.TOP10_SHARE, Severity.DANGER), depth = Depth.FAST)))
        // The fast level above the full baseline is real (a full verdict is never below its fast level).
        val alert = assertNotNull(
            WatchRules.assess(prev, verdict(DANGER, signal(SignalIds.HONEYPOT, Severity.DANGER, "Can't sell"), depth = Depth.FAST)),
        )
        assertTrue(alert.levelWorsened)
        assertTrue(alert.newSignals.isEmpty())
        assertEquals("Can't sell", alert.reason)
    }

    @Test
    fun snapshotWithoutDepthCountsAsFast() {
        val prev = snapshot(CAUTION, depth = null)
        assertNotNull(WatchRules.assess(prev, verdict(CAUTION, signal(SignalIds.HONEYPOT, Severity.DANGER), depth = Depth.FAST)))
    }

    @Test
    fun afterCheckAcrossDepthsSetsNoNeutralMarker() {
        val token = WatchedToken("Mint111", level = DANGER, lastDepth = Depth.FULL, addedAt = 1, lastCheckedAt = 50)
        val (next, alert) = WatchRules.afterCheck(token, verdict(CAUTION, depth = Depth.FAST), now = 100)
        assertNull(alert)
        assertNull(next.change)
        assertEquals(Depth.FAST, next.lastDepth)
        assertEquals(CAUTION, next.level)
    }

    @Test
    fun signalsDisappearingInAFastCheckAreNotNews() {
        val prev = snapshot(DANGER, danger = setOf(SignalIds.LIQUIDITY_REMOVED, SignalIds.TOP10_SHARE), depth = Depth.FULL)
        val now = verdict(DANGER, signal(SignalIds.TOP10_SHARE, Severity.DANGER), depth = Depth.FAST)
        assertNull(WatchRules.assess(prev, now))
    }

    @Test
    fun improvementWithNewDangerSignalDoesNotAlert() {
        val prev = snapshot(DANGER)
        val now = verdict(CAUTION, signal(SignalIds.HONEYPOT, Severity.DANGER))
        assertNull(WatchRules.assess(prev, now))
    }

    @Test
    fun unknownToCautionWithDangerSignalsDoesNotAlert() {
        val now = verdict(CAUTION, signal(SignalIds.POOL_AGE, Severity.DANGER))
        assertNull(WatchRules.assess(snapshot(UNKNOWN), now))
    }

    @Test
    fun duplicateSignalIdsCountOnce() {
        val now = verdict(CAUTION, signal(SignalIds.HONEYPOT, Severity.DANGER), signal(SignalIds.HONEYPOT, Severity.DANGER))
        val alert = assertNotNull(WatchRules.assess(snapshot(CAUTION), now))
        assertEquals(1, alert.newSignals.size)
    }

    @Test
    fun reasonFallsBackToTopRedFlagThenHeadline() {
        val withFlag = verdict(DANGER, signal(SignalIds.POOL_AGE, Severity.WARN, "Brand-new pool"), signal(SignalIds.LIQUIDITY, Severity.OK, "Deep"))
        // pool_age at warn is not critical, so not new; the level change carries the alert.
        assertEquals("Brand-new pool", WatchRules.assess(snapshot(NO_RED_FLAGS), withFlag)!!.reason)

        val bare = verdict(CAUTION, signal(SignalIds.LIQUIDITY, Severity.OK), headline = "Thin data")
        assertEquals("Thin data", WatchRules.assess(snapshot(NO_RED_FLAGS), bare)!!.reason)
    }

    // --- afterCheck ---

    @Test
    fun afterCheckOnFirstCheckRecordsBaselineWithoutMarker() {
        val token = WatchedToken("Mint111", level = CAUTION, addedAt = 1)
        val (next, alert) = WatchRules.afterCheck(token, verdict(DANGER, signal(SignalIds.HONEYPOT, Severity.DANGER)), now = 100)
        assertNull(alert)
        assertNull(next.change)
        assertEquals(DANGER, next.level)
        assertEquals(listOf(SignalIds.HONEYPOT), next.dangerSignalIds)
        assertEquals(100L, next.lastCheckedAt)
        assertEquals(Depth.FAST, next.lastDepth)
        assertEquals("WIF", next.symbol)
    }

    @Test
    fun afterCheckWorseSetsWorseMarker() {
        val token = WatchedToken("Mint111", level = CAUTION, addedAt = 1, lastCheckedAt = 50)
        val (next, alert) = WatchRules.afterCheck(token, verdict(DANGER, signal(SignalIds.HONEYPOT, Severity.DANGER, "Can't sell")), now = 100)
        assertNotNull(alert)
        assertEquals(WatchChange(CAUTION, DANGER, worse = true, reason = "Can't sell", at = 100), next.change)
    }

    @Test
    fun afterCheckImprovementSetsNeutralMarkerAndNoAlert() {
        val token = WatchedToken("Mint111", level = DANGER, addedAt = 1, lastCheckedAt = 50)
        val (next, alert) = WatchRules.afterCheck(token, verdict(CAUTION), now = 100)
        assertNull(alert)
        assertEquals(WatchChange(DANGER, CAUTION, worse = false, at = 100), next.change)
        assertEquals(CAUTION, next.level)
    }

    @Test
    fun afterCheckWithoutChangeKeepsUnseenMarker() {
        val marker = WatchChange(CAUTION, DANGER, worse = true, reason = "x", at = 10)
        val token = WatchedToken("Mint111", level = DANGER, addedAt = 1, lastCheckedAt = 50, change = marker)
        val (next, alert) = WatchRules.afterCheck(token, verdict(DANGER), now = 100)
        assertNull(alert)
        assertEquals(marker, next.change)
    }

    @Test
    fun partialVerdictNeverAlertsAndIsNotTheBaseline() {
        val marker = WatchChange(CAUTION, DANGER, worse = true, reason = "x", at = 10)
        val token = WatchedToken(
            "Mint111", level = NO_RED_FLAGS, addedAt = 1, lastCheckedAt = 50, lastDepth = Depth.FAST, change = marker,
        )
        val base = verdict(CAUTION, headline = "Some checks could not run right now")
        val partial = base.copy(verdict = base.verdict.copy(partial = true))
        assertNull(WatchRules.assess(token.snapshot, partial))
        // Even a partial DANGER with a new danger signal: not all checks ran, so nothing to compare.
        val partialDanger = verdict(DANGER, signal(SignalIds.HONEYPOT, Severity.DANGER)).let { it.copy(verdict = it.verdict.copy(partial = true)) }
        assertNull(WatchRules.assess(token.snapshot, partialDanger))

        val (next, alert) = WatchRules.afterCheck(token, partial, now = 100)
        assertNull(alert)
        assertEquals("unchanged: no new baseline, no marker, not marked checked", token, next)
        // The next real check still compares with the old baseline.
        val (_, real) = WatchRules.afterCheck(next, verdict(CAUTION), now = 200)
        assertNotNull(real)
    }

    @Test
    fun alertIsNotRepeatedOnTheNextCheck() {
        val token = WatchedToken("Mint111", level = CAUTION, addedAt = 1, lastCheckedAt = 50)
        val worse = verdict(DANGER, signal(SignalIds.HONEYPOT, Severity.DANGER))
        val (once, first) = WatchRules.afterCheck(token, worse, now = 100)
        val (_, second) = WatchRules.afterCheck(once, worse, now = 200)
        assertNotNull(first)
        assertNull(second)
    }

    // --- texts and order ---

    @Test
    fun alertContentForLevelChange() {
        val token = WatchedToken("Mint111", symbol = "WIF", addedAt = 1)
        val alert = WatchAlert(CAUTION, DANGER, true, listOf(signal(SignalIds.LIQUIDITY_REMOVED, Severity.DANGER, "Liquidity removed")), "Liquidity removed")
        val c = WatchAlertContent.of(token, alert)
        assertEquals("WIF got worse: Caution → Danger", c.title)
        assertEquals("Liquidity removed", c.text)
        assertEquals("Liquidity removed\nData: CoinGecko", c.bigText)
    }

    @Test
    fun alertContentForNewFlagListsExtraFlags() {
        val token = WatchedToken("Mint1111111111111111", symbol = "?", addedAt = 1)
        val alert = WatchAlert(
            DANGER, DANGER, false,
            listOf(signal("a", Severity.DANGER, "One"), signal("b", Severity.DANGER, "Two"), signal("c", Severity.DANGER, "Three"), signal("d", Severity.DANGER, "Four")),
            "One",
        )
        val c = WatchAlertContent.of(token, alert)
        assertEquals("Mint…1111 has a new red flag", c.title)
        assertEquals("One\n• Two\n• Three\nData: CoinGecko", c.bigText)
        assertFalse(c.title.contains("safe", ignoreCase = true))
    }

    @Test
    fun displayOrderPutsChangesThenRiskThenNewest() {
        val a = WatchedToken("a", level = NO_RED_FLAGS, addedAt = 5)
        val b = WatchedToken("b", level = DANGER, addedAt = 1)
        val c = WatchedToken("c", level = CAUTION, addedAt = 2)
        val d = WatchedToken("d", level = NO_RED_FLAGS, addedAt = 3, change = WatchChange(DANGER, NO_RED_FLAGS, false, at = 1))
        val e = WatchedToken("e", level = null, addedAt = 4)
        val f = WatchedToken("f", level = DANGER, addedAt = 9)
        assertEquals(listOf("d", "f", "b", "c", "e", "a"), WatchRules.displayOrder(listOf(a, b, c, d, e, f)).map { it.mint })
    }

    private fun <T> assertNotNull(value: T?): T {
        org.junit.Assert.assertNotNull(value)
        return value!!
    }

    private fun assertNotNull(message: String, value: Any?) = org.junit.Assert.assertNotNull(message, value)
}
