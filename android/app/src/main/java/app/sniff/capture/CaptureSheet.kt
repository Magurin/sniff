package app.sniff.capture

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.sniff.MainActivity
import app.sniff.appContainer
import app.sniff.core.extract.TokenExtractor
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Depth
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictLevel
import app.sniff.notify.VerdictNotificationContent
import app.sniff.ui.components.LevelBadge
import app.sniff.ui.components.SheetHandle
import app.sniff.ui.components.SkeletonBlock
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the capture sheet shows. */
sealed interface CaptureUiState {
    /** Reading the screenshot or the clipboard. */
    data object Reading : CaptureUiState

    data class Loading(val address: String) : CaptureUiState

    /** Several addresses: the user picks one. */
    data class Choose(val addresses: List<String>) : CaptureUiState

    data object NoAddress : CaptureUiState
    data class NotFound(val address: String) : CaptureUiState
    data class Failed(val address: String?, val message: String) : CaptureUiState
}

/** One of several found addresses, as a `fast` verdict describes it (fetched while the user looks). */
sealed interface AddressChoice {
    data object Loading : AddressChoice
    data class Token(val symbol: String, val name: String, val level: VerdictLevel) : AddressChoice
    data object NotAToken : AddressChoice
    data object Unavailable : AddressChoice
}

/** Most addresses worth a verdict request each; the rest show the bare address. */
private const val MAX_PREFETCH = 6

/**
 * Bottom sheet over the calling app. Owns only the capture states (reading, choosing, errors).
 *
 * Once a single address is known, [ShareReceiverActivity] swaps this sheet for the app's verdict
 * sheet (`ui.sheet.VerdictOverlay`), which also offers buy and vote.
 *
 * @param lookup `fast` verdict for one address while the user chooses; the default uses the app's
 *   verdict cache, so the verdict sheet that follows a pick opens instantly
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(
    state: CaptureUiState,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onRetry: (String) -> Unit,
    lookup: (suspend (String) -> AddressChoice)? = null,
) {
    val context = LocalContext.current
    val resolve = lookup ?: remember(context) { defaultLookup(context) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // "Paste instead" can turn "no address" into a choice without a round trip to the activity.
    var pasted by remember(state) { mutableStateOf<CaptureUiState?>(null) }
    var pasteNote by remember(state) { mutableStateOf<String?>(null) }
    val shown = pasted ?: state
    val choices = remember(shown) { mutableStateMapOf<String, AddressChoice>() }
    LaunchedEffect(shown) {
        val addresses = (shown as? CaptureUiState.Choose)?.addresses ?: return@LaunchedEffect
        addresses.take(MAX_PREFETCH).forEach { address ->
            choices[address] = AddressChoice.Loading
            launch { choices[address] = resolve(address) }
        }
    }

    // Same container and handle as the verdict sheet that usually follows, so the hand-over is calm.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { SheetHandle() },
    ) {
        CaptureSheetContent(
            state = shown,
            choices = choices,
            pasteNote = pasteNote,
            onPick = onPick,
            onRetry = onRetry,
            onDismiss = onDismiss,
            onOpenSniff = {
                runCatching {
                    context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                onDismiss()
            },
            onPaste = {
                // An explicit tap: reading the clipboard here is what the user asked for.
                val text = readClipboard(context)
                val ownWallet = context.appContainer.walletIfReady()?.session?.value?.address
                val found = if (text.isNullOrBlank()) emptyList() else TokenExtractor.extract(text, ownWallet)
                when (found.size) {
                    0 -> pasteNote = if (text.isNullOrBlank()) "Your clipboard is empty." else "Your clipboard has no token address either."
                    1 -> onPick(found.single())
                    else -> pasted = CaptureUiState.Choose(found)
                }
            },
        )
    }
}

private fun defaultLookup(context: Context): suspend (String) -> AddressChoice {
    val verdicts = context.appContainer.verdicts
    return { address ->
        try {
            val v = verdicts.get(address, Depth.FAST)
            AddressChoice.Token(v.token.symbol, v.token.name, v.verdict.level)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SniffApiException) {
            if (e.code == ApiErrorCode.NOT_FOUND || e.code == ApiErrorCode.BAD_REQUEST) AddressChoice.NotAToken else AddressChoice.Unavailable
        } catch (e: Exception) {
            AddressChoice.Unavailable
        }
    }
}

private fun readClipboard(context: Context): String? = try {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
    if (clip == null || clip.itemCount == 0) null else clip.getItemAt(0).coerceToText(context)?.toString()
} catch (e: RuntimeException) {
    null
}

/** The sheet's body, without the sheet (previews, tests). */
@Composable
internal fun CaptureSheetContent(
    state: CaptureUiState,
    choices: Map<String, AddressChoice>,
    pasteNote: String?,
    onPick: (String) -> Unit,
    onRetry: (String) -> Unit,
    onDismiss: () -> Unit,
    onOpenSniff: () -> Unit,
    onPaste: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding()
            .testTag("capture_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (state) {
            CaptureUiState.Reading -> Skeleton("Looking for a token address…")
            is CaptureUiState.Loading -> Skeleton("Checking ${VerdictNotificationContent.shortAddress(state.address)}…")
            is CaptureUiState.Choose -> {
                Column {
                    Text("Several addresses found", style = MaterialTheme.typography.titleMedium)
                    Text("Pick the token to check.", style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
                }
                state.addresses.forEach { address -> ChoiceRow(address, choices[address], onPick) }
            }
            CaptureUiState.NoAddress -> Message(
                "No token address found",
                "Share a message, link or screenshot that contains a Solana token address, or paste one.",
                pasteNote,
                onOpenSniff,
                onPaste,
            )
            is CaptureUiState.NotFound -> Message(
                "Not a token we know",
                "${VerdictNotificationContent.shortAddress(state.address)} is neither a token nor a pool on Solana.",
                pasteNote,
                onOpenSniff,
                onPaste,
            )
            is CaptureUiState.Failed -> {
                Text("Couldn't check this token", style = MaterialTheme.typography.titleMedium)
                Text(state.message, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    state.address?.let { address -> Button(onClick = { onRetry(address) }) { Text("Retry") } }
                    OutlinedButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

/** "$WIF · dogwifhat" over the short address, with the level once the fast verdict is in. */
@Composable
private fun ChoiceRow(address: String, choice: AddressChoice?, onPick: (String) -> Unit) {
    Surface(
        onClick = { onPick(address) },
        shape = MaterialTheme.shapes.large,
        color = SniffTheme.colors.raised,
        border = BorderStroke(1.dp, SniffTheme.colors.line),
        modifier = Modifier.fillMaxWidth().testTag("choice:$address"),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val title = when (choice) {
                    is AddressChoice.Token -> tokenTitle(choice)
                    AddressChoice.NotAToken -> "Not a token"
                    AddressChoice.Unavailable, AddressChoice.Loading, null -> null
                }
                if (title != null) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (choice is AddressChoice.Token) MaterialTheme.colorScheme.onSurface else SniffTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    VerdictNotificationContent.shortAddress(address),
                    style = SniffType.mono,
                    color = SniffTheme.colors.muted,
                )
            }
            Spacer(Modifier.width(10.dp))
            when (choice) {
                AddressChoice.Loading -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                is AddressChoice.Token -> LevelBadge(choice.level)
                else -> Unit
            }
        }
    }
}

private fun tokenTitle(choice: AddressChoice.Token): String {
    val symbol = choice.symbol.trim().removePrefix("$").takeIf { s -> s.any { it.isLetterOrDigit() } }
    val name = choice.name.trim()
    return when {
        symbol == null -> name.ifEmpty { "Token" }
        name.isEmpty() || name.equals(symbol, ignoreCase = true) -> "$$symbol"
        else -> "$$symbol · $name"
    }
}

/** Placeholder shaped like the verdict sheet, drawn in the first frame while OCR or extraction runs. */
@Composable
private fun Skeleton(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SkeletonBlock(Modifier.size(44.dp), CircleShape)
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SkeletonBlock(Modifier.width(160.dp).height(18.dp))
            SkeletonBlock(Modifier.width(110.dp).height(14.dp))
        }
    }
    SkeletonBlock(Modifier.fillMaxWidth().height(104.dp), MaterialTheme.shapes.extraLarge)
    repeat(2) { SkeletonBlock(Modifier.fillMaxWidth().height(40.dp)) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(label, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
    }
    Spacer(Modifier.height(8.dp))
}

/** Nothing to check here: paste an address instead, or open the app (search, history, demo). */
@Composable
private fun Message(title: String, body: String, note: String?, onOpenSniff: () -> Unit, onPaste: () -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(body, style = MaterialTheme.typography.bodyMedium)
    if (note != null) {
        Text(note, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.caution, modifier = Modifier.testTag("pasteNote"))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = onPaste, modifier = Modifier.weight(1f).testTag("pasteInstead")) {
            androidx.compose.material3.Icon(SniffIcons.Paste, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Paste instead", maxLines = 1)
        }
        OutlinedButton(onClick = onOpenSniff, modifier = Modifier.weight(1f).testTag("openSniff")) { Text("Open Sniff", maxLines = 1) }
    }
}

@Composable
private fun CapturePreview(content: @Composable () -> Unit) = SniffTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { content() }
}

@Preview(name = "Capture: choose with verdicts", widthDp = 400)
@Composable
private fun CaptureChoosePreview() = CapturePreview {
    val a = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"
    val b = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    val c = "7GCihgDB8fe6KNjn2MYtkzZcRjQy3t9GHdC8uHYmW2hr"
    val d = "9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin"
    CaptureSheetContent(
        CaptureUiState.Choose(listOf(a, b, c, d)),
        mapOf(
            a to AddressChoice.Token("WIF", "dogwifhat", VerdictLevel.NO_RED_FLAGS),
            b to AddressChoice.Token("BONK", "Bonk", VerdictLevel.CAUTION),
            c to AddressChoice.Loading,
            d to AddressChoice.NotAToken,
        ),
        null, {}, {}, {}, {}, {},
    )
}

@Preview(name = "Capture: no address", widthDp = 400)
@Composable
private fun CaptureNoAddressPreview() = CapturePreview {
    CaptureSheetContent(CaptureUiState.NoAddress, emptyMap(), "Your clipboard has no token address either.", {}, {}, {}, {}, {})
}

@Preview(name = "Capture: not a token", widthDp = 400)
@Composable
private fun CaptureNotFoundPreview() = CapturePreview {
    CaptureSheetContent(CaptureUiState.NotFound("9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin"), emptyMap(), null, {}, {}, {}, {}, {})
}
