package app.sniff.ui.sheet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.Role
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
import app.sniff.core.model.ResolvedFrom
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.Vote
import app.sniff.data.recordVerdict
import app.sniff.ui.components.ChangeText
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.ScopedViewModels
import app.sniff.ui.components.SheetHandle
import app.sniff.ui.components.SignalRow
import app.sniff.ui.components.SkeletonBlock
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.StatTile
import app.sniff.ui.components.TokenAvatar
import app.sniff.ui.components.VerdictActionBar
import app.sniff.ui.components.VerdictArrivalHaptic
import app.sniff.ui.components.VerdictHero
import app.sniff.ui.components.VerdictSummary
import app.sniff.ui.components.rememberStackActions
import app.sniff.ui.components.toUiError
import app.sniff.ui.share.VerdictShareButton
import app.sniff.ui.theme.SniffTheme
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
import app.sniff.watch.WatchAddMessages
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

/** Red-flag rows the sheet shows before "+N more". */
private const val SHEET_FLAGS = 3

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
    // "Vote scam" opens the panel with Scam already picked; "Vote" with nothing picked.
    var voteChoice by rememberSaveable { mutableStateOf<Vote?>(null) }
    val verdict = state.valueOrNull
    val actions = rememberTradeActions()
    val sellButton = rememberSellButtonState(verdict?.mint, actions, refreshKey = mode)
    VerdictArrivalHaptic(verdict?.verdict?.level, address, mint = verdict?.mint)

    AnimatedContent(mode, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "sheetMode") { m ->
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            when {
                m == SheetMode.BUY && verdict != null -> {
                    val buy: BuyViewModel = viewModel(key = "buy:${verdict.mint}") { BuyViewModel(BuyTarget.of(verdict), actions, onBought = { WatchAddMessages.afterBuy(container.watchlist.tryWatch(verdict)) }) }
                    BuyPanel(buy, onBack = { mode = SheetMode.VERDICT }, onDone = onDismiss)
                }
                m == SheetMode.SELL && verdict != null -> {
                    val sell: SellViewModel = viewModel(key = "sell:${verdict.mint}") { SellViewModel(SellTarget.of(verdict), actions) }
                    SellPanel(sell, onBack = { mode = SheetMode.VERDICT }, onDone = onDismiss)
                }
                m == SheetMode.VOTE && verdict != null -> {
                    val vote: VoteViewModel = viewModel(key = "vote:${verdict.mint}:$voteChoice") { VoteViewModel(verdict, actions, voteChoice, genesisHolder = { container.seeker.status(it)?.genesis?.holder == true }) }
                    VotePanel(vote, onBack = { mode = SheetMode.VERDICT; vm.load(force = false) }, onDone = { mode = SheetMode.VERDICT; vm.load(force = true) })
                }
                else -> VerdictSheetContent(
                    address = address,
                    state = state,
                    onRetry = { vm.load(force = true) },
                    onClose = onDismiss,
                    onDetails = { verdict?.let { onOpenDetails(it.mint) } },
                    onBuy = { mode = SheetMode.BUY },
                    onFlag = { voteChoice = null; mode = SheetMode.VOTE },
                    sell = sellButton,
                    onSell = { mode = SheetMode.SELL },
                    onVoteScam = { voteChoice = Vote.SCAM; mode = SheetMode.VOTE },
                )
            }
        }
    }
}

/**
 * Stateless verdict sheet body: header, verdict with its red-flag count, up to three red flags,
 * checks passed, cost to sell, community, price and liquidity, actions.
 *
 * @param onFlag opens the vote panel with nothing picked
 * @param onVoteScam opens the vote panel with Scam picked (DANGER's "Vote scam")
 */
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
    onVoteScam: () -> Unit = onFlag,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
        val v = state.valueOrNull
        SheetHeader(address, v, failed = state is Load.Failed, onClose = onClose)
        Spacer(Modifier.height(14.dp))
        when (state) {
            Load.Loading -> SheetSkeleton()
            is Load.Failed -> ErrorPanel(state.error, onRetry)
            is Load.Ready -> SheetVerdict(state.value, onRetry, onDetails, onBuy, onFlag, onVoteScam, sell, onSell)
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
            // The symbol only when it adds something ("Bonk" / "BONK" says it once).
            val symbol = v?.token?.symbol?.takeUnless { it.isBlank() || it.equals(v.token.name, ignoreCase = true) }
            Text(
                listOfNotNull(symbol, Format.shortAddress(v?.mint ?: address)).joinToString(" · "),
                style = SniffType.mono,
                color = SniffTheme.colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (v != null) VerdictShareButton(v, tint = SniffTheme.colors.muted, labelled = !rememberStackActions())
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
    onRefresh: () -> Unit,
    onDetails: () -> Unit,
    onBuy: () -> Unit,
    onVote: () -> Unit,
    onVoteScam: () -> Unit,
    sell: SellButtonState,
    onSell: () -> Unit,
) {
    val level = v.verdict.level
    val unknown = level == VerdictLevel.UNKNOWN
    VerdictHero(
        v,
        footnote = when {
            v.resolvedFrom == ResolvedFrom.POOL -> "Resolved from a pool address"
            v.verdict.depth == Depth.FAST -> "Quick check. Open the full report for every check."
            else -> null
        },
        onRefresh = onRefresh,
        modifier = Modifier.testTag("verdictHero"),
    )

    // Only red flags here, the one behind the headline first; passes collapse into one line, the
    // rest is in the full report.
    val flags = VerdictSummary.redFlagsHeadlineFirst(v)
    val shown = flags.take(SHEET_FLAGS)
    if (shown.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        shown.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = SniffTheme.colors.line)
            SignalRow(s, expanded = false, showWhy = i == 0)
        }
    }
    val passed = VerdictSummary.passed(v.signals).size
    if (passed > 0) {
        if (shown.isNotEmpty()) HorizontalDivider(color = SniffTheme.colors.line)
        PassedRow(passed)
    }
    // Hidden flags and notes link to the full report; with nothing hidden, the "Full report"
    // button below is the only way there (one label, one place).
    val more = (flags.size - shown.size) + VerdictSummary.notes(v.signals).size
    if (more > 0) {
        MoreRow(more, onDetails)
    }

    val exit = if (level == VerdictLevel.DANGER || level == VerdictLevel.CAUTION) VerdictSummary.exitSentence(v.exit.impactPct1000) else null
    if (exit != null) {
        Spacer(Modifier.height(4.dp))
        Text(
            exit,
            style = MaterialTheme.typography.bodyLarge,
            color = exitColor(v.exit.impactPct1000),
            modifier = Modifier.testTag("exitSentence"),
        )
    }
    VerdictSummary.communityLine(v.community)?.let { line ->
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("communityLine")) {
            val verified = v.community.verifiedScam + v.community.verifiedLegit > 0
            Icon(
                if (verified) SniffIcons.Verified else SniffIcons.Flag,
                null,
                Modifier.size(16.dp),
                tint = if (verified) MaterialTheme.colorScheme.primary else SniffTheme.colors.muted,
            )
            Spacer(Modifier.width(8.dp))
            Text(line, style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
        }
    }

    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            StatTile("Price", Format.price(v.market.priceUsd))
            ChangeText(v.market.priceChange.h24, prefix = "24h")
        }
        StatTile("Liquidity", Format.usdCompact(v.market.liquidityUsd), Modifier.weight(1f), caption = v.market.mainPool?.dex?.replaceFirstChar { it.uppercase() })
        if (exit == null) {
            StatTile(
                "Exit $1k",
                v.exit.impactPct1000?.let { "−" + Format.percent(it) } ?: Format.DASH,
                Modifier.weight(1f),
                valueColor = exitColor(v.exit.impactPct1000),
                caption = "price impact",
            )
        }
    }
    Spacer(Modifier.height(18.dp))
    VerdictActionBar(
        v,
        onBuy = onBuy,
        onVote = onVote,
        onVoteScam = onVoteScam,
        onDetails = onDetails,
        showSell = sell.visible,
        sellEnabled = sell.enabled,
        onSell = onSell,
        tagPrefix = "sheet",
    )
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

/** "✓ 4 checks passed" as one quiet row. */
@Composable
private fun PassedRow(n: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("checksPassed"), verticalAlignment = Alignment.CenterVertically) {
        Icon(SniffIcons.CheckCircle, null, Modifier.size(18.dp), tint = SniffTheme.colors.noRedFlags)
        Spacer(Modifier.width(10.dp))
        Text("$n ${VerdictSummary.checksPassed(n)}", style = MaterialTheme.typography.titleSmall)
    }
}

/** "+2 more checks", shown only when the sheet hides some; opens the token screen. */
@Composable
private fun MoreRow(more: Int, onDetails: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = "Open the full report", onClick = onDetails)
            .testTag("sheetMore"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "+$more more ${if (more == 1) "check" else "checks"}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Icon(SniffIcons.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

/** Red above 20 %, amber above 5 %, otherwise the body color. */
@Composable
internal fun exitColor(impact: String?): Color {
    val pct = Format.toDouble(impact)
    return when {
        pct == null -> MaterialTheme.colorScheme.onSurface
        pct > 20 -> SniffTheme.colors.danger
        pct > 5 -> SniffTheme.colors.caution
        else -> MaterialTheme.colorScheme.onSurface
    }
}
