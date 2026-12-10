package app.sniff.capture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.sniff.core.model.CaptureSource

/** Internal hand-off of captured text to [ShareReceiverActivity] (QR scanner, clipboard tile, the app itself). */
object CaptureIntents {
    /** [CaptureSource] name. Only internal sources are honored; anything else counts as a text share. */
    const val EXTRA_CAPTURE_SOURCE = "app.sniff.extra.CAPTURE_SOURCE"

    /** Opens the verdict sheet for one known mint, straight on the vote panel. Internal entry only. */
    const val ACTION_FLAG_TOKEN = "app.sniff.action.FLAG_TOKEN"

    /** Opens the verdict sheet for one known mint (a tap on a verdict alert). Internal entry only. */
    const val ACTION_OPEN_VERDICT = "app.sniff.action.OPEN_VERDICT"
    const val EXTRA_MINT = "app.sniff.extra.MINT"
    const val EXTRA_NOTIFICATION_ID = "app.sniff.extra.NOTIFICATION_ID"

    /**
     * Non-exported `<activity-alias>` of [ShareReceiverActivity]. Internal actions are honored only
     * when they arrive through it, so other apps cannot drive the vote panel through the exported
     * share target.
     */
    const val INTERNAL_ALIAS = "app.sniff.capture.InternalCaptureActivity"

    private val INTERNAL_SOURCES = setOf(CaptureSource.QR, CaptureSource.TILE, CaptureSource.PASTE)

    /** Opens the verdict sheet for whatever addresses [text] contains. */
    fun checkText(context: Context, text: String, source: CaptureSource): Intent =
        Intent(context, ShareReceiverActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(EXTRA_CAPTURE_SOURCE, source.name)

    /** "Vote" on a verdict alert: the verdict sheet over the current app, opened on the vote panel. */
    fun flagFromAlert(context: Context, mint: String, notificationId: Int): Intent =
        alertIntent(context, ACTION_FLAG_TOKEN, "flag", mint, notificationId)

    /** A tap on a verdict alert: the verdict sheet over the current app (the chat the address came from). */
    fun openVerdictFromAlert(context: Context, mint: String, notificationId: Int): Intent =
        alertIntent(context, ACTION_OPEN_VERDICT, "verdict", mint, notificationId)

    private fun alertIntent(context: Context, action: String, scheme: String, mint: String, notificationId: Int): Intent =
        Intent(action)
            .setComponent(ComponentName(context.packageName, INTERNAL_ALIAS))
            // Distinct data per mint keeps PendingIntents of different alerts apart.
            .setData(Uri.parse("sniff://$scheme/$mint"))
            .putExtra(EXTRA_MINT, mint)
            .putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** True when [intent] came through [INTERNAL_ALIAS], i.e. from Sniff itself. */
    internal fun isInternal(intent: Intent): Boolean = intent.component?.className == INTERNAL_ALIAS

    internal fun sourceOf(intent: Intent, default: CaptureSource): CaptureSource {
        val name = intent.getStringExtra(EXTRA_CAPTURE_SOURCE) ?: return default
        return INTERNAL_SOURCES.firstOrNull { it.name == name } ?: default
    }
}
