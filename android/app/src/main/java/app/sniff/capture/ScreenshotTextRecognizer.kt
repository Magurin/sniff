package app.sniff.capture

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device OCR of shared screenshots (ML Kit, bundled Latin model: no download, no network).
 * The image and the recognized text stay on the device and are never logged. Owner: stream C.
 */
class ScreenshotTextRecognizer(private val context: Context) {
    /** Returns recognized text, lines separated by `\n`. Throws on an unreadable image. */
    suspend fun recognize(image: Uri): String {
        val input = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, image) }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            return suspendCancellableCoroutine { continuation ->
                recognizer.process(input)
                    .addOnSuccessListener { continuation.resume(it.text) }
                    .addOnFailureListener { continuation.resumeWithException(it) }
                    .addOnCanceledListener { continuation.cancel() }
            }
        } finally {
            recognizer.close()
        }
    }
}
