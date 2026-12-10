package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.appContainer
import app.sniff.trade.rawToUi
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SkeletonBlock
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import kotlinx.coroutines.CancellationException

/** Stateful sell panel; [viewModel] is keyed per token by the caller. */
@Composable
fun SellPanel(viewModel: SellViewModel, onBack: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val host = LocalActivity.current as? ComponentActivity
    SellPanelContent(
        state = state,
        onPercent = viewModel::selectPercent,
        onCustom = viewModel::editCustom,
        onConnect = { host?.let(viewModel::connect) },
        onSell = { host?.let { viewModel.sell(it) } },
        onRetryQuote = viewModel::retryQuote,
        onRetryHolding = viewModel::loadHolding,
        onEdit = viewModel::backToEditing,
        onBack = onBack,
        onDone = onDone,
        modifier = modifier,
    )
}

@Composable
fun SellPanelContent(
    state: SellUiState,
    onPercent: (Int) -> Unit,
    onCustom: (String) -> Unit,
    onConnect: () -> Unit,
    onSell: () -> Unit,
    onRetryQuote: () -> Unit,
    onRetryHolding: () -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val symbol = state.target.symbol
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        PanelHeader("Sell $symbol", onBack)
        when (val stage = state.stage) {
            is TxStage.Sold -> DoneView(stage.signature, stage.outSolUi?.let { "About ${Format.amountCompact(it)} SOL" }, onDone)
            is TxStage.Failed -> {
                ErrorPanel(stage.error, onRetry = null)
                PrimaryButton("Back to amount", onEdit, Modifier.fillMaxWidth())
            }
            else -> SellForm(state, onPercent, onCustom, onConnect, onSell, onRetryQuote, onRetryHolding)
        }
    }
}

@Composable
private fun SellForm(
    state: SellUiState,
    onPercent: (Int) -> Unit,
    onCustom: (String) -> Unit,
    onConnect: () -> Unit,
    onSell: () -> Unit,
    onRetryQuote: () -> Unit,
    onRetryHolding: () -> Unit,
) {
    val symbol = state.target.symbol
    HoldingLine(state, onRetryHolding)
    Spacer(Modifier.height(12.dp))

    Text("Amount", style = MaterialTheme.typography.titleSmall, color = SniffTheme.colors.muted)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SellUiState.PERCENTS.forEach { pct ->
            AmountChip("$pct%", state.percent == pct, Modifier.weight(1f)) { onPercent(pct) }
        }
        AmountChip("Custom", state.percent == null, Modifier.weight(1f)) { onCustom(state.customText) }
    }
    if (state.percent == null) {
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.customText,
            onValueChange = onCustom,
            modifier = Modifier.fillMaxWidth().testTag("sellCustomAmount"),
            singleLine = true,
            placeholder = { Text("0") },
            suffix = { Text(symbol) },
            isError = state.customText.isNotEmpty() && state.amountRaw == null,
            supportingText = if (state.exceedsHolding) {
                { Text("More than your wallet holds.") }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = SniffTheme.colors.line),
        )
    } else {
        state.amountRaw?.let {
            Text(
                "${Format.amountCompact(rawToUi(it, state.decimals))} $symbol",
                style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric),
                color = SniffTheme.colors.muted,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }

    Spacer(Modifier.height(16.dp))
    SniffCard {
        when (val quote = state.quote) {
            null -> Text(
                when {
                    state.wallet == null -> "Connect a wallet to see how much SOL you would get."
                    state.held?.signum() == 0 -> "Nothing to sell."
                    else -> "Pick an amount to get a quote."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = SniffTheme.colors.muted,
            )
            Load.Loading -> QuoteSkeleton()
            is Load.Failed -> QuoteError(quote.error, onRetryQuote)
            is Load.Ready -> {
                val q = quote.value
                QuoteSummary(q.outSolUi, q.minOutSolUi, "SOL")
                QuoteFacts(q.order)
                CheckLine(q.check, symbol)
            }
        }
    }
    Spacer(Modifier.height(16.dp))

    if (state.wallet == null) {
        PrimaryButton("Connect wallet", onConnect, Modifier.fillMaxWidth(), icon = SniffIcons.Wallet, loading = state.connecting)
        state.connectError?.let {
            Text(it.title + ". " + it.message, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.danger, modifier = Modifier.padding(top = 8.dp))
        }
    } else {
        val awaiting = state.stage == TxStage.AwaitingWallet || state.stage == TxStage.Sending
        val amountText = state.amountRaw?.let { Format.amountCompact(rawToUi(it, state.decimals)) }
        PrimaryButton(
            text = when (state.stage) {
                TxStage.AwaitingWallet -> "Confirm in your wallet"
                TxStage.Sending -> "Sending to Solana…"
                else -> if (amountText != null) "Sell $amountText $symbol" else "Sell $symbol"
            },
            onClick = onSell,
            modifier = Modifier.fillMaxWidth().testTag("sellConfirm"),
            enabled = state.canSell,
            loading = awaiting,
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

@Composable
private fun HoldingLine(state: SellUiState, onRetry: () -> Unit) {
    val symbol = state.target.symbol
    when (val h = state.holding) {
        null -> Text("Connect a wallet to see your $symbol.", style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
        Load.Loading -> SkeletonBlock(Modifier.fillMaxWidth(0.5f).height(20.dp))
        is Load.Failed -> Row {
            Text(h.error.message, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry, contentPadding = PaddingValues(0.dp)) { Text("Try again") }
        }
        is Load.Ready -> Text(
            if (h.value.isEmpty) "Your wallet holds no $symbol." else "You hold ${Format.amountCompact(h.value.amountUi)} $symbol",
            style = MaterialTheme.typography.bodyLarge.merge(SniffType.numeric),
            modifier = Modifier.testTag("sellHolding"),
        )
    }
}

/** Whether to show the Sell button next to Buy, and whether it is enabled. */
enum class SellButtonState {
    /** No wallet connected: no Sell button. */
    HIDDEN,

    /** Reading the balance: show the button, disabled. */
    CHECKING,

    /** The wallet holds none (or the balance couldn't be read): disabled. */
    NOTHING_HELD,

    /** The wallet holds this token: enabled. */
    AVAILABLE,
    ;

    val visible: Boolean get() = this != HIDDEN
    val enabled: Boolean get() = this == AVAILABLE
}

/** One [TradeActions] per call site, built from the app container. */
@Composable
fun rememberTradeActions(): TradeActions {
    val container = LocalContext.current.appContainer
    return remember(container) { DefaultTradeActions(container.wallet, container.trade) }
}

/**
 * Reads the connected wallet's balance of [mint] for the Sell button. Re-reads when the wallet
 * changes or [refreshKey] changes (e.g. after a buy/sell sheet closes).
 */
@Composable
fun rememberSellButtonState(mint: String?, actions: TradeActions, refreshKey: Any? = null): SellButtonState {
    val session by actions.session.collectAsStateWithLifecycle()
    val address = session?.address
    val state by produceState(SellButtonState.HIDDEN, mint, address, refreshKey) {
        if (mint == null || address == null) {
            value = SellButtonState.HIDDEN
            return@produceState
        }
        value = SellButtonState.CHECKING
        value = try {
            if (actions.holding(mint).isEmpty) SellButtonState.NOTHING_HELD else SellButtonState.AVAILABLE
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SellButtonState.NOTHING_HELD
        }
    }
    return state
}
