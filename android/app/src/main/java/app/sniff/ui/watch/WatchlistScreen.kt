package app.sniff.ui.watch

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.sniff.BuildConfig
import app.sniff.appContainer
import app.sniff.core.model.Depth
import app.sniff.core.model.VerdictLevel
import app.sniff.data.Fixtures
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.Format
import app.sniff.ui.components.LevelBadge
import app.sniff.ui.components.Pill
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SecondaryButton
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.TokenAvatar
import app.sniff.ui.components.style
import app.sniff.ui.settings.rememberAccessState
import app.sniff.ui.theme.SniffTheme
import app.sniff.watch.WatchChange
import app.sniff.watch.WatchChecker
import app.sniff.watch.WatchScheduler
import app.sniff.watch.WatchedToken
import app.sniff.watch.withVerdict
import kotlinx.coroutines.launch
import java.time.Instant

/** Callbacks of [WatchlistContent]. Debug-only actions are null in release builds. */
class WatchlistActions(
    val onBack: () -> Unit = {},
    val onCheckNow: () -> Unit = {},
    val onOpen: (WatchedToken) -> Unit = {},
    val onRemove: (WatchedToken) -> Unit = {},
    val onAllowNotifications: () -> Unit = {},
    val onRunBackgroundNow: (() -> Unit)? = null,
    val onDebugResetBaseline: ((WatchedToken) -> Unit)? = null,
    /** Empty state: open My wallet, where risky holdings can be watched in one tap. */
    val onOpenWallet: () -> Unit = {},
    /** Empty state: back to the trending list. */
    val onBrowseTrending: () -> Unit = {},
)

/**
 * Route entry: watched tokens, re-checked in the background (see [WatchScheduler]).
 *
 * @param onOpenWallet empty state's "Watch risky tokens in my wallet"
 * @param onBrowseTrending empty state's "Browse trending"
 */
@Composable
fun WatchlistScreen(
    onBack: () -> Unit,
    onOpenToken: (String) -> Unit,
    onOpenWallet: () -> Unit = {},
    onBrowseTrending: () -> Unit = {},
) {
    val context = LocalContext.current
    val container = context.appContainer
    val vm: WatchlistViewModel = viewModel { WatchlistViewModel(container.watchlist, container.watchChecker) }
    val state by vm.state.collectAsStateWithLifecycle()
    val access = rememberAccessState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    WatchlistContent(
        state = state,
        canNotify = access.canPostNotifications,
        snackbar = snackbar,
        actions = WatchlistActions(
            onBack = onBack,
            onCheckNow = vm::checkNow,
            onOpen = { token ->
                vm.opened(token.mint)
                onOpenToken(token.mint)
            },
            onRemove = { token ->
                scope.launch {
                    val removed = vm.remove(token.mint) ?: return@launch
                    val result = snackbar.showSnackbar("Stopped watching ${removed.displaySymbol}", actionLabel = "Undo", withDismissAction = false)
                    if (result == SnackbarResult.ActionPerformed) vm.restore(removed)
                }
            },
            onAllowNotifications = access.requestPostNotifications,
            onRunBackgroundNow = if (BuildConfig.DEBUG) {
                {
                    WatchScheduler.runNow(context)
                    Toast.makeText(context, "Background check queued", Toast.LENGTH_SHORT).show()
                }
            } else {
                null
            },
            onDebugResetBaseline = if (BuildConfig.DEBUG) {
                { token ->
                    vm.debugResetBaseline(token.mint)
                    Toast.makeText(context, "Debug: baseline set to No red flags. Tap Check now.", Toast.LENGTH_LONG).show()
                }
            } else {
                null
            },
            onOpenWallet = onOpenWallet,
            onBrowseTrending = onBrowseTrending,
        ),
    )
}

@Composable
fun WatchlistContent(
    state: WatchlistUiState,
    canNotify: Boolean,
    actions: WatchlistActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    now: Instant = Instant.now(),
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar, Modifier.navigationBarsPadding()) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = actions.onBack) { Icon(SniffIcons.Back, contentDescription = "Back") }
                // One refresh only: the labelled "Check now" button in the card below.
                Text(
                    "Watchlist",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            }
            val items = state.items
            when {
                items == null -> Unit
                items.isEmpty() -> EmptyWatchlist(actions, Modifier.fillMaxSize())
                else -> LazyColumn(
                    Modifier.fillMaxSize().testTag("watchList"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!canNotify) item("notify") { NotificationsOff(actions.onAllowNotifications) }
                    item("header") { CheckCard(state, actions) }
                    items(items, key = { it.mint }) { token ->
                        WatchRow(token, now, actions)
                    }
                    item("footer") {
                        Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "Swipe a token to stop watching it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SniffTheme.colors.muted,
                            )
                            Spacer(Modifier.height(8.dp))
                            CoinGeckoAttribution(null)
                            Spacer(Modifier.navigationBarsPadding())
                        }
                    }
                }
            }
        }
    }
}

/** This install's background interval: 30 min for Seeker Genesis holders, else 60 (see [WatchScheduler]). */
@Composable
private fun rememberWatchInterval(): Long {
    val context = LocalContext.current
    return remember(context) { runCatching { WatchScheduler.intervalMinutes(context) }.getOrDefault(WatchScheduler.INTERVAL_MINUTES) }
}

@Composable
private fun CheckCard(state: WatchlistUiState, actions: WatchlistActions) {
    SniffCard {
        val count = state.items.orEmpty().size
        val interval = rememberWatchInterval()
        val perk = if (interval == WatchScheduler.HOLDER_INTERVAL_MINUTES) " (Seeker Genesis perk)" else ""
        Text(
            "Re-checked about every $interval min$perk; you get an alert if one gets worse.",
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.muted,
        )
        if (count >= WatchChecker.MAX_TOKENS) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (count > WatchChecker.MAX_TOKENS) {
                    "Each check covers ${WatchChecker.MAX_TOKENS} tokens, least recently checked first. Remove a few so every token is checked each time."
                } else {
                    "Your watchlist is full (${WatchChecker.MAX_TOKENS} tokens). Remove one to watch another."
                },
                style = MaterialTheme.typography.bodySmall,
                color = SniffTheme.colors.caution,
            )
        }
        Spacer(Modifier.height(12.dp))
        SecondaryButton(
            if (state.checking) "Checking…" else "Check now",
            actions.onCheckNow,
            Modifier.fillMaxWidth().testTag("checkNow"),
            enabled = !state.checking,
            icon = SniffIcons.Refresh,
        )
        state.lastRun?.let { run ->
            Spacer(Modifier.height(8.dp))
            Text(
                run.text,
                style = MaterialTheme.typography.bodySmall,
                color = if (run.isError) SniffTheme.colors.caution else SniffTheme.colors.muted,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
        actions.onRunBackgroundNow?.let { run ->
            TextButton(onClick = run, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Debug: run background job now", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun NotificationsOff(onAllow: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(SniffTheme.colors.caution.copy(alpha = 0.14f))
            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(WatchIcons.BellOutline, null, Modifier.size(18.dp), tint = SniffTheme.colors.caution)
        Spacer(Modifier.width(10.dp))
        Text(
            "Notifications are off, so alerts can't reach you.",
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.caution,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onAllow) { Text("Allow") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WatchRow(token: WatchedToken, now: Instant, actions: WatchlistActions) {
    val dismiss = rememberSwipeToDismissBoxState()
    LaunchedEffect(dismiss.currentValue) {
        if (dismiss.currentValue != SwipeToDismissBoxValue.Settled) {
            actions.onRemove(token)
            dismiss.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }
    val levelColor = SniffTheme.colors.level(token.level)
    SwipeToDismissBox(
        state = dismiss,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().clip(MaterialTheme.shapes.large).background(SniffTheme.colors.danger.copy(alpha = 0.18f)).padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Icon(SniffIcons.Delete, contentDescription = "Stop watching", tint = SniffTheme.colors.danger) }
        },
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = SniffTheme.colors.raised,
            border = BorderStroke(1.dp, if (token.change?.worse == true) levelColor.copy(alpha = 0.6f) else SniffTheme.colors.line),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    // Swipe has no screen-reader equivalent: offer removal as an action.
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction("Stop watching") {
                                actions.onRemove(token)
                                true
                            },
                        )
                    }
                    .combinedClickable(
                        onClick = { actions.onOpen(token) },
                        onLongClick = actions.onDebugResetBaseline?.let { reset -> { reset(token) } },
                    )
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TokenAvatar(token.imageUrl, token.displaySymbol, levelColor, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(token.displaySymbol, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        val name = token.name?.takeIf { it.isNotBlank() && it != token.symbol }
                        if (name != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(name, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        }
                    }
                    val change = token.change
                    if (change != null) {
                        Spacer(Modifier.height(4.dp))
                        ChangeMarker(change)
                        change.reason?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else if (token.headline != null) {
                        Text(token.headline, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        token.lastCheckedAt?.let { "Checked " + Format.ago(Instant.ofEpochMilli(it), now) } ?: "Not checked yet",
                        style = MaterialTheme.typography.labelMedium,
                        color = SniffTheme.colors.muted,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (token.level != null) LevelBadge(token.level)
            }
        }
    }
}

/** "Caution → Danger" for a level change, "New red flag" for a signal-only alert. */
@Composable
private fun ChangeMarker(change: WatchChange) {
    val color = SniffTheme.colors.level(change.to)
    val text = if (change.from != null && change.to != null && change.from != change.to) {
        change.from.style().label + " → " + change.to.style().label
    } else {
        "New red flag"
    }
    Pill(text, color, icon = if (change.worse) SniffIcons.Warning else SniffIcons.Info, modifier = Modifier.testTag("changeMarker"))
}

@Composable
private fun EmptyWatchlist(actions: WatchlistActions, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(horizontal = 32.dp).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(WatchIcons.BellOutline, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(16.dp))
        Text("Nothing on your watchlist yet", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap the bell on any token to watch it. Sniff re-checks watched tokens about every " +
                "${rememberWatchInterval()} minutes with CoinGecko onchain data and alerts you when one gets worse.",
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.muted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        PrimaryButton(
            "Watch risky tokens in my wallet",
            actions.onOpenWallet,
            Modifier.fillMaxWidth().testTag("emptyOpenWallet"),
            icon = SniffIcons.Wallet,
        )
        Spacer(Modifier.height(10.dp))
        SecondaryButton(
            "Browse trending",
            actions.onBrowseTrending,
            Modifier.fillMaxWidth().testTag("emptyBrowseTrending"),
            icon = SniffIcons.TrendingUp,
        )
        Spacer(Modifier.height(16.dp))
        CoinGeckoAttribution(null)
    }
}

// --- Previews ---

internal object WatchPreviewData {
    val now: Instant = Instant.parse("2026-12-09T11:30:00Z")
    private val nowMs = now.toEpochMilli()

    val items: List<WatchedToken> = listOf(
        WatchedToken.fromVerdict(Fixtures.danger, nowMs - 3_600_000).withVerdict(Fixtures.danger, nowMs - 4 * 60_000).copy(
            change = WatchChange(VerdictLevel.CAUTION, VerdictLevel.DANGER, worse = true, reason = "Thin liquidity", at = nowMs - 4 * 60_000),
        ),
        WatchedToken.fromVerdict(Fixtures.caution, nowMs - 7_200_000).copy(lastCheckedAt = nowMs - 12 * 60_000),
        WatchedToken.fromVerdict(Fixtures.noRedFlags, nowMs - 9_000_000).copy(
            lastCheckedAt = nowMs - 12 * 60_000,
            change = WatchChange(VerdictLevel.CAUTION, VerdictLevel.NO_RED_FLAGS, worse = false, at = nowMs - 30 * 60_000),
        ),
        WatchedToken(mint = Fixtures.unknown.mint, symbol = "NEWT", name = "Newt", level = null, lastDepth = Depth.FAST, addedAt = nowMs - 60_000),
    )
}

@Preview(name = "Watchlist", widthDp = 400, heightDp = 900)
@Composable
private fun WatchlistPreview() = SniffTheme(darkTheme = true) {
    WatchlistContent(
        WatchlistUiState(WatchPreviewData.items, lastRun = RunMessage("Checked 4 tokens · 1 got worse", false)),
        canNotify = false,
        actions = WatchlistActions(onRunBackgroundNow = {}),
        now = WatchPreviewData.now,
    )
}

@Preview(name = "Watchlist light", widthDp = 400, heightDp = 900)
@Composable
private fun WatchlistLightPreview() = SniffTheme(darkTheme = false) {
    WatchlistContent(WatchlistUiState(WatchPreviewData.items, checking = true), canNotify = true, actions = WatchlistActions(), now = WatchPreviewData.now)
}

@Preview(name = "Watchlist empty", widthDp = 400, heightDp = 800)
@Composable
private fun WatchlistEmptyPreview() = SniffTheme(darkTheme = true) {
    WatchlistContent(WatchlistUiState(emptyList()), canNotify = true, actions = WatchlistActions())
}
