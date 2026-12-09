package app.sniff.capture

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.sniff.notify.VerdictNotificationContent
import app.sniff.ui.components.SheetHandle
import app.sniff.ui.components.SkeletonBlock
import app.sniff.ui.theme.SniffTheme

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

/**
 * Bottom sheet over the calling app. Owns only the capture states (reading, choosing, errors).
 *
 * Once a single address is known, [ShareReceiverActivity] swaps this sheet for the app's verdict
 * sheet (`ui.sheet.VerdictOverlay`), which also offers buy and vote.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(
    state: CaptureUiState,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onRetry: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Same container and handle as the verdict sheet that usually follows, so the hand-over is calm.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { SheetHandle() },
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
                    Text("Several addresses found", style = MaterialTheme.typography.titleMedium)
                    state.addresses.forEach { address ->
                        Text(
                            address,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(address) }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
                CaptureUiState.NoAddress -> Message(
                    "No token address found",
                    "Share a message, link or screenshot that contains a Solana token address.",
                    onDismiss,
                )
                is CaptureUiState.NotFound -> Message(
                    "Not a token we know",
                    "${VerdictNotificationContent.shortAddress(state.address)} is neither a token nor a pool on Solana.",
                    onDismiss,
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

@Composable
private fun Message(title: String, body: String, onDismiss: () -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(body, style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = onDismiss) { Text("Close") }
}
