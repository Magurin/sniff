package app.sniff.ui.sheet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.appContainer
import app.sniff.core.model.CaptureSource
import app.sniff.data.ThemeMode
import app.sniff.ui.SniffIntents
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.isDark
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs

/**
 * Entry point for activities that show a verdict over another app (stream C:
 * `ShareReceiverActivity`, `ClipboardCheckActivity`). Draws the theme, the verdict sheet and
 * the wallet dialogs (buy and flag work from the overlay too).
 *
 * ```
 * setContent { VerdictOverlay(address, source = CaptureSource.SHARE_TEXT, onDismiss = ::finish) }
 * ```
 *
 * "Details" opens the token screen in [app.sniff.MainActivity] and dismisses the overlay.
 *
 * @param source when set, the capture is recorded in history under it (and enriched with the
 *   verdict). Pass null if the caller already called `HistoryStore.record`; the verdict then
 *   only updates that existing entry.
 * @param openVote start on the vote panel (the "Flag" action of a verdict alert)
 */
@Composable
fun VerdictOverlay(address: String, onDismiss: () -> Unit, source: CaptureSource? = null, openVote: Boolean = false) {
    val context = LocalContext.current
    val container = context.appContainer
    val mode by container.settingsStore.themeMode.collectAsStateWithLifecycle(ThemeMode.DARK)
    SniffTheme(darkTheme = mode.isDark()) {
        VerdictBottomSheet(
            address = address,
            onDismiss = onDismiss,
            onOpenDetails = { mint ->
                context.startActivity(SniffIntents.openToken(context, mint))
                onDismiss()
            },
            createAs = source,
            openVote = openVote,
        )
        SeekerConnectDialogs(container.seekerWallet.dialogs)
    }
}
