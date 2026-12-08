package app.sniff.capture

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.Depth
import app.sniff.core.model.Settings
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        alert = { alerts += it },
        extraAllowedPackages = extra,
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

    @Test fun shortTextSkippedWithoutReadingSettings() = runTest {
        var read = false
        val c = NotificationCapture(
            ownPackage = "app.sniff",
            settings = { read = true; settings },
            ownWallet = { null },
            check = TokenCheck(verdicts(), history, clock),
            gate = RepeatGate(clock = clock),
            alert = {},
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
            alert = { alerts += it },
        )
        c.onPosted(telegram, mintA)
        assertEquals(1, alerts.size)
    }
}
