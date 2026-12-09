package app.sniff.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.sniff.MainActivity
import app.sniff.R
import app.sniff.capture.CaptureIntents
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.ui.settings.KnownApps

/**
 * Notification channels per verdict level and the verdict notification itself, with the
 * CoinGecko attribution line. Owner: stream C.
 *
 * Tapping the alert or "Details" starts [MainActivity] with action [ACTION_OPEN_TOKEN] and the mint
 * in [EXTRA_MINT] (also as the data URI `sniff://token/<mint>`). The UI routes it to the token screen.
 * "Flag" opens the verdict sheet over the current app, straight on the vote panel
 * ([CaptureIntents.flagFromAlert]). "Mute <app>" stops reading that app ([AlertActionReceiver]).
 */
class VerdictNotifier(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    @Volatile
    private var channelsCreated = false

    /** Idempotent; [show] calls it too. */
    fun ensureChannels() {
        if (channelsCreated) return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannels(
            VerdictLevel.entries.map { level ->
                val spec = specOf(level)
                NotificationChannel(spec.channelId, spec.channelName, spec.importance).apply {
                    description = spec.channelDescription
                }
            },
        )
        channelsCreated = true
    }

    /** False when the user has not granted POST_NOTIFICATIONS or turned notifications off. */
    fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return manager.areNotificationsEnabled()
    }

    /**
     * Posts (or replaces) the alert for this token. Silently does nothing without permission.
     * [sourcePackage] is the app whose notification carried the address: the alert offers to mute it.
     */
    fun show(verdict: VerdictResponse, sourcePackage: String? = null) {
        ensureChannels()
        if (!canNotify()) return
        val content = VerdictNotificationContent.of(verdict)
        val spec = specOf(verdict.verdict.level)
        val id = notificationId(verdict.mint)
        val open = openTokenIntent(context, verdict.mint, id)
        val flag = PendingIntent.getActivity(
            context,
            id,
            CaptureIntents.flagFromAlert(context, verdict.mint, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification = NotificationCompat.Builder(context, spec.channelId)
            .setSmallIcon(R.drawable.ic_tile_sniff)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setSubText(VerdictNotificationContent.ATTRIBUTION)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.bigText))
            .setColor(spec.color)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(spec.priority)
            .setContentIntent(open)
            .addAction(0, "Details", open)
            .addAction(0, "Flag", flag)
            .apply {
                if (sourcePackage != null) {
                    val label = KnownApps.label(context, sourcePackage)
                    val mute = PendingIntent.getBroadcast(
                        context,
                        id,
                        AlertActionReceiver.muteIntent(context, sourcePackage, label, id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                    addAction(0, VerdictNotificationContent.muteLabel(label), mute)
                }
            }
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            manager.notify(id, notification)
        } catch (e: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    private data class LevelSpec(
        val channelId: String,
        val channelName: String,
        val channelDescription: String,
        val importance: Int,
        val priority: Int,
        val color: Int,
    )

    private fun specOf(level: VerdictLevel): LevelSpec = when (level) {
        VerdictLevel.DANGER -> LevelSpec(
            "verdict_danger", "Danger alerts", "Tokens with serious red flags",
            NotificationManager.IMPORTANCE_HIGH, NotificationCompat.PRIORITY_HIGH, 0xFFE5484D.toInt(),
        )
        VerdictLevel.CAUTION -> LevelSpec(
            "verdict_caution", "Caution alerts", "Tokens with some red flags",
            NotificationManager.IMPORTANCE_HIGH, NotificationCompat.PRIORITY_HIGH, 0xFFF5A524.toInt(),
        )
        VerdictLevel.NO_RED_FLAGS -> LevelSpec(
            "verdict_no_red_flags", "No red flags", "Tokens without red flags in the checked data",
            NotificationManager.IMPORTANCE_DEFAULT, NotificationCompat.PRIORITY_DEFAULT, 0xFF30A46C.toInt(),
        )
        VerdictLevel.UNKNOWN -> LevelSpec(
            "verdict_unknown", "Unknown tokens", "Tokens with too little data for a verdict",
            NotificationManager.IMPORTANCE_LOW, NotificationCompat.PRIORITY_LOW, 0xFF8B8D98.toInt(),
        )
    }

    companion object {
        const val ACTION_OPEN_TOKEN = "app.sniff.action.OPEN_TOKEN"
        const val EXTRA_MINT = "mint"

        fun notificationId(mint: String): Int = mint.hashCode()

        /** Removes the alert with this [id] (after Flag or Mute). */
        fun cancel(context: Context, id: Int) {
            NotificationManagerCompat.from(context).cancel(id)
        }

        /** The "Open" target: [MainActivity] with [EXTRA_MINT]. Also used by the capture sheet's "Details". */
        fun openTokenIntent(context: Context, mint: String): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_TOKEN)
                .setData(Uri.parse("sniff://token/$mint"))
                .putExtra(EXTRA_MINT, mint)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        private fun openTokenIntent(context: Context, mint: String, requestCode: Int): PendingIntent =
            PendingIntent.getActivity(
                context,
                requestCode,
                openTokenIntent(context, mint),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}
