package app.sniff.capture

import android.content.Context
import android.net.Uri
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device OCR of shared screenshots (ML Kit, bundled Latin model: no download, no network).
 * The image and the recognized text stay on the device and are never logged. Owner: stream C.
 *
 * Nothing here touches the main thread: ML Kit's start-up and model load run on
 * [Dispatchers.Default] while the image decodes on [Dispatchers.IO].
 */
class ScreenshotTextRecognizer(private val context: Context) {
    /** Returns recognized text, lines separated by `\n`. Throws on an unreadable image. */
    suspend fun recognize(image: Uri): String = coroutineScope {
        val client = async(Dispatchers.Default) { MlKitStartup.textRecognizer(context) }
        val input = try {
            withContext(Dispatchers.IO) { InputImage.fromFilePath(context, image) }
        } catch (e: Throwable) {
            runCatching { client.await().close() }
            throw e
        }
        val recognizer = client.await()
        try {
            suspendCancellableCoroutine { continuation ->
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

/**
 * ML Kit is started on first use instead of by its `MlKitInitProvider`, which the manifest
 * removes: that provider ran on the main thread at every process start, including the starts for
 * the notification listener and the share sheet that never use ML Kit.
 */
object MlKitStartup {
    /** Idempotent; call before any ML Kit client. Safe off the main thread. */
    fun ensure(context: Context) {
        MlKit.initialize(context.applicationContext)
    }

    fun textRecognizer(context: Context): TextRecognizer {
        ensure(context)
        return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
}
