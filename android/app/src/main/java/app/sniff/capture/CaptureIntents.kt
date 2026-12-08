package app.sniff.capture

import android.content.Context
import android.content.Intent
import app.sniff.core.model.CaptureSource

/** Internal hand-off of captured text to [ShareReceiverActivity] (QR scanner, clipboard tile, the app itself). */
object CaptureIntents {
    /** [CaptureSource] name. Only internal sources are honored; anything else counts as a text share. */
    const val EXTRA_CAPTURE_SOURCE = "app.sniff.extra.CAPTURE_SOURCE"

    private val INTERNAL_SOURCES = setOf(CaptureSource.QR, CaptureSource.TILE, CaptureSource.PASTE)

    /** Opens the verdict sheet for whatever addresses [text] contains. */
    fun checkText(context: Context, text: String, source: CaptureSource): Intent =
        Intent(context, ShareReceiverActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(EXTRA_CAPTURE_SOURCE, source.name)

    internal fun sourceOf(intent: Intent, default: CaptureSource): CaptureSource {
        val name = intent.getStringExtra(EXTRA_CAPTURE_SOURCE) ?: return default
        return INTERNAL_SOURCES.firstOrNull { it.name == name } ?: default
    }
}
