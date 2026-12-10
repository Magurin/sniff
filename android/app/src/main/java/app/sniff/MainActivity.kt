package app.sniff

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.data.ThemeMode
import app.sniff.ui.SniffIntents
import app.sniff.ui.SniffRoot
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.isDark
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    /** Mint from [SniffIntents.EXTRA_MINT] waiting to be opened by the UI. */
    private val pendingMint = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) pendingMint.value = SniffIntents.mintOf(intent)
        val container = appContainer
        // The wallet, stores, OkHttp and the image loader build on a background thread while the
        // main thread inflates the first frame.
        container.prewarm()
        setContent {
            val mode by container.settingsStore.themeMode.collectAsStateWithLifecycle(ThemeMode.DARK)
            val dark = mode.isDark()
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                )
                onDispose { }
            }
            SniffTheme(darkTheme = dark) {
                // Test tags as resource ids: lets UiAutomator (the baseline profile generator) find views.
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                    SniffRoot(container = container, pendingMint = pendingMint, onMintConsumed = { pendingMint.value = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        SniffIntents.mintOf(intent)?.let { pendingMint.value = it }
    }
}
