package app.sniff.ui.token

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.sniff.appContainer
import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Depth
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.LiquidityEventKind
import app.sniff.core.model.ResolvedFrom
import app.sniff.core.model.TradeKind
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.ui.components.BuyActionButton
import app.sniff.ui.components.ChangeText
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.CommunityVotes
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.Pill
import app.sniff.ui.components.PriceChart
import app.sniff.ui.components.PrimaryButton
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
import app.sniff.ui.components.VerdictHero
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
import app.sniff.ui.watch.WatchToggleButton
import app.sniff.ui.trade.rememberSellButtonState
import app.sniff.ui.trade.rememberTradeActions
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
    // Explicit handler: when the screen is opened from a notification on a cold start, the
    // NavHost's own back callback is sometimes not registered yet and Back would leave the app.
    BackHandler(onBack = onBack)
    val actions = rememberTradeActions()
    val sellButton = rememberSellButtonState(state.verdict.valueOrNull?.mint, actions, refreshKey = sheet)

    TokenScreenContent(
        state = state,
        onBack = onBack,
        onRefresh = { vm.refresh() },
        onTimeframe = vm::selectTimeframe,
        onRetryDetails = vm::retryDetails,
        onBuy = { sheet = TokenSheet.BUY },
        onFlag = { sheet = TokenSheet.VOTE },
        sell = sellButton,
        onSell = { sheet = TokenSheet.SELL },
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
                            val buy: BuyViewModel = viewModel { BuyViewModel(BuyTarget.of(verdict), actions, onBought = { container.watchlist.watch(verdict) }) }
                            BuyPanel(buy, onBack = close, onDone = close)
                        }
                        TokenSheet.SELL -> {
                            val sell: SellViewModel = viewModel { SellViewModel(SellTarget.of(verdict), actions) }
                            SellPanel(sell, onBack = close, onDone = close)
                        }
                        TokenSheet.VOTE -> {
                            val vote: VoteViewModel = viewModel { VoteViewModel(verdict, actions) }
                            VotePanel(vote, onBack = close, onDone = { close(); vm.refresh() })
                        }
                    }
                }
            }
        }
    }
}

/** Stateless token report. */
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
) {
    val v = state.verdict.valueOrNull
    val levelColor = SniffTheme.colors.level(v?.verdict?.level)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (v != null) {
                BottomActions(v, onBuy, onFlag, sell, onSell)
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
                TopBar(state, onBack, onRefresh)
                when (val verdict = state.verdict) {
                    Load.Loading -> TokenSkeleton()
                    is Load.Failed -> ErrorPanel(verdict.error, onRefresh, Modifier.padding(top = 48.dp))
                    is Load.Ready -> LazyColumn(
                        Modifier.fillMaxSize().testTag("tokenList"),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        report(state, verdict.value, onTimeframe, onRetryDetails, onFlag, now)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopBar(state: TokenUiState, onBack: () -> Unit, onRefresh: () -> Unit) {
    val uri = LocalUriHandler.current
    val v = state.verdict.valueOrNull
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(SniffIcons.Back, contentDescription = "Back") }
        Text(
            v?.token?.symbol ?: "Token",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (state.deepening) {
            Spinner(Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        WatchToggleButton(v)
        IconButton(onClick = onRefresh) { Icon(SniffIcons.Refresh, contentDescription = "Refresh") }
        if (v != null) VerdictShareButton(v)
        val pool = v?.market?.mainPool?.address
        if (pool != null) {
            IconButton(onClick = { runCatching { uri.openUri("https://www.geckoterminal.com/solana/pools/$pool") } }) {
                Icon(SniffIcons.OpenInNew, contentDescription = "Open on GeckoTerminal")
            }
        }
    }
}

private fun LazyListScope.report(
    state: TokenUiState,
    v: VerdictResponse,
    onTimeframe: (ChartTimeframe) -> Unit,
    onRetryDetails: () -> Unit,
    onFlag: () -> Unit,
    now: Instant,
) {
    item("header") { Header(v) }
    item("price") { PriceBlock(v) }
    if (v.verdict.level != VerdictLevel.UNKNOWN) {
        item("chart") { ChartCard(state.chart, state.timeframe, onTimeframe, onRetryDetails) }
    }
    item("verdict") {
        val asOf = Format.parseInstant(v.asOf)
        VerdictHero(
            level = v.verdict.level,
            headline = v.verdict.headline,
            score = v.verdict.score,
            footnote = listOfNotNull(
                if (v.verdict.depth == Depth.FULL) "Full check" else "Quick check",
                asOf?.let { "updated ${Format.ago(it, now)}" },
            ).joinToString(" · "),
        )
    }
    item("market") { MarketCard(v, now) }
    item("signals") { SignalsCard(v, state.deepening) }
    if (v.exit.impactPct100 != null || v.exit.impactPct1000 != null) {
        item("exit") { ExitCard(v) }
    }
    item("holders") { HoldersCard(state.holders, v, onRetryDetails) }
    item("activity") { ActivityCard(state.activity, onRetryDetails, now) }
    item("community") { CommunityCard(v, onFlag) }
    item("attribution") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CoinGeckoAttribution(v.attribution) }
    }
}

@Composable
private fun Header(v: VerdictResponse) {
    val clipboard = LocalClipboardManager.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        TokenAvatar(v.token.imageUrl, v.token.symbol, SniffTheme.colors.level(v.verdict.level), size = 56.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(v.token.name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(v.token.symbol, style = MaterialTheme.typography.titleSmall, color = SniffTheme.colors.muted)
                if (v.token.gtVerified) Pill("GT verified", MaterialTheme.colorScheme.primary, icon = SniffIcons.Verified)
                if (v.resolvedFrom == ResolvedFrom.POOL) Pill("From pool", SniffTheme.colors.unknown)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(
        Modifier
            .clip(CircleShape)
            .clickable { clipboard.setText(AnnotatedString(v.mint)) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(Format.shortAddress(v.mint, 6, 6), style = SniffType.mono, color = SniffTheme.colors.muted)
        Spacer(Modifier.width(6.dp))
        Icon(SniffIcons.Copy, contentDescription = "Copy mint", modifier = Modifier.size(14.dp), tint = SniffTheme.colors.muted)
    }
}

@Composable
private fun PriceBlock(v: VerdictResponse) {
    Column {
        Text(Format.price(v.market.priceUsd), style = MaterialTheme.typography.displaySmall, modifier = Modifier.testTag("price"))
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ChangeText(v.market.priceChange.m5, prefix = "5m")
            ChangeText(v.market.priceChange.h1, prefix = "1h")
            ChangeText(v.market.priceChange.h24, prefix = "24h")
        }
    }
}

@Composable
private fun ChartCard(chart: Load<ChartResponse>, tf: ChartTimeframe, onTimeframe: (ChartTimeframe) -> Unit, onRetry: () -> Unit) {
    SniffCard {
        SectionLabel("Price") {
            TimeframeSelector(tf, onTimeframe)
        }
        Spacer(Modifier.height(10.dp))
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

@Composable
private fun TimeframeSelector(selected: ChartTimeframe, onSelect: (ChartTimeframe) -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(SniffTheme.colors.high).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(ChartTimeframe.MINUTE to "1m", ChartTimeframe.HOUR to "1h", ChartTimeframe.DAY to "1d").forEach { (tf, label) ->
            val on = tf == selected
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (on) SniffTheme.colors.raised else Color.Transparent)
                    .clickable { onSelect(tf) }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) MaterialTheme.colorScheme.onSurface else SniffTheme.colors.muted)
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

@Composable
private fun SignalsCard(v: VerdictResponse, deepening: Boolean) {
    SniffCard(padding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) {
        SectionLabel("Signals · ${v.signals.size}") {
            if (deepening) Text("Loading full check…", style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        }
        Spacer(Modifier.height(4.dp))
        v.signals.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = SniffTheme.colors.line)
            SignalRow(s, expanded = true)
        }
    }
}

@Composable
private fun ExitCard(v: VerdictResponse) {
    SniffCard {
        SectionLabel("Cost to sell")
        Spacer(Modifier.height(4.dp))
        Text(
            "How far your own sale would push the price down in the main pool.",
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
    SniffCard {
        SectionLabel("Community")
        Spacer(Modifier.height(12.dp))
        CommunityVotes(v.community)
        Spacer(Modifier.height(14.dp))
        SecondaryButton("Flag this token", onFlag, Modifier.fillMaxWidth(), icon = SniffIcons.Flag)
    }
}

@Composable
private fun BottomActions(v: VerdictResponse, onBuy: () -> Unit, onFlag: () -> Unit, sell: SellButtonState, onSell: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.border(0.dp, Color.Transparent)) {
        Column {
            HorizontalDivider(color = SniffTheme.colors.line)
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton("Flag", onFlag, Modifier.weight(1f).testTag("tokenFlag"), icon = SniffIcons.Flag)
                // With a wallet connected: Sell sits next to Buy, enabled when the wallet holds the token.
                if (sell.visible) {
                    SecondaryButton("Sell", onSell, Modifier.weight(1f).testTag("tokenSell"), enabled = sell.enabled)
                }
                BuyActionButton(
                    v.verdict.level,
                    if (sell.visible) "Buy" else "Buy ${v.token.symbol}",
                    onBuy,
                    Modifier.weight(if (sell.visible) 1f else 2f).testTag("tokenBuy"),
                    enabled = v.verdict.level != VerdictLevel.UNKNOWN,
                )
            }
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
