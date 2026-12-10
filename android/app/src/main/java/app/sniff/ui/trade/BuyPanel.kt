package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.core.model.Skr
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.trade.Broadcast
import app.sniff.trade.TxCheck
import app.sniff.trade.formatPercent
import app.sniff.trade.worstCaseOutUi
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SecondaryButton
import app.sniff.ui.components.SkeletonBlock
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.TokenAvatar
import app.sniff.ui.components.UiError
import app.sniff.ui.components.style
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import java.math.BigDecimal

/** Stateful buy panel; [viewModel] is keyed per token by the caller. */
@Composable
fun BuyPanel(viewModel: BuyViewModel, onBack: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val host = LocalActivity.current as? ComponentActivity
    BuyPanelContent(
        state = state,
        onPreset = viewModel::selectPreset,
        onCustom = viewModel::editCustom,
        onConnect = { host?.let(viewModel::connect) },
        onBuy = { host?.let { viewModel.buy(it) } },
        onRetryQuote = viewModel::retryQuote,
        onEdit = viewModel::backToEditing,
        onBack = onBack,
        onDone = onDone,
        modifier = modifier,
        onPayWith = viewModel::selectPay,
        onSkrPreset = viewModel::selectSkrPreset,
        onSkrCustom = viewModel::editSkrCustom,
    )
}

@Composable
fun BuyPanelContent(
    state: BuyUiState,
    onPreset: (Long) -> Unit,
    onCustom: (String) -> Unit,
    onConnect: () -> Unit,
    onBuy: () -> Unit,
    onRetryQuote: () -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    onPayWith: (PayAsset) -> Unit = {},
    onSkrPreset: (Long) -> Unit = {},
    onSkrCustom: (String) -> Unit = {},
) {
    val symbol = state.target.symbol
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        PanelHeader("Buy $symbol", onBack)
        when (val stage = state.stage) {
            is TxStage.Bought -> BoughtView(stage, symbol, onDone)
            is TxStage.Failed -> {
                ErrorPanel(stage.error, onRetry = null)
                PrimaryButton("Back to amount", onEdit, Modifier.fillMaxWidth())
            }
            else -> BuyForm(state, onPreset, onCustom, onConnect, onBuy, onRetryQuote, onPayWith, onSkrPreset, onSkrCustom)
        }
    }
}

/** Under the button while a signed swap is being sent: closing the panel now hides its result. */
@Composable
internal fun KeepOpenCaption() {
    Text(
        KEEP_OPEN_CAPTION,
        style = MaterialTheme.typography.bodySmall,
        color = SniffTheme.colors.muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("keepOpenCaption"),
    )
}

internal const val KEEP_OPEN_CAPTION = "Keep this open until the swap confirms"

@Composable
internal fun PanelHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
            Icon(SniffIcons.Back, contentDescription = "Back")
        }
        Text(title, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun BuyForm(
    state: BuyUiState,
    onPreset: (Long) -> Unit,
    onCustom: (String) -> Unit,
    onConnect: () -> Unit,
    onBuy: () -> Unit,
    onRetryQuote: () -> Unit,
    onPayWith: (PayAsset) -> Unit,
    onSkrPreset: (Long) -> Unit,
    onSkrCustom: (String) -> Unit,
) {
    val target = state.target
    if (target.level == VerdictLevel.DANGER || target.level == VerdictLevel.CAUTION) {
        val color = SniffTheme.colors.level(target.level)
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(color.copy(alpha = 0.12f)).padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(target.level.style().icon, null, Modifier.size(18.dp), tint = color)
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Sniff found red flags", style = MaterialTheme.typography.titleSmall, color = color)
                Text(target.headline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (state.showPayWith) {
        PayWithSelector(state, onPayWith)
        Spacer(Modifier.height(16.dp))
    }

    Text("Amount", style = MaterialTheme.typography.titleSmall, color = SniffTheme.colors.muted)
    Spacer(Modifier.height(8.dp))
    if (state.payWith == PayAsset.SKR) {
        SkrAmount(state, onSkrPreset, onSkrCustom)
    } else {
        SolAmount(state, onPreset, onCustom)
    }

    Spacer(Modifier.height(16.dp))
    QuoteCard(state, onRetryQuote)
    Spacer(Modifier.height(16.dp))

    if (state.wallet == null) {
        PrimaryButton("Connect wallet", onConnect, Modifier.fillMaxWidth(), icon = SniffIcons.Wallet, loading = state.connecting)
        state.connectError?.let {
            Text(it.title + ". " + it.message, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.danger, modifier = Modifier.padding(top = 8.dp))
        }
    } else {
        val awaiting = state.stage == TxStage.AwaitingWallet || state.stage == TxStage.Sending
        PrimaryButton(
            text = when (state.stage) {
                TxStage.AwaitingWallet -> "Confirm in your wallet"
                TxStage.Sending -> "Sending to Solana…"
                else -> "Buy for ${state.payText}"
            },
            onClick = onBuy,
            modifier = Modifier.fillMaxWidth().testTag("buyConfirm"),
            enabled = state.canBuy,
            loading = awaiting,
            icon = SniffIcons.Bolt,
        )
        if (state.stage == TxStage.Sending) KeepOpenCaption()
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "Swaps route through Jupiter. Your wallet signs the transaction; Sniff never holds your funds.",
        style = MaterialTheme.typography.bodySmall,
        color = SniffTheme.colors.muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** "Pay with: SOL | SKR". SKR is enabled only when the connected wallet holds some. */
@Composable
private fun PayWithSelector(state: BuyUiState, onPayWith: (PayAsset) -> Unit) {
    Text("Pay with", style = MaterialTheme.typography.titleSmall, color = SniffTheme.colors.muted)
    Spacer(Modifier.height(8.dp))
    Surface(
        shape = CircleShape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, SniffTheme.colors.line),
        modifier = Modifier.fillMaxWidth().height(44.dp).testTag("payWith"),
    ) {
        Row(Modifier.fillMaxWidth().padding(3.dp).selectableGroup()) {
            PaySegment("SOL", null, state.payWith == PayAsset.SOL, enabled = true, Modifier.weight(1f).testTag("payWithSol")) { onPayWith(PayAsset.SOL) }
            PaySegment("SKR", Skr.LOGO_URL, state.payWith == PayAsset.SKR, enabled = state.skrAvailable, Modifier.weight(1f).testTag("payWithSkr")) {
                onPayWith(PayAsset.SKR)
            }
        }
    }
    val note = when {
        state.payWith == PayAsset.SKR -> state.skrBalanceText?.let { "$it. Network fees are still paid in SOL." }
        !state.skrAvailable -> "Hold SKR in this wallet to pay with it."
        else -> state.skrBalanceText
    }
    if (note != null) {
        Text(note, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, modifier = Modifier.padding(top = 6.dp).testTag("payWithNote"))
    }
}

@Composable
private fun PaySegment(label: String, logo: String?, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val content = when {
        !enabled -> SniffTheme.colors.muted.copy(alpha = 0.6f)
        selected -> accent
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(if (selected) accent.copy(alpha = 0.16f) else Color.Transparent)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = if (enabled) "Pay with $label" else "Pay with $label, not available" }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (logo != null) {
                TokenAvatar(logo, label, content, size = 18.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge, color = content)
        }
    }
}

@Composable
private fun SolAmount(state: BuyUiState, onPreset: (Long) -> Unit, onCustom: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        state.presets.forEach { lamports ->
            AmountChip("${Format.sol(lamports)} SOL", state.preset == lamports, Modifier.weight(1f)) { onPreset(lamports) }
        }
        AmountChip("Custom", state.preset == null, Modifier.weight(1f)) { onCustom(state.customText) }
    }
    if (state.preset == null) {
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.customText,
            onValueChange = onCustom,
            modifier = Modifier.fillMaxWidth().testTag("customAmount"),
            singleLine = true,
            placeholder = { Text("0.25") },
            suffix = { Text("SOL") },
            isError = state.customText.isNotEmpty() && state.lamports == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = SniffTheme.colors.line),
        )
    }
}

/** SKR presets (100 / 500 / 1,000 SKR) and a custom amount in SKR. */
@Composable
private fun SkrAmount(state: BuyUiState, onSkrPreset: (Long) -> Unit, onSkrCustom: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BuyUiState.SKR_PRESETS.forEach { whole ->
            AmountChip("${BuyUiState.skrText(java.math.BigDecimal(whole))} SKR", state.skrPreset == whole, Modifier.weight(1f).testTag("skrPreset:$whole")) { onSkrPreset(whole) }
        }
        AmountChip("Custom", state.skrPreset == null, Modifier.weight(1f)) { onSkrCustom(state.skrCustomText) }
    }
    if (state.skrPreset == null) {
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.skrCustomText,
            onValueChange = onSkrCustom,
            modifier = Modifier.fillMaxWidth().testTag("customSkrAmount"),
            singleLine = true,
            placeholder = { Text("250") },
            suffix = { Text("SKR") },
            isError = (state.skrCustomText.isNotEmpty() && state.skrRaw == null) || state.skrExceedsBalance,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = SniffTheme.colors.line),
        )
    }
    if (state.skrExceedsBalance) {
        Text(
            "More than the SKR in your wallet.",
            style = MaterialTheme.typography.bodySmall,
            color = SniffTheme.colors.caution,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
internal fun AmountChip(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.height(44.dp).clip(CircleShape).clickable(onClick = onClick),
        shape = CircleShape,
        color = if (selected) accent.copy(alpha = 0.16f) else Color.Transparent,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) accent else SniffTheme.colors.line),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge.merge(SniffType.numeric), color = if (selected) accent else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        }
    }
}

@Composable
private fun QuoteCard(state: BuyUiState, onRetry: () -> Unit) {
    SniffCard {
        when (val quote = state.quote) {
            null -> Text(
                if (state.wallet == null) "Connect a wallet to see how much ${state.target.symbol} you would receive." else "Enter an amount to get a quote.",
                style = MaterialTheme.typography.bodyMedium,
                color = SniffTheme.colors.muted,
            )
            Load.Loading -> QuoteSkeleton()
            is Load.Failed -> QuoteError(quote.error, onRetry)
            is Load.Ready -> {
                val q = quote.value
                QuoteSummary(q.outAmountUi, worstCaseOutUi(q), state.target.symbol)
                if (state.payWith == PayAsset.SKR) QuoteRow("You pay", state.payText)
                QuoteFacts(q)
                state.check?.let { CheckLine(it, state.target.symbol) }
            }
        }
    }
}

@Composable
internal fun QuoteSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SkeletonBlock(Modifier.fillMaxWidth(0.6f).height(26.dp))
        SkeletonBlock(Modifier.fillMaxWidth().height(16.dp))
        SkeletonBlock(Modifier.fillMaxWidth(0.8f).height(16.dp))
    }
}

@Composable
internal fun QuoteError(error: UiError, onRetry: () -> Unit) {
    Column {
        Text(error.title, style = MaterialTheme.typography.titleSmall, color = SniffTheme.colors.danger)
        Text(error.message, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        if (error.retryable) TextButton(onClick = onRetry, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("Try again") }
    }
}

/**
 * "You get ≈ X SYM" and, when the order says, "at least Y SYM" (the slippage limit). [outUi] is
 * null when the token's decimals are unknown: then no amount is shown rather than raw units.
 */
@Composable
internal fun QuoteSummary(outUi: String?, minOutUi: String?, unit: String) {
    Text("You get", style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
    Text(
        if (outUi != null) "≈ ${Format.amountCompact(outUi)} $unit" else "$unit, amount unknown",
        style = MaterialTheme.typography.headlineSmall.merge(SniffType.numeric),
        modifier = Modifier.testTag("quoteOut"),
    )
    if (minOutUi != null) {
        Text(
            "at least ${Format.amountCompact(minOutUi)} $unit",
            style = MaterialTheme.typography.bodyMedium.merge(SniffType.numeric),
            color = SniffTheme.colors.muted,
            modifier = Modifier.testTag("quoteMinOut"),
        )
    }
    Spacer(Modifier.height(12.dp))
}

/** Price impact, route and Jupiter's fee. */
@Composable
internal fun QuoteFacts(quote: SwapOrderResponse) {
    val impact = Format.toDouble(quote.priceImpactPct)
    val impactColor = when {
        impact == null -> SniffTheme.colors.muted
        impact >= 15 -> SniffTheme.colors.danger
        impact >= 5 -> SniffTheme.colors.caution
        else -> MaterialTheme.colorScheme.onSurface
    }
    QuoteRow("Price impact", Format.percent(quote.priceImpactPct), impactColor)
    QuoteRow("Route", quote.router.replaceFirstChar { it.uppercase() })
    QuoteRow("Fee", formatPercent(BigDecimal(quote.feeBps).movePointLeft(2).toPlainString()))
}

/**
 * The pre-sign check result: green when Solana's dry run confirmed the balance changes
 * ("Simulated on Solana: ..."), muted when only the static checks ran. Notes when the wallet sends.
 */
@Composable
internal fun CheckLine(check: TxCheck, symbol: String) {
    val color = if (check.simulated) SniffTheme.colors.noRedFlags else SniffTheme.colors.muted
    Row(Modifier.fillMaxWidth().padding(top = 10.dp).testTag("preSignCheck"), verticalAlignment = Alignment.Top) {
        Icon(SniffIcons.Check, null, Modifier.size(16.dp).padding(top = 2.dp), tint = color)
        Spacer(Modifier.width(6.dp))
        Column {
            Text(check.summary(symbol), style = MaterialTheme.typography.bodySmall, color = color)
            if (check.broadcast == Broadcast.WALLET) {
                Text(
                    "Your wallet will send this swap itself (it can't sign without sending).",
                    style = MaterialTheme.typography.bodySmall,
                    color = SniffTheme.colors.muted,
                )
            }
        }
    }
}

@Composable
internal fun QuoteRow(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium.merge(SniffType.numeric), color = color)
    }
}

@Composable
private fun BoughtView(stage: TxStage.Bought, symbol: String, onDone: () -> Unit) =
    DoneView(
        stage.signature,
        listOfNotNull(
            stage.outAmountUi?.let { "About ${Format.amountCompact(it)} $symbol" },
            stage.watchNote,
        ).joinToString(separator = "\n").ifEmpty { null },
        onDone,
    )

/** Success: check mark, what was received, signature and a Solscan link. */
@Composable
internal fun DoneView(signature: String, receivedLine: String?, onDone: () -> Unit) {
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(SniffTheme.colors.noRedFlags.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(SniffIcons.Check, null, Modifier.size(34.dp), tint = SniffTheme.colors.noRedFlags)
        }
        Spacer(Modifier.height(14.dp))
        Text("Swap executed", style = MaterialTheme.typography.headlineSmall)
        if (receivedLine != null) {
            Text(receivedLine, style = MaterialTheme.typography.bodyLarge, color = SniffTheme.colors.muted)
        }
        Spacer(Modifier.height(6.dp))
        Text(Format.shortAddress(signature, 8, 8), style = SniffType.mono, color = SniffTheme.colors.muted)
        Spacer(Modifier.height(20.dp))
        SecondaryButton(
            "View on Solscan",
            onClick = { runCatching { uri.openUri(solscanTx(signature)) } },
            modifier = Modifier.fillMaxWidth(),
            icon = SniffIcons.OpenInNew,
        )
        Spacer(Modifier.height(10.dp))
        PrimaryButton("Done", onDone, Modifier.fillMaxWidth())
    }
}

fun solscanTx(signature: String): String = "https://solscan.io/tx/$signature"
