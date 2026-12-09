package app.sniff.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import app.sniff.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Handles the "Mute <app>" action of a verdict alert: removes the app from the allow-list
 * (`Settings.allowedPackages`), dismisses the alert and confirms with a toast.
 * Not exported: only Sniff's own PendingIntents reach it.
 */
class AlertActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_MUTE_APP) return
        val pkg = intent.getStringExtra(EXTRA_PACKAGE)?.takeIf { it.isNotBlank() } ?: return
        val label = intent.getStringExtra(EXTRA_LABEL) ?: pkg
        if (intent.hasExtra(EXTRA_NOTIFICATION_ID)) {
            VerdictNotifier.cancel(context, intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0))
        }
        Toast.makeText(context.applicationContext, VerdictNotificationContent.mutedToast(label), Toast.LENGTH_SHORT).show()

        val container = context.appContainer
        val pending = goAsync()
        container.appScope.launch {
            try {
                container.settingsStore.muteApp(pkg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "mute failed: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "SniffAlerts"
        const val ACTION_MUTE_APP = "app.sniff.action.MUTE_APP"
        const val EXTRA_PACKAGE = "app.sniff.extra.PACKAGE"
        const val EXTRA_LABEL = "app.sniff.extra.APP_LABEL"
        const val EXTRA_NOTIFICATION_ID = "app.sniff.extra.NOTIFICATION_ID"

        /** Explicit intent for the "Mute" action of the alert [notificationId]. */
        fun muteIntent(context: Context, pkg: String, label: String, notificationId: Int): Intent =
            Intent(context, AlertActionReceiver::class.java)
                .setAction(ACTION_MUTE_APP)
                // Distinct data per app keeps PendingIntents of different alerts apart.
                .setData(android.net.Uri.parse("sniff://mute/$pkg"))
                .putExtra(EXTRA_PACKAGE, pkg)
                .putExtra(EXTRA_LABEL, label)
                .putExtra(EXTRA_NOTIFICATION_ID, notificationId)
    }
}
