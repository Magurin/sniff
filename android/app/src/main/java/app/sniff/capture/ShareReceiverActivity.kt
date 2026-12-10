package app.sniff.capture

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.sniff.appContainer
import app.sniff.core.extract.TokenExtractor
import app.sniff.core.model.CaptureSource
import app.sniff.data.ThemeMode
import app.sniff.notify.VerdictNotifier
import app.sniff.ui.sheet.VerdictOverlay
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.isDark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Entry point for ACTION_SEND (`text/plain` and any image type) and ACTION_PROCESS_TEXT, and for
 * internal hand-offs from [CaptureIntents]. Translucent: shows a bottom sheet over the calling app.
 * [CaptureSheet] covers reading and picking an address; once one address is chosen the app's
 * verdict sheet ([VerdictOverlay]) takes over, with details, buy and vote, and records history.
 * The shared text or image never leaves the device; only an extracted address does.
 *
 * Startup: the first frame must not wait for anything slow. Text is searched on the main thread
 * (a regex over a short string); the network client, DataStores and wallet are built in the
 * background while the sheet animates in ([app.sniff.AppContainer.prewarm]); OCR, including
 * ML Kit's own start-up, runs off the main thread. Owner: stream C.
 */
class ShareReceiverActivity : ComponentActivity() {

    /** What the verdict sheet shows: the address, the history source (null = already recorded), vote first. */
    private data class Target(val address: String, val source: CaptureSource?, val openVote: Boolean = false)

    private val state = mutableStateOf<CaptureUiState>(CaptureUiState.Reading)
    private val checking = mutableStateOf<Target?>(null)
    private var source: CaptureSource = CaptureSource.SHARE_TEXT
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = appContainer
        container.prewarm()
        setContent {
            val target = checking.value
            if (target != null) {
                key(target) {
                    VerdictOverlay(address = target.address, onDismiss = ::finish, source = target.source, openVote = target.openVote)
                }
            } else {
                val mode by container.settingsStore.themeMode.collectAsStateWithLifecycle(ThemeMode.DARK)
                SniffTheme(darkTheme = mode.isDark()) {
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

        val alertAction = intent.action == CaptureIntents.ACTION_FLAG_TOKEN || intent.action == CaptureIntents.ACTION_OPEN_VERDICT
        if (alertAction && CaptureIntents.isInternal(intent)) {
            val mint = intent.getStringExtra(CaptureIntents.EXTRA_MINT)?.trim().orEmpty()
            if (mint.isEmpty()) {
                state.value = CaptureUiState.NoAddress
                return
            }
            if (intent.hasExtra(CaptureIntents.EXTRA_NOTIFICATION_ID)) {
                VerdictNotifier.cancel(this, intent.getIntExtra(CaptureIntents.EXTRA_NOTIFICATION_ID, 0))
            }
            // The alert already wrote history; the sheet only refreshes that entry.
            checking.value = Target(mint, source = null, openVote = intent.action == CaptureIntents.ACTION_FLAG_TOKEN)
            return
        }

        // Only an already-built wallet: building it here would delay the first frame. On a cold
        // start the session is not restored yet anyway, so nothing is lost.
        val ownWallet = appContainer.walletIfReady()?.session?.value?.address
        when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> {
                source = CaptureSource.PROCESS_TEXT
                val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
                onAddresses(TokenExtractor.extract(text, ownWallet))
            }
            Intent.ACTION_SEND -> {
                val image = imageUri(intent)
                if (image != null && intent.type?.startsWith("image/") == true) {
                    source = CaptureSource.SHARE_IMAGE
                    job = lifecycleScope.launch { readImage(image) }
                } else {
                    source = CaptureIntents.sourceOf(intent, CaptureSource.SHARE_TEXT)
                    val text = listOfNotNull(
                        intent.getCharSequenceExtra(Intent.EXTRA_TEXT),
                        intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT),
                    ).joinToString("\n")
                    // Synchronous on purpose: a single address goes straight to the verdict sheet
                    // in the first frame, without a capture sheet sliding in and out first.
                    onAddresses(TokenExtractor.extract(text, ownWallet))
                }
            }
            else -> onAddresses(emptyList())
        }
    }

    private suspend fun readImage(image: Uri) {
        val text = try {
            ScreenshotTextRecognizer(applicationContext).recognize(image)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "screenshot OCR failed: ${e.javaClass.simpleName}")
            state.value = CaptureUiState.Failed(null, "Couldn't read this image.")
            return
        }
        // By now the background prewarm has normally built the wallet; never wait for it here.
        val ownWallet = appContainer.walletIfReady()?.session?.value?.address
        onAddresses(TokenExtractor.extractFromOcr(text, ownWallet))
    }

    private fun onAddresses(addresses: List<String>) {
        when (addresses.size) {
            0 -> state.value = CaptureUiState.NoAddress
            1 -> check(addresses.single())
            else -> state.value = CaptureUiState.Choose(addresses)
        }
    }

    private fun check(address: String) {
        checking.value = Target(address, source)
    }

    private fun imageUri(intent: Intent): Uri? =
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

    private companion object {
        const val TAG = "SniffCapture"
    }
}
