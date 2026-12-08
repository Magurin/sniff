package app.sniff.capture

import android.content.Context
import android.net.Uri

/** On-device OCR of shared screenshots (ML Kit, bundled model). Stub; owner: stream C. */
class ScreenshotTextRecognizer(private val context: Context) {
    /** Returns recognized text; it stays on the device. */
    suspend fun recognize(image: Uri): String = TODO("Stream C")
}
