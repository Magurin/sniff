package app.sniff.capture

import app.sniff.core.model.AlertFilter
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.Depth
import app.sniff.core.model.Settings
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.notify.allows
import app.sniff.core.model.VerdictRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCaptureTest {

    private val telegram = "org.telegram.messenger"
    private val mintA = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    private val mintB = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"
    private val pool = "6nJtok8hyuJFGAC2VYfFuoG5TjZkGdQBwhQwJcgn9T7Q"
    private val wallet = "3fh1VqUoSyHL9rS8GKsqqacwUhR9nLuSxZm2aNgJGrjz"

    private val clock = FakeClock()
    private val history = FakeHistory()
    private val alerts = mutableListOf<VerdictResponse>()
    private val alertSources = mutableListOf<String>()
    private var settings = Settings()
    private var own: String? = null

    private fun capture(
        verdicts: FakeVerdicts,
        extra: Set<String> = emptySet(),
    ) = NotificationCapture(
        ownPackage = "app.sniff",
        settings = { settings },
        ownWallet = { own },
        check = TokenCheck(verdicts, history, clock),
        gate = RepeatGate(clock = clock),
        alert = { v, pkg -> alerts += v; alertSources += pkg },
        extraAllowedPackages = { extra },
    )

    private fun verdicts(vararg mints: String) =
        FakeVerdicts(mints.associateWith { m -> { Fixtures.verdictFor(m) } })

    @Test fun allowedAppAlertsAndRecordsHistory() = runTest {
        val v = verdicts(mintA)
        capture(v).onPosted(telegram, "Alpha Calls\nape now $mintA")
        assertEquals(listOf(mintA to Depth.FAST), v.calls)
        assertEquals(listOf(mintA), alerts.map { it.mint })
        val entry = history.recorded.single()
        assertEquals(mintA, entry.address)
        assertEquals(mintA, entry.mint)
        assertEquals(CaptureSource.NOTIFICATION, entry.source)
        assertEquals(telegram, entry.sourcePackage)
        assertEquals(VerdictLevel.DANGER, entry.level)
        assertEquals("MFROG", entry.symbol)
        assertEquals(clock.now, entry.capturedAtEpochMs)
    }

    @Test fun appNotInAllowListIgnored() = runTest {
        val v = verdicts(mintA)
        capture(v).onPosted("com.example.game", "free $mintA")
        assertTrue(v.calls.isEmpty())
        assertTrue(alerts.isEmpty())
    }

    @Test fun extraAllowedPackageAccepted() = runTest {
        val v = verdicts(mintA)
        capture(v, extra = setOf("com.android.shell")).onPosted("com.android.shell", "ape now $mintA")
        assertEquals(1, alerts.size)
    }

    @Test fun ownNotificationsIgnored() = runTest {
        settings = Settings(allowedPackages = setOf("app.sniff"))
        val v = verdicts(mintA)
        capture(v).onPosted("app.sniff", "Danger: $mintA")
        assertTrue(v.calls.isEmpty())
    }

    @Test fun masterSwitchOff() = runTest {
        settings = Settings(notificationCaptureEnabled = false)
        val v = verdicts(mintA)
        capture(v).onPosted(telegram, mintA)
        assertTrue(v.calls.isEmpty())
    }

    @Test fun sameMintPausedForTenMinutes() = runTest {
        val v = verdicts(mintA)
        val c = capture(v)
        c.onPosted(telegram, "ape $mintA")
        clock.now += 9 * 60 * 1000L
        c.onPosted(telegram, "again $mintA")
        assertEquals(1, v.calls.size)
        clock.now += 61 * 1000L
        c.onPosted(telegram, "and again $mintA")
        assertEquals(2, v.calls.size)
        assertEquals(2, alerts.size)
    }

    @Test fun pauseIsPerMint() = runTest {
        val v = verdicts(mintA, mintB)
        val c = capture(v)
        c.onPosted(telegram, mintA)
        c.onPosted(telegram, "$mintA and now $mintB")
        assertEquals(listOf(mintA, mintB), v.calls.map { it.first })
    }

    @Test fun poolResolvingToRecentMintDoesNotAlertTwice() = runTest {
        val v = FakeVerdicts(mapOf(mintA to { Fixtures.verdictFor(mintA) }, pool to { Fixtures.verdictFor(mintA) }))
        val c = capture(v)
        c.onPosted(telegram, mintA)
        c.onPosted(telegram, "pool https://dexscreener.com/solana/$pool")
        assertEquals(2, v.calls.size)
        assertEquals(1, alerts.size)
    }

    @Test fun ownWalletNotChecked() = runTest {
        own = wallet
        val v = verdicts(mintA, wallet)
        capture(v).onPosted(telegram, "send to $wallet, then buy $mintA")
        assertEquals(listOf(mintA), v.calls.map { it.first })
    }

    @Test fun notFoundIsSilentAndNotRecorded() = runTest {
        val v = verdicts()
        val results = capture(v).onPosted(telegram, "random $mintA")
        assertTrue(results.single() is CheckResult.NotFound)
        assertTrue(alerts.isEmpty())
        assertTrue(history.recorded.isEmpty())
    }

    @Test fun upstreamFailureRecordedWithoutVerdict() = runTest {
        val v = FakeVerdicts(mapOf(mintA to { throw SniffApiException(ApiErrorCode.UPSTREAM, "CoinGecko failed", 502) }))
        val results = capture(v).onPosted(telegram, mintA)
        assertTrue(results.single() is CheckResult.Failed)
        assertTrue(alerts.isEmpty())
        val entry = history.recorded.single()
        assertEquals(mintA, entry.address)
        assertNull(entry.level)
    }

    @Test fun atMostThreeChecksPerNotification() = runTest {
        val many = (0 until 6).map { "1111111111111111111111111111111" + "23456789"[it] }
        val v = verdicts(*many.toTypedArray())
        capture(v).onPosted(telegram, many.joinToString(" "))
        assertEquals(NotificationCapture.MAX_CHECKS_PER_NOTIFICATION, v.calls.size)
    }

    @Test fun addressesBeyondTheCapAreLeftForTheNextPost() = runTest {
        val many = (0 until 6).map { "1111111111111111111111111111111" + "23456789"[it] }
        val v = verdicts(*many.toTypedArray())
        val c = capture(v)
        val text = many.joinToString(" ")
        c.onPosted(telegram, text)
        assertEquals(3, v.calls.size)
        // The re-post (a messenger adds a message) checks the three that were not checked yet.
        c.onPosted(telegram, text)
        assertEquals(many.toSet(), v.calls.map { it.first }.toSet())
        assertEquals(6, v.calls.size)
        // All six are now paused.
        c.onPosted(telegram, text)
        assertEquals(6, v.calls.size)
    }

    @Test fun failedCheckIsRetriedAfterAShortPause() = runTest {
        listOf(ApiErrorCode.UPSTREAM, ApiErrorCode.NETWORK, ApiErrorCode.RATE_LIMITED).forEach { code ->
            var failing = true
            val v = FakeVerdicts(mapOf(mintA to { if (failing) throw SniffApiException(code, "failed") else Fixtures.verdictFor(mintA) }))
            val c = capture(v)
            alerts.clear()
            c.onPosted(telegram, mintA)
            c.onPosted(telegram, "again $mintA")
            assertEquals("$code: paused right after the failure", 1, v.calls.size)

            clock.now += NotificationCapture.RETRY_PAUSE_MS
            failing = false
            c.onPosted(telegram, "and again $mintA")
            assertEquals("$code: retried after the short pause", 2, v.calls.size)
            assertEquals(1, alerts.size)

            // Answered: now the full ten-minute pause.
            clock.now += NotificationCapture.RETRY_PAUSE_MS
            c.onPosted(telegram, mintA)
            assertEquals(2, v.calls.size)
            clock.now += RepeatGate.DEFAULT_COOLDOWN_MS
        }
    }

    @Test fun partialVerdictNeverAlertsAndIsRetriedAfterAShortPause() = runTest {
        var partial = true
        val v = FakeVerdicts(
            mapOf(
                mintA to {
                    val real = Fixtures.verdictFor(mintA, "caution")
                    if (partial) real.copy(verdict = real.verdict.copy(partial = true, headline = "Some checks could not run right now")) else real
                },
            ),
        )
        val c = capture(v)
        c.onPosted(telegram, "ape $mintA")
        assertTrue("a partial CAUTION is not an alert", alerts.isEmpty())
        // History keeps the token but not the level nobody found.
        val entry = history.recorded.single()
        assertEquals(mintA, entry.mint)
        assertNull(entry.level)
        assertNull(entry.headline)

        c.onPosted(telegram, "again $mintA")
        assertEquals("paused right after the partial answer", 1, v.calls.size)

        clock.now += NotificationCapture.RETRY_PAUSE_MS
        partial = false
        c.onPosted(telegram, "and again $mintA")
        assertEquals("retried after the short pause, not ten minutes", 2, v.calls.size)
        assertEquals(listOf(mintA), alerts.map { it.mint })
        assertEquals(VerdictLevel.CAUTION, history.recorded.last().level)
    }

    @Test fun notFoundIsPausedLikeAnAnswer() = runTest {
        val v = verdicts()
        val c = capture(v)
        c.onPosted(telegram, mintA)
        clock.now += NotificationCapture.RETRY_PAUSE_MS
        c.onPosted(telegram, mintA)
        assertEquals(1, v.calls.size)
    }

    @Test fun burstOfRepostsChecksEachAddressOnce() = runTest {
        val slow = object : VerdictRepository {
            var calls = 0
            override suspend fun get(address: String, depth: Depth, forceRefresh: Boolean): VerdictResponse {
                calls++
                delay(1_000)
                return Fixtures.verdictFor(address)
            }
            override fun cached(address: String): VerdictResponse? = null
        }
        val c = NotificationCapture(
            ownPackage = "app.sniff",
            settings = { settings },
            ownWallet = { null },
            check = TokenCheck(slow, history, clock),
            gate = RepeatGate(clock = clock),
            alert = { v, _ -> alerts += v },
        )
        // Five copies of the same chat arrive while the first check is still running.
        val jobs = (0 until 5).map { launch { c.onPosted(telegram, "ape $mintA and $mintB") } }
        jobs.forEach { it.join() }
        assertEquals(2, slow.calls)
        assertEquals(setOf(mintA, mintB), alerts.map { it.mint }.toSet())
        assertEquals(2, alerts.size)
    }

    @Test fun crashedCheckOnlyPausesBriefly() = runTest {
        var crash = true
        val v = FakeVerdicts(mapOf(mintA to { if (crash) throw IllegalStateException("bug") else Fixtures.verdictFor(mintA) }))
        val c = capture(v)
        try {
            c.onPosted(telegram, mintA)
            fail("expected the bug to propagate")
        } catch (_: IllegalStateException) {
            // The listener's queue logs it.
        }
        crash = false
        clock.now += NotificationCapture.RETRY_PAUSE_MS
        c.onPosted(telegram, mintA)
        assertEquals(2, v.calls.size)
    }

    @Test fun shortTextSkippedWithoutReadingSettings() = runTest {
        var read = false
        val c = NotificationCapture(
            ownPackage = "app.sniff",
            settings = { read = true; settings },
            ownWallet = { null },
            check = TokenCheck(verdicts(), history, clock),
            gate = RepeatGate(clock = clock),
            alert = { _, _ -> },
        )
        c.onPosted(telegram, "gm")
        assertTrue(!read)
    }

    @Test fun historyFailureDoesNotBlockAlert() = runTest {
        val c = NotificationCapture(
            ownPackage = "app.sniff",
            settings = { settings },
            ownWallet = { null },
            check = TokenCheck(verdicts(mintA), FakeHistory(failing = true), clock),
            gate = RepeatGate(clock = clock),
            alert = { v, pkg -> alerts += v; alertSources += pkg },
        )
        c.onPosted(telegram, mintA)
        assertEquals(1, alerts.size)
    }

    @Test fun alertKnowsWhichAppItCameFrom() = runTest {
        settings = Settings(allowedPackages = setOf(telegram, "com.discord"))
        val c = capture(verdicts(mintA, mintB))
        c.onPosted(telegram, mintA)
        c.onPosted("com.discord", mintB)
        assertEquals(listOf(telegram, "com.discord"), alertSources)
    }

    private fun levelVerdicts() = FakeVerdicts(
        mapOf(
            mintA to { Fixtures.verdictFor(mintA, "danger") },
            mintB to { Fixtures.verdictFor(mintB, "caution") },
            pool to { Fixtures.verdictFor(pool, "no-red-flags") },
            wallet to { Fixtures.verdictFor(wallet, "unknown") },
        ),
    )

    @Test fun riskyOnlyAlertsOnDangerAndCautionButRecordsEveryLevel() = runTest {
        settings = Settings(alertFilter = AlertFilter.RISKY_ONLY)
        val c = capture(levelVerdicts())
        c.onPosted(telegram, "$mintA $mintB")
        c.onPosted(telegram, "$pool $wallet")
        assertEquals(listOf(mintA, mintB), alerts.map { it.mint })
        assertEquals(listOf(mintA, mintB, pool, wallet), history.recorded.map { it.address })
        assertEquals(
            listOf(VerdictLevel.DANGER, VerdictLevel.CAUTION, VerdictLevel.NO_RED_FLAGS, VerdictLevel.UNKNOWN),
            history.recorded.map { it.level },
        )
    }

    @Test fun allFilterAlertsOnEveryLevel() = runTest {
        settings = Settings(alertFilter = AlertFilter.ALL)
        val c = capture(levelVerdicts())
        c.onPosted(telegram, "$mintA $mintB")
        c.onPosted(telegram, "$pool $wallet")
        assertEquals(4, alerts.size)
    }

    @Test fun filteredLevelStillPausesTheMint() = runTest {
        settings = Settings(alertFilter = AlertFilter.RISKY_ONLY)
        val v = levelVerdicts()
        val c = capture(v)
        c.onPosted(telegram, pool)
        c.onPosted(telegram, "again $pool")
        assertEquals(1, v.calls.size)
        assertTrue(alerts.isEmpty())
    }

    @Test fun filterIsReadPerNotification() = runTest {
        val c = capture(levelVerdicts())
        settings = Settings(alertFilter = AlertFilter.RISKY_ONLY)
        c.onPosted(telegram, pool)
        settings = Settings(alertFilter = AlertFilter.ALL)
        c.onPosted(telegram, wallet)
        assertEquals(listOf(wallet), alerts.map { it.mint })
    }

    @Test fun alertPolicy() {
        VerdictLevel.entries.forEach { assertTrue(AlertFilter.ALL.allows(it)) }
        assertTrue(AlertFilter.RISKY_ONLY.allows(VerdictLevel.DANGER))
        assertTrue(AlertFilter.RISKY_ONLY.allows(VerdictLevel.CAUTION))
        assertFalse(AlertFilter.RISKY_ONLY.allows(VerdictLevel.NO_RED_FLAGS))
        assertFalse(AlertFilter.RISKY_ONLY.allows(VerdictLevel.UNKNOWN))
    }
}
