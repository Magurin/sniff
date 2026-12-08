package app.sniff.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.sniff.core.model.Severity
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.notify.VerdictNotificationContent

/** What the capture sheet shows. */
sealed interface CaptureUiState {
    /** Reading the screenshot or the clipboard. */
    data object Reading : CaptureUiState

    data class Loading(val address: String) : CaptureUiState
    data class Loaded(val verdict: VerdictResponse) : CaptureUiState

    /** Several addresses: the user picks one. */
    data class Choose(val addresses: List<String>) : CaptureUiState

    data object NoAddress : CaptureUiState
    data class NotFound(val address: String) : CaptureUiState
    data class Failed(val address: String?, val message: String) : CaptureUiState
}

/**
 * Bottom sheet over the calling app. Owns only the capture states (reading, choosing, errors).
 *
 * Seam with stream U: the verdict itself is drawn by [VerdictSummary], a temporary stand-in.
 * When U's verdict sheet content exists, replace the [CaptureUiState.Loaded] branch with it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(
    state: CaptureUiState,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onRetry: (String) -> Unit,
    onDetails: (mint: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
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
                CaptureUiState.Reading -> Progress("Looking for a token address…")
                is CaptureUiState.Loading -> Progress("Checking ${VerdictNotificationContent.shortAddress(state.address)}…")
                is CaptureUiState.Loaded -> VerdictSummary(state.verdict, onDetails = { onDetails(state.verdict.mint) })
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

@Composable
private fun Progress(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun Message(title: String, body: String, onDismiss: () -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(body, style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = onDismiss) { Text("Close") }
}

/** Temporary verdict summary until stream U's sheet content lands. */
@Composable
fun VerdictSummary(response: VerdictResponse, onDetails: () -> Unit) {
    val level = response.verdict.level
    val color = levelColor(level)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Text(
            VerdictNotificationContent.levelLabel(level).uppercase(),
            color = color,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.testTag("verdict_level"),
        )
        Text(
            "${response.token.symbol} · ${response.token.name}",
            style = MaterialTheme.typography.labelLarge,
        )
    }
    Text(response.verdict.headline, style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("verdict_headline"))
    val market = response.market
    Text(
        listOfNotNull(
            market.priceUsd?.let { "Price ${usd(it)}" },
            market.liquidityUsd?.let { "Liquidity ${usd(it)}" },
            market.fdvUsd?.let { "FDV ${usd(it)}" },
        ).joinToString("   "),
        style = MaterialTheme.typography.bodyMedium,
    )
    HorizontalDivider()
    response.signals.take(3).forEach { signal ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .padding(top = 6.dp)
                    .size(8.dp)
                    .background(severityColor(signal.severity), RoundedCornerShape(2.dp)),
            )
            Column {
                Text(signal.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(signal.detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    Button(onClick = onDetails, modifier = Modifier.fillMaxWidth()) { Text("Details") }
    Text(
        response.attribution.text.ifBlank { "Data provided by CoinGecko" },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("attribution"),
    )
}

private fun levelColor(level: VerdictLevel): Color = when (level) {
    VerdictLevel.DANGER -> Color(0xFFE5484D)
    VerdictLevel.CAUTION -> Color(0xFFF5A524)
    VerdictLevel.NO_RED_FLAGS -> Color(0xFF30A46C)
    VerdictLevel.UNKNOWN -> Color(0xFF8B8D98)
}

private fun severityColor(severity: Severity): Color = when (severity) {
    Severity.DANGER -> Color(0xFFE5484D)
    Severity.WARN -> Color(0xFFF5A524)
    Severity.INFO -> Color(0xFF8B8D98)
    Severity.OK -> Color(0xFF30A46C)
}

/** "$1.2M"-style; the wire value is a decimal string. */
internal fun usd(value: String): String {
    val v = value.toBigDecimalOrNull() ?: return value
    val d = v.toDouble()
    return when {
        d >= 1e9 -> "$%.1fB".format(d / 1e9)
        d >= 1e6 -> "$%.1fM".format(d / 1e6)
        d >= 1e3 -> "$%.1fK".format(d / 1e3)
        d >= 1 -> "$%.2f".format(d)
        d > 0 -> "$" + v.round(java.math.MathContext(3)).stripTrailingZeros().toPlainString()
        else -> "$0"
    }
}
