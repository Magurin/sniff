package app.sniff.capture

import app.sniff.core.extract.TokenExtractor
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.Depth
import app.sniff.core.model.Settings
import app.sniff.core.model.VerdictResponse
import app.sniff.notify.allows

/**
 * Decides what to do with one posted notification: is the app allowed, which addresses are new,
 * then a `fast` verdict per address, history, and an alert. Android-free so it can be unit tested;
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

        val addresses = TokenExtractor.extract(text, ownWallet())
            .filter { gate.tryPass(it) }
            .take(MAX_CHECKS_PER_NOTIFICATION)

        return addresses.map { address ->
            val result = check.check(address, CaptureSource.NOTIFICATION, packageName, Depth.FAST)
            if (result is CheckResult.Found) {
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

    companion object {
        /** One message with a list of addresses must not fan out into many calls and alerts. */
        const val MAX_CHECKS_PER_NOTIFICATION = 3
    }
}
