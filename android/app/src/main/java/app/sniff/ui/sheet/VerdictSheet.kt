package app.sniff.ui.sheet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** Red-flag rows the sheet shows before "+N more" on a tall screen. */
private const val SHEET_FLAGS = 3

/** ... and on a phone-height screen, where three pushed "Buy anyway" and the attribution off screen. */
private const val SHEET_FLAGS_COMPACT = 2

/** Screen height, in dp at font scale 1, from which the sheet has room for the roomy layout. */
const val SHEET_TALL_DP = 1000

/**
 * Whether the sheet uses its compact layout: two red flags instead of three and price and
 * liquidity on one line. Phones (a 1080×2400 screen is about 914 dp) and large fonts are compact;
 * tablets and foldables open are not. Pure, unit-tested.
 */
fun sheetIsCompact(screenHeightDp: Int, fontScale: Float): Boolean =
    screenHeightDp / fontScale.coerceAtLeast(0.5f) < SHEET_TALL_DP

/** Red-flag rows the sheet shows before "+N more". */
fun sheetFlagRows(compact: Boolean): Int = if (compact) SHEET_FLAGS_COMPACT else SHEET_FLAGS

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
        val scroll = rememberScrollState()
        Box {
            Column(Modifier.verticalScroll(scroll).navigationBarsPadding()) {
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
            OverflowHint(scroll, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/**
 * Stateless verdict sheet body: header, verdict with its red-flag count, the first red flags (two
 * on a phone, three on a tall screen, see [sheetIsCompact]), checks passed, cost to sell,
 * community, price and liquidity, actions.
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
    val density = LocalDensity.current
    val windowHeightDp = with(density) { LocalWindowInfo.current.containerSize.height.toDp().value.toInt() }
    val compact = sheetIsCompact(windowHeightDp, density.fontScale)
    // Notes only: a NO_RED_FLAGS warn signal is the first row right below.
    val heroNote = VerdictSummary.sheetHeroNote(v)
    VerdictHero(
        v,
        footnote = when {
            v.resolvedFrom == ResolvedFrom.POOL -> "Resolved from a pool address"
            v.verdict.depth == Depth.FAST -> "Quick check. Open the full report for every check."
            else -> null
        },
        onRefresh = onRefresh,
        note = heroNote,
        modifier = Modifier.testTag("verdictHero"),
    )

    // Only red flags here, the one behind the headline first; passes collapse into one line, the
    // rest is in the full report.
    val flags = VerdictSummary.redFlagsHeadlineFirst(v)
    val shown = flags.take(sheetFlagRows(compact))
    if (shown.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        shown.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = SniffTheme.colors.line)
            SignalRow(s, expanded = false, showWhy = i == 0)
        }
    }
    // Hidden flags and notes link to the full report; with nothing hidden, the "Full report"
    // button below is the only way there (one label, one place). Notes the hero already counted
    // are not "more" ("1 note: …" over "+1 more note" read as two). The link comes right after
    // the shown flags, in the level's colour, so hidden red flags never read as one of the passes.
    val hiddenFlags = flags.size - shown.size
    val hiddenNotes = VerdictSummary.notes(v.signals).size
    val notesInHero = heroNote != null
    val more = VerdictSummary.moreLabel(level, hiddenFlags, hiddenNotes, notesInHero)
    val moreDescription = VerdictSummary.moreDescription(level, hiddenFlags, hiddenNotes, notesInHero)
    val moreColor = if (hiddenFlags > 0 && (level == VerdictLevel.DANGER || level == VerdictLevel.CAUTION)) {
        SniffTheme.colors.level(level)
    } else {
        SniffTheme.colors.muted
    }
    // One condition decides both whether MoreRow is drawn and whether PassedRow needs a divider.
    val showMore = if (more != null && moreDescription != null) {
        if (shown.isNotEmpty()) HorizontalDivider(color = SniffTheme.colors.line)
        MoreRow(more, moreDescription, moreColor, onDetails)
        true
    } else {
        false
    }
    val passed = VerdictSummary.passed(v.signals).size
    if (passed > 0) {
        if (shown.isNotEmpty() || showMore) HorizontalDivider(color = SniffTheme.colors.line)
        PassedRow(passed)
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

    if (compact && exit != null) {
        // The exit sentence above already says what selling costs: price and liquidity fit one line.
        Spacer(Modifier.height(8.dp))
        CompactMarketRow(v)
    } else {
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
    }
    Spacer(Modifier.height(if (compact) 12.dp else 18.dp))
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
    Spacer(Modifier.height(if (compact) 4.dp else 10.dp))
    CoinGeckoAttribution(v.attribution, Modifier.align(Alignment.CenterHorizontally))
}

/** "Price $0.0₄412 +210.5%   Liquidity $6.15K": the market tiles on one line (wraps at large fonts). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactMarketRow(v: VerdictResponse) {
    FlowRow(
        Modifier.fillMaxWidth().testTag("compactMarket"),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Text("Price", style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
            Spacer(Modifier.width(6.dp))
            Text(Format.price(v.market.priceUsd), style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric), maxLines = 1)
            Spacer(Modifier.width(6.dp))
            ChangeText(v.market.priceChange.h24, prefix = "24h")
        }
        Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Text("Liquidity", style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
            Spacer(Modifier.width(6.dp))
            Text(Format.usdCompact(v.market.liquidityUsd), style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric), maxLines = 1)
        }
    }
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

/**
 * "+7 more red flags" ([VerdictSummary.moreLabel]), shown only when the sheet hides some; opens
 * the token screen. TalkBack reads [description] ("7 more red flags in the full report").
 * [color] is the level's colour when red flags are hidden, muted when only notes or passes are.
 */
@Composable
private fun MoreRow(label: String, description: String, color: Color, onDetails: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = "Open the full report", onClick = onDetails)
            .testTag("sheetMore"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = color,
            modifier = Modifier.weight(1f).clearAndSetSemantics { contentDescription = description },
        )
        Icon(SniffIcons.ChevronRight, null, Modifier.size(18.dp), tint = color)
    }
}

/**
 * A fade and a chevron at the bottom edge while the sheet has more below (a tall verdict on a short
 * screen, a large font): the actions and the attribution under it are a scroll away, not missing.
 * Decorative (no touch, no TalkBack stop): screen readers scroll the column itself.
 */
@Composable
private fun OverflowHint(scroll: ScrollState, modifier: Modifier = Modifier) {
    val container = MaterialTheme.colorScheme.surfaceContainerLow
    AnimatedVisibility(scroll.canScrollForward, modifier, enter = fadeIn(), exit = fadeOut()) {
        Column(Modifier.fillMaxWidth().testTag("sheetOverflowHint")) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(Brush.verticalGradient(listOf(container.copy(alpha = 0f), container))),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Icon(SniffIcons.ExpandMore, null, Modifier.size(22.dp), tint = SniffTheme.colors.muted)
            }
            // Under the gesture bar the content is padded away anyway; keep the fade above it.
            Spacer(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars).background(container))
        }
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
