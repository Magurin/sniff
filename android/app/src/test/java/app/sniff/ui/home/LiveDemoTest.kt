package app.sniff.ui.home

import app.sniff.capture.FakeHistory
import app.sniff.capture.FakeVerdicts
import app.sniff.capture.Fixtures
import app.sniff.capture.TokenCheck
import app.sniff.core.extract.TokenExtractor
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.Depth
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveDemoTest {
    private val wif = Fixtures.verdictFor(LiveDemo.WIF.mint, "no-red-flags")
    private val bonk = Fixtures.verdictFor(LiveDemo.BONK.mint, "no-red-flags")
    private val verdicts = FakeVerdicts(mapOf(LiveDemo.WIF.mint to { wif }, LiveDemo.BONK.mint to { bonk }))
    private val history = FakeHistory()
    private val alerts = mutableListOf<VerdictResponse>()
    private val demo = LiveDemo("app.sniff", TokenCheck(verdicts, history) { 42L }) { alerts += it }

    @Test
    fun messageGoesThroughTheExtractorLikeAChat() {
        listOf(LiveDemo.WIF, LiveDemo.BONK).forEach { token ->
            val message = LiveDemo.messageFor(token)
            assertEquals(listOf(token.mint), TokenExtractor.extract(message))
            assertFalse(Regex("\\b(safe|guaranteed)\\b", RegexOption.IGNORE_CASE).containsMatchIn(message))
        }
    }

    @Test
    fun runChecksRecordsAndAlerts() = runTest {
        val outcome = demo.run(LiveDemo.WIF)
        assertEquals(DemoOutcome.Alerted(wif), outcome)
        assertEquals(listOf(wif), alerts)
        assertEquals(listOf(LiveDemo.WIF.mint to Depth.FAST), verdicts.calls)
        val entry: HistoryEntry = history.recorded.single()
        assertEquals(CaptureSource.NOTIFICATION, entry.source)
        assertEquals(LiveDemo.DEMO_PACKAGE, entry.sourcePackage)
        assertEquals("Live demo", sourceLabel(entry))
    }

    @Test
    fun repeatedDemoAlertsAgain() = runTest {
        demo.run(LiveDemo.WIF)
        demo.run(LiveDemo.WIF)
        assertEquals("no repeat pause for the demo", 2, alerts.size)
    }

    @Test
    fun partialVerdictIsReportedLikeAFailedCheck() = runTest {
        val partial = Fixtures.verdictFor(LiveDemo.WIF.mint, "caution").let {
            it.copy(verdict = it.verdict.copy(partial = true, headline = "Some checks could not run right now"))
        }
        val outcome = LiveDemo("app.sniff", TokenCheck(FakeVerdicts(mapOf(LiveDemo.WIF.mint to { partial })), history)) { alerts += it }
            .run(LiveDemo.WIF)
        assertTrue("not shown as CAUTION: $outcome", outcome is DemoOutcome.Failed)
        assertEquals(LiveDemo.PARTIAL, (outcome as DemoOutcome.Failed).code)
        assertTrue(alerts.isEmpty())
    }

    @Test
    fun failuresAreReported() = runTest {
        val failing = FakeVerdicts(mapOf(LiveDemo.WIF.mint to { throw SniffApiException(ApiErrorCode.UPSTREAM, "CoinGecko down", 502) }))
        val outcome = LiveDemo("app.sniff", TokenCheck(failing, history)) { alerts += it }.run(LiveDemo.WIF)
        assertTrue(outcome is DemoOutcome.Failed)
        assertEquals(ApiErrorCode.UPSTREAM, (outcome as DemoOutcome.Failed).code)
        assertTrue(alerts.isEmpty())
        val unknown = LiveDemo("app.sniff", TokenCheck(FakeVerdicts(emptyMap()), history)) { alerts += it }.run(LiveDemo.BONK)
        assertEquals("NOT_FOUND", (unknown as DemoOutcome.Failed).code)
    }

    @Test
    fun rotationLeadsWithARiskyNewTokenWhenKnown() {
        assertEquals(listOf(LiveDemo.WIF, LiveDemo.BONK, LiveDemo.WIF), (0..2).map { LiveDemo.tokenFor(it, null) })
        val risky = item("RiskyMint111", "\$RUG", VerdictLevel.DANGER)
        assertEquals(
            listOf(DemoToken("RUG", "RiskyMint111"), LiveDemo.WIF, LiveDemo.BONK, DemoToken("RUG", "RiskyMint111")),
            (0..3).map { LiveDemo.tokenFor(it, risky) },
        )
        assertEquals("a listed demo token is not repeated", LiveDemo.BONK, LiveDemo.tokenFor(1, item(LiveDemo.BONK.mint, "BONK")))
    }

    @Test
    fun controllerWaitsForTheRiskyPickAndLeadsWithIt() = runTest {
        val riskyMint = "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN"
        val riskyVerdict = Fixtures.verdictFor(riskyMint, "danger")
        val verdicts = FakeVerdicts(mapOf(riskyMint to { riskyVerdict }, LiveDemo.WIF.mint to { wif }))
        val demo = LiveDemo("app.sniff", TokenCheck(verdicts, history) { 42L }) { alerts += it }
        val controller = LiveDemoController(
            demo,
            this,
            risky = {
                kotlinx.coroutines.delay(500)
                item(riskyMint, "RUG", VerdictLevel.DANGER)
            },
            canNotify = { true },
            stepDelayMs = 10,
        )
        controller.start()
        runCurrent()
        assertEquals(DemoUiState.Preparing, controller.state.value)
        advanceUntilIdle()
        val done = controller.state.value as DemoUiState.Done
        assertEquals(DemoToken("RUG", riskyMint), done.token)
        assertEquals(VerdictLevel.DANGER, (done.outcome as DemoOutcome.Alerted).verdict.verdict.level)
        assertEquals("Live demo", LiveDemo.SOURCE_LABEL)
    }

    @Test
    fun failingRiskyPickFallsBackToWif() = runTest {
        val controller = LiveDemoController(demo, this, risky = { error("offline") }, canNotify = { true }, stepDelayMs = 10)
        controller.start()
        advanceUntilIdle()
        assertEquals(LiveDemo.WIF, (controller.state.value as DemoUiState.Done).token)
    }

    @Test
    fun controllerStepsThenReports() = runTest {
        var allowed = true
        val controller = LiveDemoController(demo, this, risky = { null }, canNotify = { allowed }, stepDelayMs = 10)
        controller.start()
        controller.start() // ignored while running
        advanceUntilIdle()
        val done = controller.state.value as DemoUiState.Done
        assertEquals(LiveDemo.WIF, done.token)
        assertTrue(done.notified)
        assertEquals(1, alerts.size)

        allowed = false
        controller.start()
        advanceUntilIdle()
        val second = controller.state.value as DemoUiState.Done
        assertEquals("rotates", LiveDemo.BONK, second.token)
        assertFalse("reports blocked notifications", second.notified)
        assertEquals(VerdictLevel.NO_RED_FLAGS, ((second.outcome as DemoOutcome.Alerted).verdict.verdict.level))

        controller.dismiss()
        assertEquals(DemoUiState.Idle, controller.state.value)
    }
}
