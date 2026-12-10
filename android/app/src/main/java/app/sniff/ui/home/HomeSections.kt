package app.sniff.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.DiscoverList
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.LevelBadge
import app.sniff.ui.components.Load
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SecondaryButton
import app.sniff.ui.components.SectionLabel
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.Spinner
import app.sniff.ui.components.TokenListRow
import app.sniff.ui.components.TokenListRowSkeleton
import app.sniff.ui.components.rememberStackActions
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType

// Home sections added in v1.1: shortcuts, live demo, discover.

/** Entry points to the watchlist and wallet screens. */
@Composable
internal fun Shortcuts(onWatchlist: () -> Unit, onWallet: () -> Unit) {
    // Side by side the two cards clip with a large font or on a narrow screen: then one per line.
    if (rememberStackActions()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShortcutCard(SniffIcons.Star, "Watchlist", "Tokens you follow", onWatchlist, Modifier.fillMaxWidth().testTag("watchlistButton"))
            ShortcutCard(SniffIcons.Wallet, "My wallet", "Check what you hold", onWallet, Modifier.fillMaxWidth().testTag("walletButton"))
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShortcutCard(SniffIcons.Star, "Watchlist", "Tokens you follow", onWatchlist, Modifier.weight(1f).testTag("watchlistButton"))
            ShortcutCard(SniffIcons.Wallet, "My wallet", "Check what you hold", onWallet, Modifier.weight(1f).testTag("walletButton"))
        }
    }
}

@Composable
private fun ShortcutCard(icon: ImageVector, title: String, text: String, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = SniffTheme.colors.raised,
        border = BorderStroke(1.dp, SniffTheme.colors.line),
        modifier = modifier,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(text, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The live demo. [prominent] (empty history) shows the full pitch; otherwise an idle demo is a
 * small link and the card appears only while it runs.
 *
 * @param onSeeWhy opens the verdict sheet for a mint, as a tap on the alert does over a chat
 */
@Composable
internal fun LiveDemoSection(
    state: DemoUiState,
    prominent: Boolean,
    onStart: () -> Unit,
    onDismiss: () -> Unit,
    onSeeWhy: (String) -> Unit,
    onAllowNotifications: () -> Unit,
) {
    when (state) {
        DemoUiState.Idle -> if (prominent) DemoPitch(onStart) else DemoLink(onStart)
        DemoUiState.Preparing -> DemoPreparing(onDismiss)
        is DemoUiState.Running, is DemoUiState.Done -> DemoProgress(state, onStart, onDismiss, onSeeWhy, onAllowNotifications)
    }
}

@Composable
private fun DemoPitch(onStart: () -> Unit) {
    SniffCard(modifier = Modifier.testTag("demoCard"), border = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(SniffIcons.Bell, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(
                "Watch Sniff catch a risky token in a chat",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "No crypto chats on this phone? The demo makes up a chat message with a real token address, a risky " +
                "one when Sniff finds one among new pools, and runs it through the same check as a real notification. " +
                "The alert pops up a few seconds later.",
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.muted,
        )
        Spacer(Modifier.height(12.dp))
        PrimaryButton("Try a live demo", onStart, Modifier.fillMaxWidth().testTag("demoButton"), icon = SniffIcons.PlayCircle)
    }
}

@Composable
private fun DemoLink(onStart: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        TextButton(onClick = onStart, modifier = Modifier.testTag("demoButton")) {
            Icon(SniffIcons.PlayCircle, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Try a live demo: watch Sniff catch a risky token", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The first moment of a demo: picking a risky token from the "new" list (a few seconds at most). */
@Composable
private fun DemoPreparing(onDismiss: () -> Unit) {
    SniffCard(modifier = Modifier.animateContentSize().testTag("demoCard"), border = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) {
        DemoHeader(onDismiss)
        StepRow("Picking a token from new Solana pools", done = false, active = true)
    }
}

@Composable
private fun DemoHeader(onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionLabel("Live demo", Modifier.weight(1f))
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(SniffIcons.Close, contentDescription = "Close the demo", Modifier.size(18.dp), tint = SniffTheme.colors.muted)
        }
    }
}

@Composable
private fun DemoProgress(
    state: DemoUiState,
    onRunAgain: () -> Unit,
    onDismiss: () -> Unit,
    onSeeWhy: (String) -> Unit,
    onAllowNotifications: () -> Unit,
) {
    val token: DemoToken
    val message: String
    val step: DemoStep?
    when (state) {
        is DemoUiState.Running -> { token = state.token; message = state.message; step = state.step }
        is DemoUiState.Done -> { token = state.token; message = state.message; step = null }
        DemoUiState.Idle, DemoUiState.Preparing -> return
    }
    SniffCard(modifier = Modifier.animateContentSize().testTag("demoCard"), border = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) {
        DemoHeader(onDismiss)
        ChatBubble(message, token.mint)
        Spacer(Modifier.height(10.dp))
        DemoStep.entries.forEach { s ->
            val done = step == null || s.ordinal < step.ordinal
            StepRow(s.label, done = done, active = s == step)
        }
        if (state is DemoUiState.Done) DemoResult(state, onRunAgain, onSeeWhy, onAllowNotifications)
    }
}

/** The made-up message, styled like an incoming chat bubble, with the address highlighted. */
@Composable
private fun ChatBubble(message: String, address: String) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(SniffIcons.Chat, null, Modifier.size(14.dp), tint = SniffTheme.colors.muted)
            Spacer(Modifier.width(6.dp))
            Text("Alpha calls · simulated chat", style = MaterialTheme.typography.labelMedium, color = SniffTheme.colors.muted)
        }
        Spacer(Modifier.height(6.dp))
        val text = buildAnnotatedString {
            val i = message.indexOf(address)
            if (i < 0) {
                append(message)
            } else {
                append(message.substring(0, i))
                withStyle(SpanStyle(fontFamily = SniffType.mono.fontFamily, color = MaterialTheme.colorScheme.primary)) { append(address) }
                append(message.substring(i + address.length))
            }
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp))
                .background(SniffTheme.colors.high)
                .padding(horizontal = 12.dp, vertical = 9.dp)
                .testTag("demoMessage"),
        )
    }
}

@Composable
private fun StepRow(label: String, done: Boolean, active: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            when {
                active -> Spinner(Modifier.size(14.dp))
                done -> Icon(SniffIcons.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                else -> Box(Modifier.size(6.dp).clip(CircleShape).background(SniffTheme.colors.line))
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (done || active) MaterialTheme.colorScheme.onSurface else SniffTheme.colors.muted,
        )
    }
}

@Composable
private fun DemoResult(
    state: DemoUiState.Done,
    onRunAgain: () -> Unit,
    onSeeWhy: (String) -> Unit,
    onAllowNotifications: () -> Unit,
) {
    Spacer(Modifier.height(10.dp))
    when (val outcome = state.outcome) {
        is DemoOutcome.Alerted -> {
            val v = outcome.verdict
            Row(verticalAlignment = Alignment.CenterVertically) {
                LevelBadge(v.verdict.level)
                Spacer(Modifier.width(8.dp))
                Text(
                    "${v.token.symbol}: ${v.verdict.headline}",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            if (state.notified) {
                Text(
                    demoNotifiedText(v.verdict.level),
                    style = MaterialTheme.typography.bodySmall,
                    color = SniffTheme.colors.muted,
                    modifier = Modifier.testTag("demoNotified"),
                )
            } else {
                Text(
                    "Notifications are off for Sniff, so the alert could not be shown.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SniffTheme.colors.caution,
                )
                TextButton(onClick = onAllowNotifications) { Text("Allow notifications") }
            }
            Spacer(Modifier.height(10.dp))
            if (rememberStackActions()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("See why", { onSeeWhy(v.mint) }, Modifier.fillMaxWidth().testTag("demoOpen"))
                    SecondaryButton("Next token", onRunAgain, Modifier.fillMaxWidth().testTag("demoAgain"), icon = SniffIcons.Refresh)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("See why", { onSeeWhy(v.mint) }, Modifier.weight(1f).testTag("demoOpen"))
                    SecondaryButton("Next token", onRunAgain, Modifier.weight(1f).testTag("demoAgain"), icon = SniffIcons.Refresh)
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CoinGeckoAttribution(v.attribution) }
        }
        is DemoOutcome.Failed -> {
            Text(
                demoFailureText(outcome),
                style = MaterialTheme.typography.bodySmall,
                color = SniffTheme.colors.caution,
            )
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Try again", onRunAgain, Modifier.fillMaxWidth(), icon = SniffIcons.Refresh)
        }
    }
}

/**
 * What the demo card says when the check did not produce a verdict. Chosen by the failure's code:
 * the raw error text of a connection failure names hosts and sockets, which is not for the user.
 */
internal fun demoFailureText(outcome: DemoOutcome.Failed): String = when (outcome.code) {
    ApiErrorCode.NETWORK -> "Can't reach Sniff. Check your connection and try again."
    ApiErrorCode.RATE_LIMITED -> "Too many checks. Wait a moment and try again."
    ApiErrorCode.UPSTREAM -> "CoinGecko did not answer. Try again in a moment."
    // Sniff's own wording (see LiveDemo.run), not an exception's.
    LiveDemo.PARTIAL, LiveDemo.NOT_FOUND, LiveDemo.NO_ADDRESS -> "Could not check the token right now. ${outcome.message}"
    else -> "Something went wrong. Try again."
}

/** Danger and Caution alerts pop up over the screen; the others wait in the shade. */
internal fun demoNotifiedText(level: VerdictLevel): String = when (level) {
    VerdictLevel.DANGER, VerdictLevel.CAUTION ->
        "Alert posted. It pops up at the top of the screen, as it would over your chat. Tap it to see why, right over the chat."
    VerdictLevel.NO_RED_FLAGS, VerdictLevel.UNKNOWN ->
        "Alert posted quietly. Swipe down from the top of the screen to see it. Only Danger and Caution pop up over your chat."
}

/**
 * Trending and new Solana tokens. Hidden by the caller when [DiscoverUiState.visible] is false.
 * At most [limit] rows, so the history below stays reachable.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverSection(
    state: DiscoverUiState,
    onSelect: (DiscoverList) -> Unit,
    onRefresh: () -> Unit,
    onOpenToken: (String) -> Unit,
    limit: Int = 8,
) {
    Column(Modifier.fillMaxWidth().testTag("discoverSection")) {
        SectionLabel("Discover") {
            if (state.refreshing) {
                Spinner(Modifier.size(16.dp))
            } else {
                IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp)) {
                    Icon(SniffIcons.Refresh, contentDescription = "Refresh", Modifier.size(18.dp), tint = SniffTheme.colors.muted)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DiscoverChip("Trending", SniffIcons.TrendingUp, state.selected == DiscoverList.TRENDING) { onSelect(DiscoverList.TRENDING) }
            DiscoverChip("New on Solana", SniffIcons.Bolt, state.selected == DiscoverList.NEW) { onSelect(DiscoverList.NEW) }
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val current = state.current) {
                null, Load.Loading -> repeat(3) { TokenListRowSkeleton() }
                is Load.Failed -> Text(
                    "This list is not available right now.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SniffTheme.colors.muted,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                is Load.Ready -> {
                    val items: List<TokenListItem> = current.value.items.distinctBy { it.mint }.take(limit)
                    if (items.isEmpty()) {
                        Text("Nothing here right now.", style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
                    }
                    items.forEach { item -> TokenListRow(item, onClick = { onOpenToken(item.mint) }) }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CoinGeckoAttribution(current.value.attribution, Modifier.testTag("discoverAttribution"))
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverChip(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    // A tab of the discover lists: TalkBack reads "Trending, tab, selected".
    Surface(
        selected = selected,
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) accent.copy(alpha = 0.16f) else SniffTheme.colors.raised,
        border = BorderStroke(1.dp, if (selected) accent.copy(alpha = 0.5f) else SniffTheme.colors.line),
        modifier = Modifier.semantics { role = Role.Tab }.testTag("discoverTab:$label"),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = if (selected) accent else SniffTheme.colors.muted)
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) accent else MaterialTheme.colorScheme.onSurface)
        }
    }
}
