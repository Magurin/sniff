package app.sniff.capture

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Scans incoming notifications of allowed apps for token addresses. Stub; owner: stream C.
 * Notification text never leaves the device and is never logged.
 */
class SniffNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Stream C.
    }
}
