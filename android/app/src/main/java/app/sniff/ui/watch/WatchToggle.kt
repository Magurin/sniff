package app.sniff.ui.watch

import android.widget.Toast
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.SniffApp
import app.sniff.core.model.VerdictResponse
import app.sniff.ui.components.SniffIcons
import app.sniff.watch.WatchAddMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Icons for the watch feature, inlined like [SniffIcons]. */
object WatchIcons {
    /** Material "notifications_none": not watched. */
    val BellOutline: ImageVector by lazy {
        ImageVector.Builder("BellOutline", 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                pathData = addPathNodes(
                    "M12,22c1.1,0 2,-0.9 2,-2h-4c0,1.1 0.89,2 2,2zM18,16v-5c0,-3.07 -1.64,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68C7.63,5.36 6,7.92 6,11v5l-2,2v1h16v-1l-2,-2zM16,17H8v-6c0,-2.48 1.51,-4.5 4,-4.5s4,2.02 4,4.5v6z",
                ),
                fill = SolidColor(Color.Black),
            )
        }.build()
    }

    /** Filled bell: watched. */
    val Bell: ImageVector get() = SniffIcons.Bell
}

/**
 * Top-bar toggle on the token screen: adds the token to the watchlist (seeded with this verdict,
 * so the next background check can already alert) or removes it. Hidden until a verdict is
 * loaded, and in previews.
 */
@Composable
fun WatchToggleButton(verdict: VerdictResponse?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val container = (context.applicationContext as? SniffApp)?.container
    if (verdict == null || container == null) return
    val mint = verdict.mint
    val watched by remember(mint) { container.watchlist.isWatched(mint) }.collectAsStateWithLifecycle(initialValue = false)
    IconButton(
        onClick = {
            val symbol = verdict.token.symbol.takeIf { it.isNotBlank() && it != "?" } ?: "this token"
            val app = context.applicationContext
            if (watched) {
                container.appScope.launch { container.watchlist.remove(mint) }
                Toast.makeText(context, "Stopped watching $symbol", Toast.LENGTH_SHORT).show()
            } else {
                // The list may be full: say so instead of pretending it was added.
                container.appScope.launch {
                    val message = WatchAddMessages.single(container.watchlist.tryWatch(verdict), symbol)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        },
        modifier = modifier.testTag("watchToggle"),
    ) {
        Icon(
            if (watched) WatchIcons.Bell else WatchIcons.BellOutline,
            contentDescription = if (watched) "Stop watching" else "Watch for changes",
            tint = if (watched) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        )
    }
}
