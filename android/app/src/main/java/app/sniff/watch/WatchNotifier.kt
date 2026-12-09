package app.sniff.watch

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.sniff.R
import app.sniff.core.model.VerdictLevel
import app.sniff.notify.VerdictNotifier

/**
 * Posts "got worse" alerts for watched tokens on the verdict channels owned by [VerdictNotifier]
 * (danger / caution), with the CoinGecko attribution. Tapping opens the token screen through the
 * same intent as the capture alerts. Silently does nothing without notification permission.
 */
class WatchNotifier(private val context: Context) : WatchAlertSink {

    private val verdictNotifier = VerdictNotifier(context)
    private val manager = NotificationManagerCompat.from(context)

    fun canNotify(): Boolean = verdictNotifier.canNotify()

    override fun post(token: WatchedToken, alert: WatchAlert) {
        verdictNotifier.ensureChannels()
        if (!canNotify()) return
        val content = WatchAlertContent.of(token, alert)
        val id = notificationId(token.mint)
        val open = PendingIntent.getActivity(
            context,
            id,
            VerdictNotifier.openTokenIntent(context, token.mint),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val danger = alert.to == VerdictLevel.DANGER
        val notification = NotificationCompat.Builder(context, if (danger) CHANNEL_DANGER else CHANNEL_CAUTION)
            .setSmallIcon(R.drawable.ic_tile_sniff)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setSubText(WatchAlertContent.ATTRIBUTION)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.bigText))
            .setColor(if (danger) COLOR_DANGER else COLOR_CAUTION)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .addAction(0, "Open", open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    companion object {
        // Channel ids and colors created by VerdictNotifier.ensureChannels().
        private const val CHANNEL_DANGER = "verdict_danger"
        private const val CHANNEL_CAUTION = "verdict_caution"
        private const val COLOR_DANGER = 0xFFE5484D.toInt()
        private const val COLOR_CAUTION = 0xFFF5A524.toInt()

        /** Separate from the capture alert's id so a watch alert does not replace it. */
        fun notificationId(mint: String): Int = ("watch:$mint").hashCode()
    }
}
