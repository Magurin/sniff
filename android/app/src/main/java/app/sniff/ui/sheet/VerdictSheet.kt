package app.sniff.ui.sheet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.sniff.appContainer
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.Depth
import app.sniff.core.model.HistoryStore
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse
import app.sniff.data.recordVerdict
import app.sniff.ui.components.BuyActionButton
import app.sniff.ui.components.ChangeText
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.ScopedViewModels
import app.sniff.ui.components.SecondaryButton
import app.sniff.ui.components.SheetHandle
import app.sniff.ui.components.SignalRow
import app.sniff.ui.components.SkeletonBlock
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.StatTile
import app.sniff.ui.components.TokenAvatar
import app.sniff.ui.components.VerdictHero
import app.sniff.ui.components.toUiError
import app.sniff.ui.components.topSignals
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.share.VerdictShareButton
import app.sniff.ui.theme.SniffType
import app.sniff.ui.trade.BuyPanel
import app.sniff.ui.trade.BuyTarget
import app.sniff.ui.trade.BuyViewModel
import app.sniff.ui.trade.SellButtonState
import app.sniff.ui.trade.SellPanel
import app.sniff.ui.trade.SellTarget
import app.sniff.ui.trade.SellViewModel
import app.sniff.ui.trade.VotePanel
import app.sniff.ui.trade.VoteViewModel
import app.sniff.ui.trade.rememberSellButtonState
import app.sniff.ui.trade.rememberTradeActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Loads the fast verdict for one captured address and keeps history in step. */
class VerdictSheetViewModel(
    private val address: String,
    private val verdicts: VerdictRepository,
    private val history: HistoryStore,
    private val createAs: CaptureSource?,
) : ViewModel() {
    private val _state = MutableStateFlow<Load<VerdictResponse>>(
        verdicts.cached(address)?.let { Load.Ready(it) } ?: Load.Loading,
    )
    val state: StateFlow<Load<VerdictResponse>> = _state.asStateFlow()

    init {
        load(force = false)
    }

    fun load(force: Boolean) {
        if (_state.value !is Load.Ready || force) _state.value = Load.Loading
        viewModelScope.launch {
            _state.value = try {
                val v = verdicts.get(address, Depth.FAST, forceRefresh = force)
                runCatching { history.recordVerdict(address, v, createAs) }
                Load.Ready(v)
            } catch (e: Throwable) {
                Load.Failed(e.toUiError())
            }
        }
    }
}

private enum class SheetMode { VERDICT, BUY, SELL, VOTE }

/**
 * The verdict bottom sheet over whatever is on screen. Used in-app and, through
 * [VerdictOverlay], over other apps from the share sheet.
 *
 * @param address captured mint or pool address
 * @param onOpenDetails opens the token screen for the resolved mint
 * @param createAs when set, the capture is added to history under this source
 * @param openVote start on the vote panel once the verdict is in ("Flag" on an alert)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerdictBottomSheet(
    address: String,
    onDismiss: () -> Unit,
    onOpenDetails: (mint: String) -> Unit,
    createAs: CaptureSource? = null,
    openVote: Boolean = false,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { SheetHandle() },
    ) {
        ScopedViewModels(address) {
            VerdictSheetFlow(address, createAs, onDismiss, onOpenDetails, openVote)
        }
    }
}

@Composable
private fun VerdictSheetFlow(
    address: String,
    createAs: CaptureSource?,
    onDismiss: () -> Unit,
    onOpenDetails: (String) -> Unit,
    openVote: Boolean = false,
) {
    val container = LocalContext.current.appContainer
    val vm: VerdictSheetViewModel = viewModel(key = "verdict:$address") {
        VerdictSheetViewModel(address, container.verdicts, container.history, createAs)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    // VOTE before the verdict is in still shows the verdict skeleton, then the vote panel.
    var mode by rememberSaveable { mutableStateOf(if (openVote) SheetMode.VOTE else SheetMode.VERDICT) }
    val verdict = state.valueOrNull
    val actions = rememberTradeActions()
    val sellButton = rememberSellButtonState(verdict?.mint, actions, refreshKey = mode)

    AnimatedContent(mode, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "sheetMode") { m ->
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            when {
                m == SheetMode.BUY && verdict != null -> {
                    val buy: BuyViewModel = viewModel(key = "buy:${verdict.mint}") { BuyViewModel(BuyTarget.of(verdict), actions, onBought = { container.watchlist.watch(verdict) }) }
                    BuyPanel(buy, onBack = { mode = SheetMode.VERDICT }, onDone = onDismiss)
                }
                m == SheetMode.SELL && verdict != null -> {
                    val sell: SellViewModel = viewModel(key = "sell:${verdict.mint}") { SellViewModel(SellTarget.of(verdict), actions) }
                    SellPanel(sell, onBack = { mode = SheetMode.VERDICT }, onDone = onDismiss)
                }
                m == SheetMode.VOTE && verdict != null -> {
                    val vote: VoteViewModel = viewModel(key = "vote:${verdict.mint}") { VoteViewModel(verdict, actions) }
                    VotePanel(vote, onBack = { mode = SheetMode.VERDICT; vm.load(force = false) }, onDone = { mode = SheetMode.VERDICT; vm.load(force = true) })
                }
                else -> VerdictSheetContent(
                    address = address,
                    state = state,
                    onRetry = { vm.load(force = true) },
                    onClose = onDismiss,
                    onDetails = { verdict?.let { onOpenDetails(it.mint) } },
                    onBuy = { mode = SheetMode.BUY },
                    onFlag = { mode = SheetMode.VOTE },
                    sell = sellButton,
                    onSell = { mode = SheetMode.SELL },
                )
            }
        }
    }
}

/** Stateless verdict sheet body: header, level, top three signals, price, liquidity, actions. */
@Composable
fun VerdictSheetContent(
    address: String,
    state: Load<VerdictResponse>,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onDetails: () -> Unit,
    onBuy: () -> Unit,
    onFlag: () -> Unit,
    modifier: Modifier = Modifier,
    sell: SellButtonState = SellButtonState.HIDDEN,
    onSell: () -> Unit = {},
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
        val v = state.valueOrNull
        SheetHeader(address, v, failed = state is Load.Failed, onClose = onClose)
        Spacer(Modifier.height(14.dp))
        when (state) {
            Load.Loading -> SheetSkeleton()
            is Load.Failed -> ErrorPanel(state.error, onRetry)
            is Load.Ready -> SheetVerdict(state.value, onDetails, onBuy, onFlag, sell, onSell)
        }
    }
}

@Composable
private fun SheetHeader(address: String, v: VerdictResponse?, failed: Boolean, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TokenAvatar(v?.token?.imageUrl, v?.token?.symbol ?: "?", SniffTheme.colors.level(v?.verdict?.level))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                v?.token?.name ?: if (failed) "Token check" else "Checking token…",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(v?.token?.symbol, Format.shortAddress(v?.mint ?: address)).joinToString(" · "),
                style = SniffType.mono,
                color = SniffTheme.colors.muted,
                maxLines = 1,
            )
        }
        if (v != null) VerdictShareButton(v, tint = SniffTheme.colors.muted)
        IconButton(onClick = onClose) { Icon(SniffIcons.Close, contentDescription = "Close", tint = SniffTheme.colors.muted) }
    }
}

@Composable
private fun SheetSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SkeletonBlock(Modifier.fillMaxWidth().height(104.dp), MaterialTheme.shapes.extraLarge)
        repeat(3) { SkeletonBlock(Modifier.fillMaxWidth().height(40.dp)) }
        SkeletonBlock(Modifier.fillMaxWidth(0.7f).height(36.dp))
        Text(
            "Reading CoinGecko on-chain data…",
            style = MaterialTheme.typography.bodySmall,
            color = SniffTheme.colors.muted,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun ColumnScope.SheetVerdict(
    v: VerdictResponse,
    onDetails: () -> Unit,
    onBuy: () -> Unit,
    onFlag: () -> Unit,
    sell: SellButtonState,
    onSell: () -> Unit,
) {
    val unknown = v.verdict.level == VerdictLevel.UNKNOWN
    VerdictHero(
        level = v.verdict.level,
        headline = v.verdict.headline,
        score = v.verdict.score,
        footnote = when {
            v.resolvedFrom == app.sniff.core.model.ResolvedFrom.POOL -> "Resolved from a pool address"
            v.verdict.depth == Depth.FAST -> "Quick check. Open details for the full report."
            else -> null
        },
        modifier = Modifier.testTag("verdictHero"),
    )
    val top = v.signals.topSignals(3)
    if (top.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        top.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = SniffTheme.colors.line)
            SignalRow(s, expanded = false)
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            StatTile("Price", Format.price(v.market.priceUsd))
            ChangeText(v.market.priceChange.h24, prefix = "24h")
        }
        StatTile("Liquidity", Format.usdCompact(v.market.liquidityUsd), Modifier.weight(1f), caption = v.market.mainPool?.dex?.replaceFirstChar { it.uppercase() })
        val exit = Format.toDouble(v.exit.impactPct1000)
        StatTile(
            "Exit $1k",
            v.exit.impactPct1000?.let { "−" + Format.percent(it) } ?: Format.DASH,
            Modifier.weight(1f),
            valueColor = when {
                exit == null -> Color.Unspecified
                exit > 20 -> SniffTheme.colors.danger
                exit > 5 -> SniffTheme.colors.caution
                else -> Color.Unspecified
            },
            caption = "price impact",
        )
    }
    Spacer(Modifier.height(18.dp))
    if (sell.visible) {
        // A wallet is connected: Sell sits next to Buy on its own row (four buttons don't fit one row).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Details", onDetails, Modifier.weight(1f).testTag("sheetDetails"))
            SecondaryButton("Flag", onFlag, Modifier.weight(1f).testTag("sheetFlag"), icon = SniffIcons.Flag)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Sell", onSell, Modifier.weight(1f).testTag("sheetSell"), enabled = sell.enabled)
            BuyActionButton(v.verdict.level, "Buy", onBuy, Modifier.weight(1f).testTag("sheetBuy"), enabled = !unknown)
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Details", onDetails, Modifier.weight(1f).testTag("sheetDetails"))
            SecondaryButton("Flag", onFlag, Modifier.weight(1f).testTag("sheetFlag"), icon = SniffIcons.Flag)
            BuyActionButton(v.verdict.level, "Buy", onBuy, Modifier.weight(1f).testTag("sheetBuy"), enabled = !unknown)
        }
    }
    if (unknown) {
        Text(
            "No pools to trade this token yet.",
            style = MaterialTheme.typography.bodySmall,
            color = SniffTheme.colors.muted,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    Spacer(Modifier.height(10.dp))
    CoinGeckoAttribution(v.attribution, Modifier.align(Alignment.CenterHorizontally))
}
