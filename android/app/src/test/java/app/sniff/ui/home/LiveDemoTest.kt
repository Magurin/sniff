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
        val none = DemoRotation()
        assertEquals(listOf(LiveDemo.WIF, LiveDemo.BONK, LiveDemo.WIF), (0..2).map { none.next(null) })
        val risky = item("RiskyMint111", "\$RUG", VerdictLevel.DANGER)
        val known = DemoRotation()
        assertEquals(
            listOf(DemoToken("RUG", "RiskyMint111"), LiveDemo.WIF, LiveDemo.BONK, DemoToken("RUG", "RiskyMint111"), LiveDemo.WIF),
            (0..4).map { known.next(risky) },
        )
        val listed = DemoRotation()
        assertEquals(
            "a listed demo token is not repeated",
            listOf(LiveDemo.WIF, LiveDemo.BONK, LiveDemo.WIF),
            (0..2).map { listed.next(item(LiveDemo.BONK.mint, "BONK")) },
        )
        assertEquals("a blank ticker", DemoToken("NEW", "RiskyMint111"), LiveDemo.tokenOf(item("RiskyMint111", " ")))
    }

    @Test
    fun riskyTokenLearnedLateStillComesUpInTheSameRound() {
        val rug = DemoToken("RUG", "RiskyMint111")
        val risky = item(rug.mint, "RUG", VerdictLevel.DANGER)
        val rotation = DemoRotation()
        // The "new" list was still loading on the first run.
        assertEquals(LiveDemo.WIF, rotation.next(null))
        assertEquals(rug, rotation.next(risky))
        assertEquals(LiveDemo.BONK, rotation.next(risky))
        assertEquals("a new round may show it again", rug, rotation.next(risky))
        assertEquals(LiveDemo.WIF, rotation.next(risky))
        // The list lost its risky token: the fallbacks keep rotating.
        assertEquals(LiveDemo.BONK, rotation.next(null))
        assertEquals(LiveDemo.WIF, rotation.next(null))
    }

    @Test
    fun tryAgainAfterATokenIndependentFailureChecksTheSameToken() = runTest {
        listOf(ApiErrorCode.NETWORK, ApiErrorCode.RATE_LIMITED, ApiErrorCode.UPSTREAM).forEach { code ->
            var failing = true
            val verdicts = FakeVerdicts(
                mapOf(
                    LiveDemo.WIF.mint to { if (failing) throw SniffApiException(code, "Unable to resolve host \"api.example\"") else wif },
                    LiveDemo.BONK.mint to { bonk },
                ),
            )
            var picks = 0
            val controller = LiveDemoController(
                LiveDemo("app.sniff", TokenCheck(verdicts, FakeHistory()) { 42L }) { },
                this,
                risky = { picks++; null },
                canNotify = { true },
                stepDelayMs = 10,
            )
            controller.start()
            advanceUntilIdle()
            val failed = controller.state.value as DemoUiState.Done
            assertEquals(LiveDemo.WIF, failed.token)
            assertEquals(code, (failed.outcome as DemoOutcome.Failed).code)

            failing = false
            // Closing the card in between does not lose the token that was never shown.
            controller.dismiss()
            controller.start()
            runCurrent()
            assertTrue("$code: no new pick, straight to the message", controller.state.value is DemoUiState.Running)
            advanceUntilIdle()
            val retried = controller.state.value as DemoUiState.Done
            assertEquals("$code: same token", LiveDemo.WIF, retried.token)
            assertTrue(retried.outcome is DemoOutcome.Alerted)
            assertEquals("$code: the rotation did not advance", 1, picks)

            controller.start()
            advanceUntilIdle()
            assertEquals("$code: then it moves on", LiveDemo.BONK, (controller.state.value as DemoUiState.Done).token)
            assertEquals(2, picks)
        }
    }

    @Test
    fun aTokenThatFailsEveryTimeIsRetriedOnceThenTheDemoMovesOn() = runTest {
        // The backend answers UPSTREAM for one token's own unreadable data too, on every call.
        listOf(ApiErrorCode.NETWORK, ApiErrorCode.RATE_LIMITED, ApiErrorCode.UPSTREAM).forEach { code ->
            val rug = DemoToken("RUG", "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN")
            val verdicts = FakeVerdicts(
                mapOf(
                    rug.mint to { throw SniffApiException(code, "Bad gateway", 502) },
                    LiveDemo.WIF.mint to { wif },
                    LiveDemo.BONK.mint to { bonk },
                ),
            )
            val controller = LiveDemoController(
                LiveDemo("app.sniff", TokenCheck(verdicts, FakeHistory()) { 42L }) { },
                this,
                risky = { item(rug.mint, "RUG", VerdictLevel.DANGER) },
                canNotify = { true },
                stepDelayMs = 10,
            )
            val shown = (0..4).map { run ->
                // Closing the card after the second failure does not bring the token back either.
                if (run == 2) controller.dismiss()
                controller.start()
                advanceUntilIdle()
                val done = controller.state.value as DemoUiState.Done
                done.token to (done.outcome is DemoOutcome.Alerted)
            }
            assertEquals(
                code,
                listOf(rug to false, rug to false, LiveDemo.WIF to true, LiveDemo.BONK to true, rug to false),
                shown,
            )
        }
    }

    @Test
    fun whenEveryCheckFailsEachTokenGetsOneRetry() = runTest {
        // Offline: nothing can be checked, and the demo still walks through its tokens.
        val offline: () -> VerdictResponse = { throw SniffApiException(ApiErrorCode.NETWORK, "Unable to resolve host") }
        val verdicts = FakeVerdicts(mapOf(LiveDemo.WIF.mint to offline, LiveDemo.BONK.mint to offline))
        val controller = LiveDemoController(
            LiveDemo("app.sniff", TokenCheck(verdicts, FakeHistory()) { 42L }) { },
            this,
            risky = { null },
            canNotify = { true },
            stepDelayMs = 10,
        )
        val shown = (0..4).map {
            controller.start()
            advanceUntilIdle()
            (controller.state.value as DemoUiState.Done).token
        }
        assertEquals(listOf(LiveDemo.WIF, LiveDemo.WIF, LiveDemo.BONK, LiveDemo.BONK, LiveDemo.WIF), shown)
    }

    @Test
    fun tryAgainAfterATokenSpecificFailureMovesOn() = runTest {
        val partial = Fixtures.verdictFor(LiveDemo.WIF.mint, "caution").let {
            it.copy(verdict = it.verdict.copy(partial = true, headline = "Some checks could not run right now"))
        }
        // WIF answers partially, BONK is unknown to the backend.
        val verdicts = FakeVerdicts(mapOf(LiveDemo.WIF.mint to { partial }))
        val controller = LiveDemoController(
            LiveDemo("app.sniff", TokenCheck(verdicts, FakeHistory()) { 42L }) { },
            this,
            risky = { null },
            canNotify = { true },
            stepDelayMs = 10,
        )
        val shown = (0..2).map {
            controller.start()
            advanceUntilIdle()
            val done = controller.state.value as DemoUiState.Done
            done.token to (done.outcome as DemoOutcome.Failed).code
        }
        assertEquals(
            listOf(LiveDemo.WIF to LiveDemo.PARTIAL, LiveDemo.BONK to LiveDemo.NOT_FOUND, LiveDemo.WIF to LiveDemo.PARTIAL),
            shown,
        )
    }

    @Test
    fun failureTextNeverShowsTheRawError() {
        val raw = "Unable to resolve host \"sniff-api.example.workers.dev\": No address associated with hostname"
        assertEquals("Can't reach Sniff. Check your connection and try again.", demoFailureText(DemoOutcome.Failed(ApiErrorCode.NETWORK, raw)))
        assertEquals("Too many checks. Wait a moment and try again.", demoFailureText(DemoOutcome.Failed(ApiErrorCode.RATE_LIMITED, raw)))
        assertEquals("CoinGecko did not answer. Try again in a moment.", demoFailureText(DemoOutcome.Failed(ApiErrorCode.UPSTREAM, raw)))
        listOf("ERROR", ApiErrorCode.INVALID_SIGNATURE, "SOMETHING_NEW", "").forEach { code ->
            assertEquals(code, "Something went wrong. Try again.", demoFailureText(DemoOutcome.Failed(code, raw)))
        }
        // Sniff's own sentences stay.
        listOf(LiveDemo.PARTIAL, LiveDemo.NOT_FOUND, LiveDemo.NO_ADDRESS).forEach { code ->
            assertEquals(
                code,
                "Could not check the token right now. No address found in the message.",
                demoFailureText(DemoOutcome.Failed(code, "No address found in the message.")),
            )
        }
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
