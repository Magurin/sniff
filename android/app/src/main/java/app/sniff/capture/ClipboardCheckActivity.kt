package app.sniff.capture

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import app.sniff.core.model.CaptureSource

/**
 * Transparent activity that reads the clipboard for [ClipboardTileService]. Android 10+ lets only
 * the focused app read it, so this waits for window focus, then hands the text to
 * [ShareReceiverActivity] and closes. The clipboard text is never logged. Owner: stream C.
 */
class ClipboardCheckActivity : ComponentActivity() {
    private var done = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || done) return
        done = true
        val clipboard = getSystemService(ClipboardManager::class.java)
        val text = clipboard?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(this)
            ?.toString()
            .orEmpty()
        startActivity(CaptureIntents.checkText(this, text, CaptureSource.TILE))
        finish()
    }
}
