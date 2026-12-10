package app.sniff.ui.share

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.sniff.core.model.VerdictResponse
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.Spinner
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Share icon for a verdict; with [labelled] a "Share" text button instead. Tapping it runs
 * [VerdictShareAction].
 */
@Composable
fun VerdictShareButton(
    verdict: VerdictResponse,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    labelled: Boolean = false,
) {
    VerdictShareAction(verdict, modifier) { busy, share ->
        if (labelled) {
            TextButton(
                onClick = share,
                modifier = Modifier.heightIn(min = 48.dp).testTag("shareVerdict"),
                colors = ButtonDefaults.textButtonColors(contentColor = tint),
            ) {
                if (busy) Spinner(Modifier.size(18.dp)) else Icon(SniffIcons.Share, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Share", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        } else {
            IconButton(onClick = share, modifier = Modifier.testTag("shareVerdict")) {
                if (busy) Spinner(Modifier.size(18.dp)) else Icon(SniffIcons.Share, contentDescription = "Share verdict", tint = tint)
            }
        }
    }
}

/**
 * The share flow behind any control: [content] gets `busy` and a `share` callback. Sharing
 * renders [VerdictShareCard] to a PNG (Compose graphics layer, never shown on screen), stores it
 * under `cache/share/` and opens the system share sheet with the image and a text that carries
 * the Sniff link and the CoinGecko attribution. Used by the share icon and by "Warn your chat".
 */
@Composable
fun VerdictShareAction(
    verdict: VerdictResponse,
    modifier: Modifier = Modifier,
    content: @Composable (busy: Boolean, share: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(verdict)
    val layer = rememberGraphicsLayer()
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PendingCard?>(null) }
    val share: () -> Unit = {
        if (!busy) {
            busy = true
            val v = latest
            scope.launch {
                pending = PendingCard(v, VerdictCardFiles.loadLogo(context, v.token.imageUrl))
            }
        }
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        content(busy, share)

        val card = pending
        if (card != null) {
            // Zero-size host: the card is laid out at full size and recorded into [layer],
            // but nothing is drawn on screen.
            Box(Modifier.size(0.dp)) {
                Box(
                    Modifier
                        .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                        .drawWithContent { layer.record { this@drawWithContent.drawContent() } },
                ) {
                    VerdictShareCard(card.verdict, card.logo)
                }
            }
            LaunchedEffect(card) {
                try {
                    val image = captureWhenDrawn(layer)
                    val uri = withContext(Dispatchers.IO) {
                        VerdictCardFiles.write(context, image, ShareText.fileName(card.verdict))
                    }
                    VerdictCardFiles.share(context, uri, card.verdict)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "share card failed: ${e.javaClass.simpleName}")
                    Toast.makeText(context, "Couldn't share this verdict", Toast.LENGTH_SHORT).show()
                } finally {
                    pending = null
                    busy = false
                }
            }
        }
    }
}

private class PendingCard(val verdict: VerdictResponse, val logo: ImageBitmap?)

private const val TAG = "SniffShare"

/** Waits until the card has been recorded into [layer] (a frame or two), then snapshots it. */
private suspend fun captureWhenDrawn(layer: GraphicsLayer): ImageBitmap {
    repeat(MAX_FRAMES) {
        withFrameNanos { }
        val size = layer.size
        if (size.width > 0 && size.height > 0) {
            // One more frame so the recording of the frame that sized it is complete.
            withFrameNanos { }
            return layer.toImageBitmap()
        }
    }
    error("card was not drawn")
}

private const val MAX_FRAMES = 20

/** PNG files of verdict cards and the share intent for them. */
internal object VerdictCardFiles {
    private const val DIR = "share"
    private const val LOGO_TIMEOUT_MS = 2_500L

    /** Token logo as a software bitmap, or null (no URL, offline, slow): the card falls back to a monogram. */
    suspend fun loadLogo(context: Context, url: String?): ImageBitmap? {
        if (url.isNullOrBlank()) return null
        return try {
            withTimeoutOrNull(LOGO_TIMEOUT_MS) {
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .size(LOGO_PX)
                    .allowHardware(false)
                    .build()
                val result = app.sniff.ui.components.TokenImages.loader(context).execute(request)
                (result as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private const val LOGO_PX = 256

    /** Writes [image] to `cache/share/<name>`, replacing earlier cards. Call off the main thread. */
    fun write(context: Context, image: ImageBitmap, name: String): Uri {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        var bitmap = image.asAndroidBitmap()
        if (bitmap.config == Bitmap.Config.HARDWARE) bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val file = File(dir, name)
        file.outputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG encode failed" } }
        return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }

    fun share(context: Context, uri: Uri, verdict: VerdictResponse) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, ShareText.message(verdict))
            .putExtra(Intent.EXTRA_SUBJECT, ShareText.subject(verdict))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // ClipData lets the chooser's preview and the target read the image.
        send.clipData = ClipData.newUri(context.contentResolver, ShareText.fileName(verdict), uri)
        val chooser = Intent.createChooser(send, "Share verdict")
        if (context.findActivity() == null) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
