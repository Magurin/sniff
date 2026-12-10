package app.sniff.capture

import app.sniff.core.extract.TokenExtractor
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.Depth
import app.sniff.core.model.Settings
import app.sniff.core.model.VerdictResponse
import app.sniff.notify.allows

/**
 * Decides what to do with one posted notification: is the app allowed, which addresses are new,
 * then a `fast` verdict per address (at most [MAX_CHECKS_PER_NOTIFICATION]), history, and an alert.
 * An address is paused for [RepeatGate.DEFAULT_COOLDOWN_MS] once the backend answered (token or
 * not found), and only for [RETRY_PAUSE_MS] after a failed check or a partial verdict (v1.2
 * `verdict.partial`: some checks could not run), which never raises an alert. Android-free so it can be unit tested;
 * [SniffNotificationListener] feeds it.
 *
 * Every found token goes to history; only levels that [Settings.alertFilter] allows raise an alert.
 *
 * Privacy: [text] is only searched in memory. It is never logged, stored or sent.
 */
class NotificationCapture(
    private val ownPackage: String,
    private val settings: suspend () -> Settings,
    private val ownWallet: suspend () -> String?,
    private val check: TokenCheck,
    private val gate: RepeatGate,
    /** Posts the alert; the second argument is the package the notification came from. */
    private val alert: (verdict: VerdictResponse, sourcePackage: String) -> Unit,
    /** Packages allowed on top of the settings, e.g. `com.android.shell` in debug builds for adb tests. */
    private val extraAllowedPackages: suspend () -> Set<String> = { emptySet() },
) {
    /** Returns the results of the checks it ran (for tests); empty when it skipped the notification. */
    suspend fun onPosted(packageName: String, text: String): List<CheckResult> {
        if (packageName == ownPackage) return emptyList()
        if (text.length < 32) return emptyList()
        val current = settings()
        if (!current.notificationCaptureEnabled) return emptyList()
        if (packageName !in current.allowedPackages && packageName !in extraAllowedPackages()) return emptyList()

        // Hold each address while it is checked, so a re-posted copy of this notification (or a
        // burst of them) does not check it again meanwhile. The sequence is lazy: only the first
        // [MAX_CHECKS_PER_NOTIFICATION] new addresses are held; the rest stay free for a later post.
        val addresses = TokenExtractor.extract(text, ownWallet())
            .asSequence()
            .filter { gate.tryPass(it, IN_FLIGHT_HOLD_MS) }
            .take(MAX_CHECKS_PER_NOTIFICATION)
            .toList()

        return addresses.map { address ->
            // Found and NotFound are answers: pause the full cooldown. A network, rate-limit or
            // upstream failure (or a crash, or cancellation) only pauses briefly, so a later post retries.
            // A partial verdict (v1.2: some checks could not run) is not an answer either: its
            // CAUTION only means "not checked", so it neither alerts nor holds the full pause.
            var answered = false
            val result = try {
                check.check(address, CaptureSource.NOTIFICATION, packageName, Depth.FAST)
                    .also { answered = it.isAnswer() }
            } finally {
                if (answered) gate.mark(address) else gate.mark(address, RETRY_PAUSE_MS)
            }
            if (result is CheckResult.Found && !result.verdict.verdict.partial) {
                val mint = result.verdict.mint
                // A pool address resolves to its token: one alert per token, whichever address came in.
                val fresh = mint == address || gate.tryPass(mint)
                if (fresh && current.alertFilter.allows(result.verdict.verdict.level)) {
                    alert(result.verdict, packageName)
                }
            }
            result
        }
    }

    private fun CheckResult.isAnswer(): Boolean = when (this) {
        is CheckResult.Found -> !verdict.verdict.partial
        is CheckResult.NotFound -> true
        is CheckResult.Failed -> false
    }

    companion object {
        /** One message with a list of addresses must not fan out into many calls and alerts. */
        const val MAX_CHECKS_PER_NOTIFICATION = 3

        /** How long an address is held while its check runs (longer than the HTTP call timeout). */
        const val IN_FLIGHT_HOLD_MS = 60_000L

        /** Pause after a failed check (network, rate limit, upstream) before the next post may retry. */
        const val RETRY_PAUSE_MS = 30_000L
    }
}
