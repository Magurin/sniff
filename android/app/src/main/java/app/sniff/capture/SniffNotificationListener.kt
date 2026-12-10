package app.sniff.capture

import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.os.BundleCompat
import app.sniff.AppContainer
import app.sniff.BuildConfig
import app.sniff.appContainer
import app.sniff.core.model.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Scans incoming notifications of allowed apps for token addresses and alerts with a verdict.
 * Notification text never leaves the device and is never logged: only the extracted address is
 * sent to the backend. Work runs on a bounded queue ([NotificationWorkQueue]): two checks at a
 * time, the oldest waiting notification dropped in a burst.
 */
class SniffNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return
        val text = collectText(notification.extras ?: return)
        if (text.length < 32) return
        workQueue(applicationContext).submit(Posted(sbn.packageName, text))
    }

    /** One notification waiting to be checked. The text stays in memory only. */
    private class Posted(val packageName: String, val text: String)

    companion object {
        private const val TAG = "SniffCapture"
        private const val SHELL_PACKAGE = "com.android.shell"

        /** Process-wide, so a listener rebind does not reset the 10-minute repeat pause. */
        private val gate = RepeatGate()

        /** Cap on the text searched per notification (a long inbox or chat history). */
        const val MAX_TEXT_CHARS = 64 * 1024

        /** Process-wide like [gate]: two checks at a time, newest notifications win in a burst. */
        @Volatile
        private var queue: NotificationWorkQueue<Posted>? = null

        @Synchronized
        private fun workQueue(context: Context): NotificationWorkQueue<Posted> {
            queue?.let { return it }
            val container = context.applicationContext.appContainer
            // Built by the first worker, not here: this runs on the main thread (listener
            // callbacks do), and the capture pulls in the api, OkHttp, both stores and the notifier.
            val ownPackage = context.packageName
            val capture by lazy { buildCapture(container, ownPackage) }
            return NotificationWorkQueue<Posted>(
                scope = container.appScope,
                workers = 2,
                capacity = 8,
                // Never the text or the addresses: only the failure type.
                onError = { e -> Log.w(TAG, "notification check failed: ${e.javaClass.simpleName}") },
            ) { posted ->
                val results = capture.onPosted(posted.packageName, posted.text)
                // Counts only: never the text, never the addresses.
                if (results.isNotEmpty()) Log.d(TAG, "checked ${results.size} address(es) from a notification")
            }.also { queue = it }
        }

        private fun buildCapture(container: AppContainer, ownPackage: String) = NotificationCapture(
            ownPackage = ownPackage,
            settings = {
                try {
                    container.settings.settings.first()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Settings()
                }
            },
            ownWallet = { container.wallet.session.value?.address },
            check = TokenCheck(container.verdicts, container.history),
            gate = gate,
            alert = { verdict, sourcePackage -> container.notifier.show(verdict, sourcePackage) },
            // `adb shell cmd notification post` posts as the shell: lets debug builds be tested by hand
            // (until the shell is muted from an alert).
            extraAllowedPackages = {
                if (!BuildConfig.DEBUG) {
                    emptySet()
                } else {
                    val muted = try {
                        container.settingsStore.mutedPackages.first()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptySet()
                    }
                    setOf(SHELL_PACKAGE) - muted
                }
            },
        )

        /** Title, text, big text, inbox lines and messaging-style messages, one per line. */
        fun collectText(extras: Bundle): String {
            val parts = ArrayList<CharSequence>()
            extras.getCharSequence(Notification.EXTRA_TITLE)?.let(parts::add)
            extras.getCharSequence(Notification.EXTRA_TEXT)?.let(parts::add)
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let(parts::add)
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.filterNotNull()?.let(parts::addAll)
            BundleCompat.getParcelableArray(extras, Notification.EXTRA_MESSAGES, Parcelable::class.java)
                ?.forEach { message -> (message as? Bundle)?.getCharSequence(KEY_MESSAGE_TEXT)?.let(parts::add) }
            return parts.joinToString("\n").take(MAX_TEXT_CHARS)
        }

        /** Key of the text inside each bundle of [Notification.EXTRA_MESSAGES] (MessagingStyle.Message). */
        private const val KEY_MESSAGE_TEXT = "text"
    }
}
