package app.sniff.capture

import android.os.Bundle
import androidx.activity.ComponentActivity

/** Transparent activity that reads the clipboard for [ClipboardTileService]. Stub; owner: stream C. */
class ClipboardCheckActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
