package app.sniff.capture

import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Entry point for ACTION_SEND (`text/plain` and any image type) and ACTION_PROCESS_TEXT.
 * Translucent: shows the verdict bottom sheet over the calling app. Stub; owner: stream C.
 */
class ShareReceiverActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
