package app.sniff.ui.settings

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.BuildConfig
import app.sniff.appContainer
import app.sniff.core.model.AlertFilter
import app.sniff.core.model.Settings
import app.sniff.core.model.WalletSession
import app.sniff.data.ThemeMode
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.Format
import app.sniff.ui.components.Pill
import app.sniff.ui.components.SecondaryButton
import app.sniff.ui.components.SectionLabel
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import com.solanamobile.seekerconnect.compose.SeekerConnectButton
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: Settings,
    val theme: ThemeMode,
    val wallet: WalletSession?,
    val listenerEnabled: Boolean,
    val canPostNotifications: Boolean,
    val apiBaseUrl: String = "",
    val versionName: String = "",
)

class SettingsActions(
    val onBack: () -> Unit,
    val onCaptureEnabled: (Boolean) -> Unit,
    val onAppAllowed: (String, Boolean) -> Unit,
    val onTheme: (ThemeMode) -> Unit,
    val onConnect: () -> Unit,
    val onDisconnect: () -> Unit,
    val onOpenListenerSettings: () -> Unit,
    val onRequestNotifications: () -> Unit,
    val onClearHistory: () -> Unit,
    val onAlertFilter: (AlertFilter) -> Unit = {},
)

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val container = LocalContext.current.appContainer
    val settings by container.settings.settings.collectAsStateWithLifecycle(Settings())
    val theme by container.settingsStore.themeMode.collectAsStateWithLifecycle(ThemeMode.DARK)
    val wallet by container.wallet.session.collectAsStateWithLifecycle()
    val access = rememberAccessState()
    val host = LocalActivity.current as? ComponentActivity
    val scope = rememberCoroutineScope()

    SettingsContent(
        state = SettingsUiState(
            settings = settings,
            theme = theme,
            wallet = wallet,
            listenerEnabled = access.listenerEnabled,
            canPostNotifications = access.canPostNotifications,
            apiBaseUrl = container.apiBaseUrl,
            versionName = BuildConfig.VERSION_NAME,
        ),
        actions = SettingsActions(
            onBack = onBack,
            onCaptureEnabled = { on -> scope.launch { container.settings.update { it.copy(notificationCaptureEnabled = on) } } },
            onAppAllowed = { pkg, on ->
                scope.launch {
                    container.settings.update { it.copy(allowedPackages = if (on) it.allowedPackages + pkg else it.allowedPackages - pkg) }
                }
            },
            onTheme = { mode -> scope.launch { container.settingsStore.setThemeMode(mode) } },
            onConnect = { host?.let { h -> scope.launch { runCatching { container.wallet.connect(h) } } } },
            onDisconnect = { scope.launch { container.wallet.disconnect() } },
            onOpenListenerSettings = access.openListenerSettings,
            onRequestNotifications = access.requestPostNotifications,
            onClearHistory = { scope.launch { container.history.clear() } },
            onAlertFilter = { filter -> scope.launch { container.settings.update { it.copy(alertFilter = filter) } } },
        ),
    )
}

@Composable
fun SettingsContent(state: SettingsUiState, actions: SettingsActions) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
    ) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = actions.onBack) { Icon(SniffIcons.Back, contentDescription = "Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            WalletCard(state.wallet, actions)
            CaptureCard(state, actions)
            AppsCard(state.settings, actions)
            AppearanceCard(state.theme, actions.onTheme)
            PrivacyCard(actions.onClearHistory)
            AboutCard(state)
        }
    }
}

@Composable
private fun WalletCard(wallet: WalletSession?, actions: SettingsActions) {
    SniffCard {
        SectionLabel("Wallet")
        Spacer(Modifier.height(12.dp))
        if (wallet == null) {
            Text("Connect a wallet to vote on tokens and buy. Sniff never sees your keys.", style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
            Spacer(Modifier.height(12.dp))
            SeekerConnectButton(onClick = actions.onConnect, modifier = Modifier.fillMaxWidth())
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(SniffIcons.Wallet, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(wallet.label ?: "Connected wallet", style = MaterialTheme.typography.titleSmall)
                    Text(Format.shortAddress(wallet.address, 6, 6), style = SniffType.mono, color = SniffTheme.colors.muted)
                }
            }
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Disconnect", actions.onDisconnect, Modifier.fillMaxWidth().testTag("disconnect"), contentColor = SniffTheme.colors.danger)
        }
    }
}

@Composable
private fun CaptureCard(state: SettingsUiState, actions: SettingsActions) {
    SniffCard {
        SectionLabel("Chat alerts")
        Spacer(Modifier.height(8.dp))
        ToggleRow(
            title = "Check addresses in notifications",
            subtitle = "Sniff reads new notifications from the apps below and checks any token address it finds.",
            checked = state.settings.notificationCaptureEnabled,
            onChange = actions.onCaptureEnabled,
            tag = "captureSwitch",
        )
        ToggleRow(
            title = "Alert only on Danger and Caution",
            subtitle = "No alert for tokens without red flags or with too little data. History still lists every check.",
            checked = state.settings.alertFilter == AlertFilter.RISKY_ONLY,
            onChange = { on -> actions.onAlertFilter(if (on) AlertFilter.RISKY_ONLY else AlertFilter.ALL) },
            tag = "riskyOnlySwitch",
        )
        HorizontalDivider(color = SniffTheme.colors.line, modifier = Modifier.padding(vertical = 8.dp))
        AccessRow(
            title = "Notification access",
            granted = state.listenerEnabled,
            action = if (state.listenerEnabled) "Manage" else "Allow",
            onAction = actions.onOpenListenerSettings,
        )
        AccessRow(
            title = "Verdict alerts over your chats",
            granted = state.canPostNotifications,
            action = if (state.canPostNotifications) null else "Allow",
            onAction = actions.onRequestNotifications,
        )
    }
}

@Composable
private fun AccessRow(title: String, granted: Boolean, action: String?, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // Title and state are one stop for TalkBack ("Notification access, On"); the button is the next.
        Row(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Pill(if (granted) "On" else "Off", if (granted) SniffTheme.colors.noRedFlags else SniffTheme.colors.unknown)
        }
        if (action != null) {
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit, tag: String? = null) {
    // The whole row is the switch: one TalkBack stop ("title, subtitle, switch, on") and a large
    // touch target; the Switch itself only draws the state.
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                uncheckedTrackColor = SniffTheme.colors.high,
                uncheckedBorderColor = SniffTheme.colors.line,
            ),
        )
    }
}

/**
 * The per-app switches, folded by default behind one row ("12 of 13 apps on"), so Appearance and
 * Privacy are not buried under a dozen toggles. Rows show app names, not package ids.
 */
@Composable
private fun AppsCard(settings: Settings, actions: SettingsActions, expandedByDefault: Boolean = false) {
    val context = LocalContext.current
    val packages = KnownApps.listed(settings.allowedPackages)
    val labels = remember(packages) { packages.associateWith { KnownApps.label(context, it) } }
    val onCount = packages.count { it in settings.allowedPackages }
    var expanded by rememberSaveable { mutableStateOf(expandedByDefault) }
    SniffCard {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.small)
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (expanded) "Hide the app list" else "Show the app list",
                    onClick = { expanded = !expanded },
                )
                .semantics(mergeDescendants = true) { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .testTag("appsToggle"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Apps to watch")
                Spacer(Modifier.height(4.dp))
                Text(KnownApps.summary(onCount, packages.size), style = MaterialTheme.typography.bodyLarge)
                Text("Only notifications from these apps are read.", style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
            }
            Spacer(Modifier.width(8.dp))
            Icon(if (expanded) SniffIcons.ExpandLess else SniffIcons.ExpandMore, null, tint = SniffTheme.colors.muted)
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.padding(top = 4.dp)) {
                packages.forEach { pkg ->
                    ToggleRow(
                        title = labels.getValue(pkg),
                        subtitle = null,
                        checked = pkg in settings.allowedPackages,
                        onChange = { on -> actions.onAppAllowed(pkg, on) },
                        tag = "app:$pkg",
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceCard(theme: ThemeMode, onTheme: (ThemeMode) -> Unit) {
    SniffCard {
        SectionLabel("Appearance")
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().clip(CircleShape).background(SniffTheme.colors.high).padding(4.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(ThemeMode.DARK to "Dark", ThemeMode.LIGHT to "Light", ThemeMode.SYSTEM to "System").forEach { (mode, label) ->
                val on = mode == theme
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .background(if (on) SniffTheme.colors.raised else Color.Transparent)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onTheme(mode) })
                        .padding(horizontal = 6.dp, vertical = 10.dp)
                        .testTag("theme:$label"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (on) MaterialTheme.colorScheme.onSurface else SniffTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PrivacyCard(onClearHistory: () -> Unit) {
    SniffCard {
        SectionLabel("Privacy")
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Top) {
            Icon(SniffIcons.Lock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(
                "Only the token address leaves your phone. Message text and screenshots are read on the device and never uploaded or logged. History stays on this phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = SniffTheme.colors.muted,
            )
        }
        Spacer(Modifier.height(12.dp))
        SecondaryButton("Clear history", onClearHistory, Modifier.fillMaxWidth(), icon = SniffIcons.Delete)
    }
}

@Composable
private fun AboutCard(state: SettingsUiState) {
    SniffCard(padding = PaddingValues(16.dp)) {
        SectionLabel("About")
        Spacer(Modifier.height(10.dp))
        AboutRow("Version", state.versionName)
        AboutRow("Network", "Solana mainnet")
        if (BuildConfig.DEBUG) AboutRow("Backend", state.apiBaseUrl)
        Spacer(Modifier.height(8.dp))
        Text(
            "Verdicts describe observable on-chain facts. They are not financial advice.",
            style = MaterialTheme.typography.bodySmall,
            color = SniffTheme.colors.muted,
        )
        Spacer(Modifier.height(6.dp))
        CoinGeckoAttribution(null)
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}
