package app.sniff.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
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
 * Notification channels per verdict level and the verdict alert itself.
 *
 * - Tapping the alert opens the verdict sheet over the app the user is in (the chat), through
 *   the internal alias of `ShareReceiverActivity` ([CaptureIntents.openVerdictFromAlert]).
 * - "Full report" starts [MainActivity] with action [ACTION_OPEN_TOKEN] and the mint in
 *   [EXTRA_MINT] (also as the data URI `sniff://token/<mint>`): the token screen.
 * - "Vote" opens the verdict sheet straight on the vote panel ([CaptureIntents.flagFromAlert]).
 * - "Mute <app>" stops reading that app ([AlertActionReceiver]).
 *
 * Collapsed, the alert reads "<Level> · $SYM" over the headline, with no sub text: on Android 12+
 * a sub text shares the header row with the title and cut it short. "Data: CoinGecko" closes the
 * expanded text instead (see [VerdictNotificationContent]).
 *
 * `DANGER` and `CAUTION` post on high-importance channels (heads-up banner over the chat) with
 * their own vibration: one long buzz for Danger, two short ones for Caution. `NO_RED_FLAGS` and
 * `UNKNOWN` stay quiet. Alerts are grouped, with a summary once two or more are in the shade.
 */
class VerdictNotifier(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    @Volatile
    private var channelsCreated = false

    /** Idempotent; [show] calls it too. Also creates the watchlist channels (see [WATCH_DANGER_CHANNEL]). */
    fun ensureChannels() {
        if (channelsCreated) return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        val alerts = VerdictLevel.entries.map { level ->
            val spec = specOf(level)
            NotificationChannel(spec.channelId, spec.channelName, spec.importance).apply {
                description = spec.channelDescription
                spec.vibration?.let {
                    enableVibration(true)
                    vibrationPattern = it
                }
            }
        }
        // Ids of v0.2.0's Danger/Caution channels. Android cannot change a channel's vibration
        // after creation, so alerts moved to new ids; the old ones carry watchlist alerts (they
        // keep their importance), renamed so Settings shows no duplicates.
        val watch = listOf(
            NotificationChannel(WATCH_DANGER_CHANNEL, "Watchlist: Danger", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "A token you watch now has serious red flags" },
            NotificationChannel(WATCH_CAUTION_CHANNEL, "Watchlist: Caution", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "A token you watch got worse" },
        )
        system.createNotificationChannels(alerts + watch)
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
     * [sourcePackage] is the app whose notification carried the address: the alert names it and
     * offers to mute it. [sourceLabel] names the source when there is no real package (the demo).
     */
    fun show(verdict: VerdictResponse, sourcePackage: String? = null, sourceLabel: String? = null) {
        ensureChannels()
        if (!canNotify()) return
        val appLabel = sourcePackage?.let { KnownApps.label(context, it) }
        val content = VerdictNotificationContent.of(verdict, sourceLabel ?: appLabel)
        val spec = specOf(verdict.verdict.level)
        val id = notificationId(verdict.mint)
        val overlay = activityIntent(id, CaptureIntents.openVerdictFromAlert(context, verdict.mint, id))
        val fullReport = activityIntent(id, openTokenIntent(context, verdict.mint))
        val vote = activityIntent(id, CaptureIntents.flagFromAlert(context, verdict.mint, id))

        val notification = NotificationCompat.Builder(context, spec.channelId)
            .setSmallIcon(R.drawable.ic_tile_sniff)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.bigText))
            .setColor(spec.color)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(spec.priority)
            .setContentIntent(overlay)
            .addAction(0, VerdictNotificationContent.ACTION_FULL_REPORT, fullReport)
            .addAction(0, VerdictNotificationContent.ACTION_VOTE, vote)
            .apply {
                if (sourcePackage != null && appLabel != null) {
                    val mute = PendingIntent.getBroadcast(
                        context,
                        id,
                        AlertActionReceiver.muteIntent(context, sourcePackage, appLabel, id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                    addAction(0, VerdictNotificationContent.muteLabel(appLabel), mute)
                }
            }
            .setGroup(GROUP)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            manager.notify(id, notification)
            updateSummary(id, content.title, spec.channelId)
        } catch (e: SecurityException) {
            // Permission revoked between the check and the post.
        }
    }

    /**
     * Group summary once two or more alerts are in the shade (Android shows the alerts bundled
     * under it). [postedId] was just posted and may not be listed as active yet. Called only from
     * [post], after its permission check and inside its SecurityException guard.
     */
    @SuppressLint("MissingPermission")
    private fun updateSummary(postedId: Int, postedTitle: String, channelId: String) {
        val others = activeAlerts(context).filter { it.first != postedId }
        if (others.isEmpty()) {
            manager.cancel(SUMMARY_ID)
            return
        }
        val titles = listOf(postedTitle) + others.map { it.second }
        val style = NotificationCompat.InboxStyle()
        titles.take(MAX_SUMMARY_LINES).forEach { style.addLine(it) }
        if (titles.size > MAX_SUMMARY_LINES) style.setSummaryText("+${titles.size - MAX_SUMMARY_LINES} more")
        val home = activityIntent(
            SUMMARY_ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        val summary = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_tile_sniff)
            .setContentTitle(VerdictNotificationContent.summaryTitle(titles.size))
            .setContentText(titles.first())
            .setSubText(VerdictNotificationContent.ATTRIBUTION)
            .setStyle(style)
            .setColor(ACCENT)
            .setContentIntent(home)
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        manager.notify(SUMMARY_ID, summary)
    }

    private fun activityIntent(requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private data class LevelSpec(
        val channelId: String,
        val channelName: String,
        val channelDescription: String,
        val importance: Int,
        val priority: Int,
        val color: Int,
        /** Null: the channel's default (or none, for low importance). */
        val vibration: LongArray? = null,
    )

    private fun specOf(level: VerdictLevel): LevelSpec = when (level) {
        VerdictLevel.DANGER -> LevelSpec(
            channelIdFor(level), "Danger alerts", "Tokens with serious red flags. Pops up over your chat with one long buzz.",
            NotificationManager.IMPORTANCE_HIGH, NotificationCompat.PRIORITY_HIGH, 0xFFE5484D.toInt(), VIBRATE_DANGER,
        )
        VerdictLevel.CAUTION -> LevelSpec(
            channelIdFor(level), "Caution alerts", "Tokens with some red flags. Pops up over your chat with two short buzzes.",
            NotificationManager.IMPORTANCE_HIGH, NotificationCompat.PRIORITY_HIGH, 0xFFF5A524.toInt(), VIBRATE_CAUTION,
        )
        VerdictLevel.NO_RED_FLAGS -> LevelSpec(
            channelIdFor(level), "No red flags", "Tokens without red flags in the checked data",
            NotificationManager.IMPORTANCE_DEFAULT, NotificationCompat.PRIORITY_DEFAULT, 0xFF30A46C.toInt(),
        )
        VerdictLevel.UNKNOWN -> LevelSpec(
            channelIdFor(level), "Unknown tokens", "Tokens with too little data for a verdict",
            NotificationManager.IMPORTANCE_LOW, NotificationCompat.PRIORITY_LOW, 0xFF8B8D98.toInt(),
        )
    }

    companion object {
        const val ACTION_OPEN_TOKEN = "app.sniff.action.OPEN_TOKEN"
        const val EXTRA_MINT = "mint"

        /** Channels of v0.2.0's Danger/Caution alerts, now used for watchlist "got worse" alerts. */
        const val WATCH_DANGER_CHANNEL = "verdict_danger"
        const val WATCH_CAUTION_CHANNEL = "verdict_caution"

        /** Verdict alerts of one group, bundled under a summary. */
        const val GROUP = "app.sniff.verdict_alerts"
        private const val SUMMARY_ID = 0x5317F0
        private const val MAX_SUMMARY_LINES = 5
        private val ACCENT = 0xFF087350.toInt() // MintDeep (AA contrast)

        /** One long buzz. */
        private val VIBRATE_DANGER = longArrayOf(0, 900)

        /** Two short buzzes. */
        private val VIBRATE_CAUTION = longArrayOf(0, 180, 120, 180)

        /**
         * Channel of a chat alert of [level]. Danger and Caution use new ids (v0.3): Android cannot
         * change an existing channel's importance or vibration.
         */
        fun channelIdFor(level: VerdictLevel): String = when (level) {
            VerdictLevel.DANGER -> "alert_danger_v2"
            VerdictLevel.CAUTION -> "alert_caution_v2"
            VerdictLevel.NO_RED_FLAGS -> "verdict_no_red_flags"
            VerdictLevel.UNKNOWN -> "verdict_unknown"
        }

        fun notificationId(mint: String): Int = mint.hashCode().let { if (it == SUMMARY_ID) it + 1 else it }

        /** Removes the alert with this [id] (after Vote or Mute), and the summary if it is no longer needed. */
        fun cancel(context: Context, id: Int) {
            val manager = NotificationManagerCompat.from(context)
            manager.cancel(id)
            if (activeAlerts(context).count { it.first != id } < 2) manager.cancel(SUMMARY_ID)
        }

        /** Ids and titles of the verdict alerts in the shade (summary excluded). */
        private fun activeAlerts(context: Context): List<Pair<Int, String>> {
            val system = context.getSystemService(NotificationManager::class.java) ?: return emptyList()
            return try {
                system.activeNotifications
                    .filter { it.notification.group == GROUP && it.id != SUMMARY_ID }
                    .map { it.id to (it.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()) }
            } catch (e: RuntimeException) {
                emptyList()
            }
        }

        /** The "Full report" target: [MainActivity] with [EXTRA_MINT]. Also used by the watchlist alerts. */
        fun openTokenIntent(context: Context, mint: String): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_TOKEN)
                .setData(Uri.parse("sniff://token/$mint"))
                .putExtra(EXTRA_MINT, mint)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
