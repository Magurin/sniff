package app.sniff.capture

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import app.sniff.appContainer
import app.sniff.core.extract.TokenExtractor
import app.sniff.core.model.CaptureSource
import app.sniff.ui.sheet.VerdictOverlay
import app.sniff.ui.theme.SniffTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Entry point for ACTION_SEND (`text/plain` and any image type) and ACTION_PROCESS_TEXT, and for
 * internal hand-offs from [CaptureIntents]. Translucent: shows a bottom sheet over the calling app.
 * [CaptureSheet] covers reading and picking an address; once one address is chosen the app's
 * verdict sheet ([VerdictOverlay]) takes over, with details, buy and vote, and records history.
 * The shared text or image never leaves the device; only an extracted address does.
 * Owner: stream C.
 */
class ShareReceiverActivity : ComponentActivity() {

    private val state = mutableStateOf<CaptureUiState>(CaptureUiState.Reading)

    /** Address handed to the verdict sheet, with the source it came from. */
    private val checking = mutableStateOf<Pair<String, CaptureSource>?>(null)
    private var source: CaptureSource = CaptureSource.SHARE_TEXT
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val target = checking.value
            if (target != null) {
                key(target) { VerdictOverlay(address = target.first, onDismiss = ::finish, source = target.second) }
            } else {
                SniffTheme {
                    CaptureSheet(
                        state = state.value,
                        onDismiss = ::finish,
                        onPick = ::check,
                        onRetry = ::check,
                    )
                }
            }
        }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        job?.cancel()
        checking.value = null
        state.value = CaptureUiState.Reading
        job = lifecycleScope.launch {
            val ownWallet = appContainer.wallet.session.value?.address
            val addresses = when (intent.action) {
                Intent.ACTION_PROCESS_TEXT -> {
                    source = CaptureSource.PROCESS_TEXT
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
                    TokenExtractor.extract(text, ownWallet)
                }
                Intent.ACTION_SEND -> {
                    val image = imageUri(intent)
                    if (image != null && intent.type?.startsWith("image/") == true) {
                        source = CaptureSource.SHARE_IMAGE
                        val text = try {
                            ScreenshotTextRecognizer(applicationContext).recognize(image)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "screenshot OCR failed: ${e.javaClass.simpleName}")
                            state.value = CaptureUiState.Failed(null, "Couldn't read this image.")
                            return@launch
                        }
                        TokenExtractor.extractFromOcr(text, ownWallet)
                    } else {
                        source = CaptureIntents.sourceOf(intent, CaptureSource.SHARE_TEXT)
                        val text = listOfNotNull(
                            intent.getCharSequenceExtra(Intent.EXTRA_TEXT),
                            intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT),
                        ).joinToString("\n")
                        TokenExtractor.extract(text, ownWallet)
                    }
                }
                else -> emptyList()
            }
            when (addresses.size) {
                0 -> state.value = CaptureUiState.NoAddress
                1 -> check(addresses.single())
                else -> state.value = CaptureUiState.Choose(addresses)
            }
        }
    }

    private fun check(address: String) {
        checking.value = address to source
    }

    private fun imageUri(intent: Intent): Uri? =
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

    private companion object {
        const val TAG = "SniffCapture"
    }
}
