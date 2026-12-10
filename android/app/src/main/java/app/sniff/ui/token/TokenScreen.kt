package app.sniff.ui.token

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.sniff.appContainer
import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.LiquidityEventKind
import app.sniff.core.model.ResolvedFrom
import app.sniff.core.model.Severity
import app.sniff.core.model.TradeKind
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.Vote
import app.sniff.ui.components.ChangeText
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.CommunityVotes
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.Pill
import app.sniff.ui.components.PriceChart
import app.sniff.ui.components.RefreshNotice
import app.sniff.ui.components.ScopedViewModels
import app.sniff.ui.components.SecondaryButton
import app.sniff.ui.components.SectionLabel
import app.sniff.ui.components.SheetHandle
import app.sniff.ui.components.SignalRow
import app.sniff.ui.components.SkeletonBlock
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.Sparkline
import app.sniff.ui.components.Spinner
import app.sniff.ui.components.StatTile
import app.sniff.ui.components.TokenAvatar
import app.sniff.ui.components.UiError
import app.sniff.ui.components.VerdictActionBar
import app.sniff.ui.components.VerdictArrivalHaptic
import app.sniff.ui.components.VerdictHero
import app.sniff.ui.components.VerdictSummary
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
import app.sniff.ui.watch.WatchToggleButton
import app.sniff.watch.WatchAddMessages
import java.time.Instant

private enum class TokenSheet { BUY, SELL, VOTE }

/** Route entry: the full token report for [address] (mint or pool). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TokenScreen(address: String, onBack: () -> Unit) {
    val container = LocalContext.current.appContainer
    val vm: TokenViewModel = viewModel(key = "token:$address") {
        TokenViewModel(address, container.verdicts, container.api, container.history)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf<TokenSheet?>(null) }
    // "Vote scam" opens the vote panel with Scam already picked; "Vote" with nothing picked.
    var voteChoice by rememberSaveable { mutableStateOf<Vote?>(null) }
    // Explicit handler: when the screen is opened from a notification on a cold start, the
    // NavHost's own back callback is sometimes not registered yet and Back would leave the app.
    BackHandler(onBack = onBack)
    val actions = rememberTradeActions()
    val sellButton = rememberSellButtonState(state.verdict.valueOrNull?.mint, actions, refreshKey = sheet)
    VerdictArrivalHaptic(state.verdict.valueOrNull?.verdict?.level, address, mint = state.verdict.valueOrNull?.mint ?: address)

    TokenScreenContent(
        state = state,
        onBack = onBack,
        onRefresh = { vm.refresh() },
        onTimeframe = vm::selectTimeframe,
        onRetryDetails = vm::retryDetails,
        onBuy = { sheet = TokenSheet.BUY },
        onFlag = { voteChoice = null; sheet = TokenSheet.VOTE },
        sell = sellButton,
        onSell = { sheet = TokenSheet.SELL },
        onVoteScam = { voteChoice = Vote.SCAM; sheet = TokenSheet.VOTE },
    )

    val verdict = state.verdict.valueOrNull
    val open = sheet
    if (open != null && verdict != null) {
        val close = { sheet = null }
        ModalBottomSheet(
            onDismissRequest = close,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            dragHandle = { SheetHandle() },
        ) {
            ScopedViewModels(open) {
                Column(Modifier.navigationBarsPadding()) {
                    when (open) {
                        TokenSheet.BUY -> {
                            val buy: BuyViewModel = viewModel { BuyViewModel(BuyTarget.of(verdict), actions, onBought = { WatchAddMessages.afterBuy(container.watchlist.tryWatch(verdict)) }) }
                            BuyPanel(buy, onBack = close, onDone = close)
                        }
                        TokenSheet.SELL -> {
                            val sell: SellViewModel = viewModel { SellViewModel(SellTarget.of(verdict), actions) }
                            SellPanel(sell, onBack = close, onDone = close)
                        }
                        TokenSheet.VOTE -> {
                            val vote: VoteViewModel = viewModel(key = "vote:$voteChoice") { VoteViewModel(verdict, actions, voteChoice, genesisHolder = { container.seeker.status(it)?.genesis?.holder == true }) }
                            VotePanel(vote, onBack = close, onDone = { close(); vm.refresh() })
                        }
                    }
                }
            }
        }
    }
}

/**
 * Stateless token report, verdict first: header and price, the verdict, red flags, passed
 * checks, cost to sell, community, then chart, market, holders and activity.
 *
 * @param onFlag opens the vote panel with nothing picked
 * @param onVoteScam opens the vote panel with Scam picked (DANGER's "Vote scam")
 */
@Composable
fun TokenScreenContent(
    state: TokenUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onTimeframe: (ChartTimeframe) -> Unit,
    onRetryDetails: () -> Unit,
    onBuy: () -> Unit,
    onFlag: () -> Unit,
    now: Instant = Instant.now(),
    sell: SellButtonState = SellButtonState.HIDDEN,
    onSell: () -> Unit = {},
    onVoteScam: () -> Unit = onFlag,
) {
    val v = state.verdict.valueOrNull
    val levelColor = SniffTheme.colors.level(v?.verdict?.level)
    val listState = rememberLazyListState()
    // The header already names the token: the bar shows it only once the header scrolls away.
    val headerGone by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (v != null) {
                BottomActions(v, onBuy, onFlag, onVoteScam, sell, onSell)
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Brush.verticalGradient(0f to levelColor.copy(alpha = 0.16f), 0.35f to Color.Transparent)),
        ) {
            Column(Modifier.fillMaxSize()) {
                TopBar(state, onBack, onRefresh, showTitle = headerGone || state.verdict !is Load.Ready)
                when (val verdict = state.verdict) {
                    Load.Loading -> TokenSkeleton()
                    is Load.Failed -> ErrorPanel(verdict.error, onRefresh, Modifier.padding(top = 48.dp))
                    is Load.Ready -> LazyColumn(
                        Modifier.fillMaxSize().testTag("tokenList"),
                        state = listState,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        report(state, verdict.value, onRefresh, onTimeframe, onRetryDetails, onFlag, now)
                    }
                }
            }
        }
    }
}

/** Back, title, Watch and Share; Refresh and GeckoTerminal sit in the overflow menu. */
@Composable
private fun TopBar(state: TokenUiState, onBack: () -> Unit, onRefresh: () -> Unit, showTitle: Boolean = true) {
    val uri = LocalUriHandler.current
    val v = state.verdict.valueOrNull
    var menu by remember { mutableStateOf(false) }
    val titleAlpha by animateFloatAsState(if (showTitle) 1f else 0f, label = "tokenTitle")
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(SniffIcons.Back, contentDescription = "Back") }
        Text(
            v?.token?.symbol?.takeUnless { it.isBlank() || it == "?" } ?: v?.token?.name ?: "Token",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).graphicsLayer { alpha = titleAlpha },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.deepening) {
            Spinner(Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        WatchToggleButton(v)
        if (v != null) VerdictShareButton(v)
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("tokenMenu")) {
                Icon(SniffIcons.MoreVert, contentDescription = "More options")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Refresh") },
                    onClick = { menu = false; onRefresh() },
                    leadingIcon = { Icon(SniffIcons.Refresh, null) },
                    modifier = Modifier.testTag("tokenRefresh"),
                )
                val pool = v?.market?.mainPool?.address
                if (pool != null) {
                    DropdownMenuItem(
                        text = { Text("Open on GeckoTerminal") },
                        onClick = {
                            menu = false
                            runCatching { uri.openUri("https://www.geckoterminal.com/solana/pools/$pool") }
                        },
                        leadingIcon = { Icon(SniffIcons.OpenInNew, null) },
                    )
                }
            }
        }
    }
}

private fun LazyListScope.report(
    state: TokenUiState,
    v: VerdictResponse,
    onRefresh: () -> Unit,
    onTimeframe: (ChartTimeframe) -> Unit,
    onRetryDetails: () -> Unit,
    onFlag: () -> Unit,
    now: Instant,
) {
    item("header") { Header(v) }
    item("price") { PriceLine(v) }
    item("verdict") {
        val asOf = Format.parseInstant(v.asOf)
        VerdictHero(
            v,
            footnote = listOfNotNull(
                state.depthNote(v),
                asOf?.let { "updated ${Format.ago(it, now)}" },
            ).joinToString(" · "),
            onRefresh = onRefresh,
            modifier = Modifier.testTag("verdictHero"),
        )
    }
    // The full check failed and the screen kept what it had: say so, one tap retries.
    state.refreshNotice?.let { notice ->
        item("refreshError") { RefreshNotice(notice, onRefresh, Modifier.testTag("refreshError")) }
    }
    val flags = VerdictSummary.redFlagsHeadlineFirst(v)
    if (flags.isNotEmpty()) {
        item("flags") { RedFlagsCard(v.verdict.level, flags) }
    }
    // The rest of the evidence sits right under the verdict it backs, before market data.
    if (v.signals.any { it.severity == Severity.OK || it.severity == Severity.INFO }) {
        item("passed") { PassedChecksCard(v) }
    }
    if (v.exit.impactPct100 != null || v.exit.impactPct1000 != null) {
        item("exit") { ExitCard(v) }
    }
    item("community") { CommunityCard(v, onFlag) }
    if (v.verdict.level != VerdictLevel.UNKNOWN) {
        item("chart") { ChartCard(state.chart, state.timeframe, onTimeframe, onRetryDetails) }
    }
    item("market") { MarketCard(v, now) }
    item("holders") { HoldersCard(state.holders, v, onRetryDetails) }
    item("activity") { ActivityCard(state.activity, onRetryDetails, now) }
    item("attribution") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CoinGeckoAttribution(v.attribution) }
    }
}

@Composable
private fun Header(v: VerdictResponse) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            TokenAvatar(v.token.imageUrl, v.token.symbol, SniffTheme.colors.level(v.verdict.level), size = 56.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(v.token.name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val symbol = v.token.symbol.takeUnless { it.isBlank() || it.equals(v.token.name, ignoreCase = true) }
                    if (symbol != null) Text(symbol, style = MaterialTheme.typography.titleSmall, color = SniffTheme.colors.muted, maxLines = 1)
                    if (v.token.gtVerified) Pill("GeckoTerminal verified", MaterialTheme.colorScheme.primary, icon = SniffIcons.Verified)
                    if (v.resolvedFrom == ResolvedFrom.POOL) Pill("From pool", SniffTheme.colors.unknown)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier
                .clip(CircleShape)
                .clickable(onClickLabel = "Copy mint", role = Role.Button) {
                    clipboard.setText(AnnotatedString(v.mint))
                    Toast.makeText(context, "Mint copied", Toast.LENGTH_SHORT).show()
                }
                .heightIn(min = 48.dp)
                .padding(end = 8.dp)
                .testTag("copyMint"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(Format.shortAddress(v.mint, 6, 6), style = SniffType.mono, color = SniffTheme.colors.muted)
            Spacer(Modifier.width(6.dp))
            Icon(SniffIcons.Copy, contentDescription = "Copy mint", modifier = Modifier.size(16.dp), tint = SniffTheme.colors.muted)
        }
    }
}

/** Price with its 1 h and 24 h change on one line: the verdict, not the price, leads the screen. */
@Composable
private fun PriceLine(v: VerdictResponse) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            Format.price(v.market.priceUsd),
            style = MaterialTheme.typography.titleLarge.merge(SniffType.numeric),
            modifier = Modifier.testTag("price"),
            maxLines = 1,
        )
        ChangeText(v.market.priceChange.h1, prefix = "1h")
        ChangeText(v.market.priceChange.h24, prefix = "24h")
    }
}

/**
 * Danger and warn signals, expanded: what was found, why it matters, where it came from. Headed
 * "1 minor flag" under a NO_RED_FLAGS verdict, as the hero's note line says ([VerdictSummary.flagsHeading]).
 */
@Composable
private fun RedFlagsCard(level: VerdictLevel, flags: List<app.sniff.core.model.Signal>) {
    SniffCard(
        padding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        border = SniffTheme.colors.line,
    ) {
        SectionLabel(VerdictSummary.flagsHeading(level, flags))
        Spacer(Modifier.height(4.dp))
        flags.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = SniffTheme.colors.line)
            SignalRow(s, expanded = true)
        }
    }
}

/** "✓ 4 checks passed · 1 note", collapsed until tapped. */
@Composable
private fun PassedChecksCard(v: VerdictResponse) {
    var open by rememberSaveable(v.mint) { mutableStateOf(false) }
    val rows = v.signals.filter { it.severity == Severity.INFO || it.severity == Severity.OK }
    SniffCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = if (open) "Hide checks" else "Show checks") { open = !open }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                .testTag("passedChecks"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(SniffIcons.CheckCircle, null, Modifier.size(18.dp), tint = SniffTheme.colors.noRedFlags)
            Spacer(Modifier.width(10.dp))
            Text(
                VerdictSummary.passedLine(v.signals).orEmpty().removePrefix("✓ "),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Icon(if (open) SniffIcons.ExpandLess else SniffIcons.ExpandMore, null, tint = SniffTheme.colors.muted)
        }
        if (open) {
            rows.forEach { s ->
                HorizontalDivider(color = SniffTheme.colors.line)
                SignalRow(s, expanded = true)
            }
        }
    }
}

@Composable
private fun ChartCard(chart: Load<ChartResponse>, tf: ChartTimeframe, onTimeframe: (ChartTimeframe) -> Unit, onRetry: () -> Unit) {
    SniffCard {
        SectionLabel("Price") {
            TimeframeSelector(tf, onTimeframe)
        }
        Spacer(Modifier.height(6.dp))
        when (chart) {
            Load.Loading -> Column {
                SkeletonBlock(Modifier.fillMaxWidth(0.4f).height(18.dp))
                Spacer(Modifier.height(10.dp))
                SkeletonBlock(Modifier.fillMaxWidth().height(180.dp))
            }
            is Load.Failed -> InlineError(chart.error, onRetry)
            is Load.Ready -> if (chart.value.candles.size < 2) {
                Text("Not enough trades for a chart yet.", style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
            } else {
                PriceChart(chart.value.candles, daily = tf == ChartTimeframe.DAY)
            }
        }
    }
}

/** 1m / 1h / 1d as a segmented control: each segment is a 48 dp selectable tab. */
@Composable
private fun TimeframeSelector(selected: ChartTimeframe, onSelect: (ChartTimeframe) -> Unit) {
    Row(Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        listOf(ChartTimeframe.MINUTE to "1m", ChartTimeframe.HOUR to "1h", ChartTimeframe.DAY to "1d").forEach { (tf, label) ->
            val on = tf == selected
            Box(
                Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(tf) })
                    .testTag("tf:$label"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (on) SniffTheme.colors.high else Color.Transparent)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) MaterialTheme.colorScheme.onSurface else SniffTheme.colors.muted)
                }
            }
        }
    }
}

@Composable
private fun MarketCard(v: VerdictResponse, now: Instant) {
    val m = v.market
    val pool = m.mainPool
    SniffCard {
        SectionLabel("Market")
        Spacer(Modifier.height(12.dp))
        Row {
            StatTile("Liquidity", Format.usdCompact(m.liquidityUsd), Modifier.weight(1f))
            StatTile("FDV", Format.usdCompact(m.fdvUsd), Modifier.weight(1f))
            StatTile("Volume 24h", Format.usdCompact(m.volume24hUsd), Modifier.weight(1f))
        }
        if (pool != null) {
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = SniffTheme.colors.line)
            Spacer(Modifier.height(14.dp))
            Row {
                StatTile("Main pool", pool.name, Modifier.weight(2f), caption = pool.dex.replaceFirstChar { it.uppercase() })
                StatTile("Pool age", Format.parseInstant(pool.createdAt)?.let { Format.age(it, now) } ?: Format.DASH, Modifier.weight(1f))
            }
        }
    }
}

/** "Selling $1k now would cost about 28%", with the $100 and $1,000 impacts as bars below. */
@Composable
private fun ExitCard(v: VerdictResponse) {
    SniffCard {
        SectionLabel("Cost to sell")
        val sentence = VerdictSummary.exitSentence(v.exit.impactPct1000)
        if (sentence != null) {
            Spacer(Modifier.height(8.dp))
            Text(sentence, style = MaterialTheme.typography.titleMedium, color = exitColor(v.exit.impactPct1000), modifier = Modifier.testTag("exitSentence"))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "How far your own sale would push the price down.",
            style = MaterialTheme.typography.bodySmall,
            color = SniffTheme.colors.muted,
        )
        Spacer(Modifier.height(12.dp))
        ExitRow("Sell $100", v.exit.impactPct100)
        Spacer(Modifier.height(10.dp))
        ExitRow("Sell $1,000", v.exit.impactPct1000)
    }
}

@Composable
private fun exitColor(impact: String?): Color {
    val pct = Format.toDouble(impact)
    return when {
        pct == null -> MaterialTheme.colorScheme.onSurface
        pct > 20 -> SniffTheme.colors.danger
        pct > 5 -> SniffTheme.colors.caution
        else -> MaterialTheme.colorScheme.onSurface
    }
}

@Composable
private fun ExitRow(label: String, impact: String?) {
    val pct = Format.toDouble(impact)
    val color = when {
        pct == null -> SniffTheme.colors.unknown
        pct > 20 -> SniffTheme.colors.danger
        pct > 5 -> SniffTheme.colors.caution
        else -> SniffTheme.colors.noRedFlags
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(92.dp))
        Box(Modifier.weight(1f).height(8.dp).clip(CircleShape).background(SniffTheme.colors.high)) {
            val fraction = ((pct ?: 0.0) / 40.0).coerceIn(0.02, 1.0).toFloat()
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape).background(color))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            impact?.let { "−" + Format.percent(it) } ?: Format.DASH,
            style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric),
            color = color,
            modifier = Modifier.width(64.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

@Composable
private fun HoldersCard(holders: Load<HoldersResponse>, v: VerdictResponse, onRetry: () -> Unit) {
    SniffCard {
        SectionLabel("Holders")
        Spacer(Modifier.height(12.dp))
        when (holders) {
            Load.Loading -> DetailSkeleton()
            is Load.Failed -> InlineError(holders.error, onRetry)
            is Load.Ready -> HoldersBody(holders.value, v)
        }
    }
}

@Composable
private fun HoldersBody(h: HoldersResponse, v: VerdictResponse) {
    val colors = SniffTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatTile("Holders", Format.count(h.count), Modifier.weight(1f))
        if (h.trend7d.size >= 2) {
            val first = h.trend7d.first().count
            val last = h.trend7d.last().count
            val change = if (first > 0) (last - first) * 100.0 / first else null
            val up = last >= first
            Column(horizontalAlignment = Alignment.End) {
                Sparkline(h.trend7d.map { it.count.toDouble() }, if (up) colors.up else colors.down, Modifier.width(96.dp).height(30.dp))
                Spacer(Modifier.height(4.dp))
                Text(
                    "7d " + (change?.let { Format.signedPercent(String.format(java.util.Locale.US, "%.2f", it)) } ?: Format.DASH),
                    style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric),
                    color = if (up) colors.up else colors.down,
                )
            }
        }
    }
    val d = h.distribution
    if (d != null) {
        Spacer(Modifier.height(14.dp))
        val parts = listOf(
            Triple("Top 10", d.top10, colors.level(v.verdict.level)),
            Triple("11–20", d.rank11to20, colors.level(v.verdict.level).copy(alpha = 0.6f)),
            Triple("21–40", d.rank21to40, colors.level(v.verdict.level).copy(alpha = 0.35f)),
            Triple("Rest", d.rest, colors.line),
        ).map { (label, value, color) -> Triple(label, Format.toDouble(value) ?: 0.0, color) }
        Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            parts.filter { it.second > 0 }.forEach { (_, value, color) ->
                Box(Modifier.weight(value.toFloat()).fillMaxHeight().background(color))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            parts.forEach { (label, value, color) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "$label ${Format.percent(value.toString())}",
                        style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric),
                        color = colors.muted,
                    )
                }
            }
        }
    }
    if (h.top.isNotEmpty()) {
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = colors.line)
        h.top.take(10).forEach { holder ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("#${holder.rank}", style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric), color = colors.muted, modifier = Modifier.width(30.dp))
                Column(Modifier.weight(1f)) {
                    Text(Format.shortAddress(holder.address), style = SniffType.mono)
                    if (holder.label != null) Text(holder.label!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Format.percent(holder.percentage), style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric))
                    if (holder.valueUsd != null) Text(Format.usdCompact(holder.valueUsd), style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric), color = colors.muted)
                }
            }
        }
    } else if (h.count != null || d != null) {
        Spacer(Modifier.height(10.dp))
        Text("Top-holder breakdown needs the CoinGecko Analyst plan on the backend.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
    } else {
        Text("No holder data for this token yet.", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
    }
}

@Composable
private fun ActivityCard(activity: Load<ActivityResponse>, onRetry: () -> Unit, now: Instant) {
    SniffCard {
        SectionLabel("Activity")
        Spacer(Modifier.height(10.dp))
        when (activity) {
            Load.Loading -> DetailSkeleton()
            is Load.Failed -> InlineError(activity.error, onRetry)
            is Load.Ready -> ActivityBody(activity.value, now)
        }
    }
}

@Composable
private fun ActivityBody(a: ActivityResponse, now: Instant) {
    val colors = SniffTheme.colors
    Text("Large trades, 24h", style = MaterialTheme.typography.titleSmall)
    if (a.largeTrades.isEmpty()) {
        Text("No large trades in the last day.", style = MaterialTheme.typography.bodyMedium, color = colors.muted, modifier = Modifier.padding(vertical = 6.dp))
    }
    a.largeTrades.take(8).forEach { t ->
        val buy = t.kind == TradeKind.BUY
        ActivityRow(
            label = if (buy) "Buy" else "Sell",
            color = if (buy) colors.up else colors.down,
            amount = Format.usdCompact(t.volumeUsd),
            sub = Format.shortAddress(t.wallet),
            at = Format.parseInstant(t.at)?.let { Format.ago(it, now) },
        )
    }
    Spacer(Modifier.height(12.dp))
    Text("Liquidity changes", style = MaterialTheme.typography.titleSmall)
    when {
        !a.liquidityEventsSupported -> Text(
            "CoinGecko tracks liquidity changes only for PumpSwap and Meteora pools.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.muted,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        a.liquidityEvents.isEmpty() -> Text("No liquidity added or removed recently.", style = MaterialTheme.typography.bodyMedium, color = colors.muted, modifier = Modifier.padding(vertical = 6.dp))
        else -> a.liquidityEvents.take(6).forEach { e ->
            val add = e.kind == LiquidityEventKind.ADD
            ActivityRow(
                label = if (add) "Added" else "Removed",
                color = if (add) colors.up else colors.down,
                amount = Format.usdCompact(e.volumeUsd),
                sub = Format.shortAddress(e.txHash),
                at = Format.parseInstant(e.at)?.let { Format.ago(it, now) },
            )
        }
    }
}

@Composable
private fun ActivityRow(label: String, color: Color, amount: String, sub: String, at: String?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(76.dp)) { Pill(label, color) }
        Column(Modifier.weight(1f)) {
            Text(amount, style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric))
            Text(sub, style = SniffType.mono.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize), color = SniffTheme.colors.muted)
        }
        if (at != null) Text(at, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
    }
}


@Composable
private fun CommunityCard(v: VerdictResponse, onFlag: () -> Unit) {
    if (v.community.scam + v.community.legit <= 0) {
        // Nobody has voted: one row instead of a card-sized empty state.
        SniffCard(padding = PaddingValues(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(SniffIcons.Flag, null, Modifier.size(18.dp), tint = SniffTheme.colors.muted)
                Spacer(Modifier.width(10.dp))
                Text(
                    "No community votes yet",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SniffTheme.colors.muted,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onFlag, modifier = Modifier.testTag("communityVote")) {
                    Text("Be the first", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        return
    }
    SniffCard {
        SectionLabel("Community")
        Spacer(Modifier.height(12.dp))
        CommunityVotes(v.community)
        Spacer(Modifier.height(14.dp))
        SecondaryButton("Vote on this token", onFlag, Modifier.fillMaxWidth().testTag("communityVote"), icon = SniffIcons.Flag)
    }
}

@Composable
private fun BottomActions(
    v: VerdictResponse,
    onBuy: () -> Unit,
    onVote: () -> Unit,
    onVoteScam: () -> Unit,
    sell: SellButtonState,
    onSell: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column {
            HorizontalDivider(color = SniffTheme.colors.line)
            VerdictActionBar(
                v,
                onBuy = onBuy,
                onVote = onVote,
                onVoteScam = onVoteScam,
                // With a wallet connected: Sell next to Buy, enabled when the wallet holds the token.
                showSell = sell.visible,
                sellEnabled = sell.enabled,
                onSell = onSell,
                buyLabel = if (sell.visible) "Buy" else "Buy ${v.token.symbol}",
                tagPrefix = "token",
                modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun InlineError(error: UiError, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(error.title, style = MaterialTheme.typography.titleSmall)
            Text(error.message, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        }
        if (error.retryable) IconButton(onClick = onRetry) { Icon(SniffIcons.Refresh, contentDescription = "Retry") }
    }
}

@Composable
private fun DetailSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SkeletonBlock(Modifier.fillMaxWidth(0.5f).height(22.dp))
        SkeletonBlock(Modifier.fillMaxWidth().height(10.dp))
        repeat(3) { SkeletonBlock(Modifier.fillMaxWidth().height(28.dp)) }
    }
}

@Composable
private fun TokenSkeleton() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkeletonBlock(Modifier.size(56.dp), CircleShape)
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SkeletonBlock(Modifier.width(160.dp).height(22.dp))
                SkeletonBlock(Modifier.width(90.dp).height(14.dp))
            }
        }
        SkeletonBlock(Modifier.width(180.dp).height(40.dp))
        SkeletonBlock(Modifier.fillMaxWidth().height(230.dp), MaterialTheme.shapes.large)
        SkeletonBlock(Modifier.fillMaxWidth().height(100.dp), MaterialTheme.shapes.extraLarge)
        Text("Running the full check on CoinGecko data…", style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
    }
}
