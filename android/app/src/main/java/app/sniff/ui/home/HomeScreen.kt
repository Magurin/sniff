package app.sniff.ui.home

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.sniff.BuildConfig
import app.sniff.appContainer
import app.sniff.capture.QrScanActivity
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.DiscoverList
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.Settings
import app.sniff.core.model.WalletSession
import app.sniff.ui.Routes
import app.sniff.ui.components.Format
import app.sniff.ui.components.LevelBadge
import app.sniff.ui.components.Load
import app.sniff.ui.components.OfflineBanner
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SectionLabel
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.SniffMark
import app.sniff.ui.components.TokenAvatar
import app.sniff.ui.components.TokenLogos
import app.sniff.ui.components.UiError
import app.sniff.ui.components.toUiError
import app.sniff.ui.settings.KnownApps
import app.sniff.ui.settings.SystemAccess
import app.sniff.ui.settings.rememberAccessState
import app.sniff.ui.sheet.VerdictBottomSheet
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

data class HomeUiState(
    val history: List<HistoryEntry> = emptyList(),
    val online: Boolean = true,
    val wallet: WalletSession? = null,
    /** Debug builds: offer the contract fixtures as samples. */
    val showDemo: Boolean = false,
    /** Default: hidden (as after a failed load), so previews without data show no section. */
    val discover: DiscoverUiState = DiscoverUiState(lists = mapOf(DiscoverList.TRENDING to Load.Failed(UiError(UiError.Kind.OTHER, "", "")))),
    val demo: DemoUiState = DemoUiState.Idle,
    /** Null: not known yet (previews), no status line. */
    val chatAlerts: ChatAlertStatus? = null,
    /** A fresh clip that may hold an address: offer to check it. */
    val clipboardOffer: Boolean = false,
    /** A risky token from "New on Solana", offered among the "Try one" chips. */
    val riskySample: SampleToken? = null,
)

/** Home callbacks added in v1.1 (search, shortcuts, discover, live demo) and v0.3 (status, clipboard). */
data class HomeActions(
    val onOpenRoute: (String) -> Unit = {},
    val onOpenToken: (String) -> Unit = {},
    val onSelectDiscover: (DiscoverList) -> Unit = {},
    val onRefreshDiscover: () -> Unit = {},
    val onStartDemo: () -> Unit = {},
    val onDismissDemo: () -> Unit = {},
    val onAllowNotifications: () -> Unit = {},
    /** The demo's "See why": the verdict sheet over home, as a tapped alert shows it over a chat. */
    val onSeeWhy: (String) -> Unit = {},
    /** A ticker or name typed in the address field. */
    val onSearch: (String) -> Unit = {},
    val onTurnOnAlerts: () -> Unit = {},
    val onCheckClipboard: () -> Unit = {},
    val onDismissClipboard: () -> Unit = {},
)

/** History rows shown before "Show all", so the discover lists below stay in reach. */
private const val HISTORY_PREVIEW = 5

/**
 * Route entry: paste field, history feed, verdict sheet for pasted addresses.
 *
 * @param onOpenRoute opens another top-level route, e.g. [app.sniff.ui.Routes.SEARCH],
 *   [app.sniff.ui.Routes.WATCHLIST], [app.sniff.ui.Routes.WALLET]
 * @param autoStartDemo start the live demo once (the end of onboarding); [onAutoStartDemoConsumed]
 *   is called when it starts
 */
@Composable
fun HomeScreen(
    onOpenToken: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRoute: (String) -> Unit = {},
    autoStartDemo: Boolean = false,
    onAutoStartDemoConsumed: () -> Unit = {},
) {
    val container = LocalContext.current.appContainer
    val history by container.history.entries.collectAsStateWithLifecycle(emptyList())
    val online by container.connectivity.online.collectAsStateWithLifecycle()
    val wallet by container.wallet.session.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(null)
    val access = rememberAccessState()
    val host = LocalActivity.current as? ComponentActivity
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // The verdict sheet: the address, and whether opening it records a new history entry.
    var sheetAddress by rememberSaveable { mutableStateOf<String?>(null) }
    var sheetRecords by rememberSaveable { mutableStateOf(true) }
    var walletError by remember { mutableStateOf<String?>(null) }
    // History rows removed but still undoable: hidden here, deleted when the snackbar goes.
    var hidden by remember { mutableStateOf(emptySet<String>()) }
    var handledClip by rememberSaveable { mutableLongStateOf(0L) }
    var clipOffer by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val vm: HomeViewModel = viewModel {
        HomeViewModel.create(container, context.packageName, NotificationManagerCompat.from(context.applicationContext))
    }
    val discover by vm.discover.state.collectAsStateWithLifecycle()
    val demo by vm.demo.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { TokenLogos.init(context) }
    RememberLogos(history, discover, demo, sheetAddress)

    val openSheet: (String, Boolean) -> Unit = { address, record ->
        sheetRecords = record
        sheetAddress = address
    }

    // The demo posts a real notification: ask for the permission first, then run either way
    // (the card says how to turn notifications on if they stay off).
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.demo.start() }
    val startDemo = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.demo.start()
        }
    }
    LaunchedEffect(autoStartDemo) {
        if (autoStartDemo) {
            onAutoStartDemoConsumed()
            startDemo()
        }
    }

    // Clipboard: only the clip's description is looked at when the window gains focus (Android
    // allows clipboard access only then); the text is read when the user taps the offer.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, handledClip) {
        if (windowFocused) {
            val peek = peekClipboard(context)
            clipOffer = peek != null &&
                ClipboardOffer.shouldOffer(peek.hasText, peek.sensitive, peek.timestamp, System.currentTimeMillis(), handledClip)
        }
    }

    fun removeWithUndo(entries: List<HistoryEntry>, message: String, all: Boolean) {
        val addresses = entries.map { it.address }.toSet()
        if (addresses.isEmpty()) return
        hidden = hidden + addresses
        scope.launch {
            var undone = false
            try {
                undone = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed
            } finally {
                if (undone) {
                    hidden = hidden - addresses
                } else {
                    // Outlives the screen: leaving home while the snackbar shows still deletes.
                    container.appScope.launch {
                        runCatching {
                            val current = container.history.entries.first()
                            if (all && current.all { it.address in addresses }) {
                                container.history.clear()
                            } else {
                                addresses.forEach { container.history.remove(it) }
                            }
                        }
                        withContext(Dispatchers.Main) { hidden = hidden - addresses }
                    }
                }
            }
        }
    }

    val shown = if (hidden.isEmpty()) history else history.filterNot { it.address in hidden }
    val chatAlerts = settings?.let { s -> chatAlertStatus(s, access.listenerEnabled, access.canPostNotifications) }

    HomeContent(
        state = HomeUiState(
            history = shown,
            online = online,
            wallet = wallet,
            showDemo = BuildConfig.DEBUG,
            discover = discover,
            demo = demo,
            chatAlerts = chatAlerts,
            clipboardOffer = clipOffer,
            riskySample = discover.riskyNew?.let { SampleToken(it.symbol.trim().removePrefix("$").ifBlank { "New token" }, it.mint, it.level, risky = true) },
        ),
        onCheck = { address -> openSheet(address, true) },
        onOpenEntry = { entry -> onOpenToken(entry.mint ?: entry.address) },
        onRemove = { entry -> removeWithUndo(listOf(entry), "Removed ${entry.symbol ?: Format.shortAddress(entry.address)}", all = false) },
        onClearHistory = { removeWithUndo(shown, "History cleared", all = true) },
        onConnect = {
            if (wallet != null) {
                onOpenRoute(Routes.WALLET)
            } else if (host != null) {
                scope.launch {
                    walletError = try {
                        container.wallet.connect(host)
                        null
                    } catch (e: Exception) {
                        e.toUiError().title
                    }
                }
            }
        },
        onOpenSettings = onOpenSettings,
        walletError = walletError,
        actions = HomeActions(
            onOpenRoute = onOpenRoute,
            onOpenToken = onOpenToken,
            onSelectDiscover = vm.discover::select,
            onRefreshDiscover = vm.discover::refresh,
            onStartDemo = startDemo,
            onDismissDemo = vm.demo::dismiss,
            onAllowNotifications = {
                runCatching { context.startActivity(SystemAccess.appNotificationSettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
            onSeeWhy = { mint -> openSheet(mint, false) },
            onSearch = { query -> onOpenRoute(Routes.search(query)) },
            onTurnOnAlerts = {
                when (chatAlerts?.missing) {
                    ChatAlertStatus.Missing.NOTIFICATION_ACCESS -> access.openListenerSettings()
                    ChatAlertStatus.Missing.CAPTURE_SWITCH ->
                        scope.launch { container.settings.update { it.copy(notificationCaptureEnabled = true) } }
                    ChatAlertStatus.Missing.POST_NOTIFICATIONS -> access.requestPostNotifications()
                    ChatAlertStatus.Missing.NO_APPS, null -> onOpenSettings()
                }
            },
            onCheckClipboard = {
                val clip = readClipboard(context)
                handledClip = clip?.timestamp ?: System.currentTimeMillis()
                clipOffer = false
                val address = clip?.text?.let { AddressInput.extract(it) }
                if (address != null) {
                    openSheet(address, true)
                } else {
                    scope.launch { snackbar.showSnackbar("No token address in your clipboard") }
                }
            },
            onDismissClipboard = {
                handledClip = peekClipboard(context)?.timestamp ?: System.currentTimeMillis()
                clipOffer = false
            },
        ),
        snackbar = snackbar,
    )

    sheetAddress?.let { address ->
        VerdictBottomSheet(
            address = address,
            onDismiss = { sheetAddress = null },
            onOpenDetails = { mint ->
                sheetAddress = null
                onOpenToken(mint)
            },
            createAs = if (sheetRecords) CaptureSource.PASTE else null,
        )
    }
}

private fun chatAlertStatus(settings: Settings, listenerEnabled: Boolean, canPost: Boolean): ChatAlertStatus {
    val allowed = settings.allowedPackages
    val labels = KnownApps.listed(allowed).filter { it in allowed }.map { KnownApps.label(it) }
    return ChatAlertStatus.of(listenerEnabled, settings.notificationCaptureEnabled, canPost, labels)
}

/** What the clipboard holds, judged from its description only. */
private class ClipPeek(val hasText: Boolean, val sensitive: Boolean, val timestamp: Long)

private fun peekClipboard(context: Context): ClipPeek? {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return null
    return try {
        if (!manager.hasPrimaryClip()) return null
        val description = manager.primaryClipDescription ?: return null
        val sensitive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
        ClipPeek(
            hasText = description.hasMimeType("text/*"),
            sensitive = sensitive,
            timestamp = description.timestamp,
        )
    } catch (e: RuntimeException) {
        null
    }
}

private class ClipText(val text: String, val timestamp: Long)

/** Reads the clip; only on the user's tap (Android 12+ shows a "pasted" toast). */
private fun readClipboard(context: Context): ClipText? {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return null
    return try {
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        ClipText(clip.getItemAt(0).coerceToText(context)?.toString().orEmpty(), clip.description?.timestamp ?: 0L)
    } catch (e: RuntimeException) {
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeContent(
    state: HomeUiState,
    onCheck: (String) -> Unit,
    onOpenEntry: (HistoryEntry) -> Unit,
    onRemove: (HistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
    onConnect: () -> Unit,
    onOpenSettings: () -> Unit,
    walletError: String? = null,
    now: Instant = Instant.now(),
    actions: HomeActions = HomeActions(),
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var showAllHistory by rememberSaveable { mutableStateOf(false) }
    val empty = state.history.isEmpty()
    val demoSection: @Composable (Boolean) -> Unit = { prominent ->
        LiveDemoSection(state.demo, prominent, actions.onStartDemo, actions.onDismissDemo, actions.onSeeWhy, actions.onAllowNotifications)
    }
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.discover.refreshing,
            onRefresh = actions.onRefreshDiscover,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .background(Brush.verticalGradient(0f to MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), 0.3f to Color.Transparent)),
        ) {
            LazyColumn(
                Modifier.fillMaxSize().statusBarsPadding().testTag("homeList"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item("top") { TopRow(state.wallet, onConnect, onOpenSettings, { actions.onOpenRoute(Routes.SEARCH) }, walletError) }
                item("check") {
                    CheckCard(onCheck, actions.onSearch, state.clipboardOffer, actions.onCheckClipboard, actions.onDismissClipboard)
                }
                state.chatAlerts?.let { status -> item("chatAlerts") { ChatAlertLine(status, actions.onTurnOnAlerts, onOpenSettings) } }
                item("shortcuts") { Shortcuts({ actions.onOpenRoute(Routes.WATCHLIST) }, { actions.onOpenRoute(Routes.WALLET) }) }
                if (!state.online) item("offline") { OfflineBanner() }
                // Empty history: the demo pitch comes first. Otherwise a running demo sits above the history.
                if (empty || state.demo != DemoUiState.Idle) item("liveDemo") { demoSection(empty) }
                if (!empty) {
                    item("historyLabel") {
                        SectionLabel("Recent · ${state.history.size}", Modifier.padding(top = 8.dp)) {
                            TextButton(onClick = onClearHistory, modifier = Modifier.testTag("clearHistory")) {
                                Text("Clear", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    val shown = if (showAllHistory) state.history else state.history.take(HISTORY_PREVIEW)
                    items(shown, key = { it.address }) { entry ->
                        HistoryRow(entry, now, onClick = { onOpenEntry(entry) }, onRemove = { onRemove(entry) })
                    }
                    if (state.history.size > HISTORY_PREVIEW) {
                        item("historyMore") {
                            TextButton(onClick = { showAllHistory = !showAllHistory }, modifier = Modifier.fillMaxWidth().testTag("historyMore")) {
                                Text(if (showAllHistory) "Show less" else "Show all ${state.history.size}", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    if (state.demo == DemoUiState.Idle) item("demoLink") { demoSection(false) }
                }
                if (state.discover.visible) {
                    item("discover") {
                        Box(Modifier.padding(top = 8.dp)) {
                            DiscoverSection(state.discover, actions.onSelectDiscover, actions.onRefreshDiscover, actions.onOpenToken)
                        }
                    }
                }
                if (empty) {
                    item("empty") { EmptyState(state.showDemo, state.riskySample, onCheck) }
                } else {
                    item("samples") { SampleChips(state.showDemo, state.riskySample, onCheck, Modifier.padding(top = 12.dp)) }
                }
                item("bottom") { Spacer(Modifier.navigationBarsPadding()) }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().testTag("homeSnackbar"))
    }
}

/**
 * History entries carry no logo URL: learn them from the discover lists, the demo, and verdicts
 * still in the cache (a capture fetched one moments ago), so history rows can show logos.
 */
@Composable
private fun RememberLogos(history: List<HistoryEntry>, discover: DiscoverUiState, demo: DemoUiState, sheetAddress: String?) {
    val container = LocalContext.current.appContainer
    LaunchedEffect(discover.lists) {
        discover.lists.values.forEach { load -> load.valueOrNull?.items?.forEach { TokenLogos.put(it.mint, it.imageUrl) } }
    }
    LaunchedEffect(demo) {
        ((demo as? DemoUiState.Done)?.outcome as? DemoOutcome.Alerted)?.verdict?.let { TokenLogos.put(it.mint, it.token.imageUrl) }
    }
    LaunchedEffect(history, sheetAddress) {
        history.forEach { entry ->
            if (TokenLogos.get(entry.mint ?: entry.address) != null) return@forEach
            val cached = container.verdicts.cached(entry.address) ?: entry.mint?.let { container.verdicts.cached(it) }
            cached?.let { TokenLogos.put(entry.mint ?: entry.address, it.token.imageUrl) }
        }
    }
}

@Composable
private fun TopRow(wallet: WalletSession?, onWallet: () -> Unit, onOpenSettings: () -> Unit, onSearch: () -> Unit, walletError: String?) {
    Column {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SniffMark(30.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                "Sniff",
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onSearch, modifier = Modifier.testTag("searchButton")) {
                Icon(SniffIcons.Search, contentDescription = "Search tokens", tint = SniffTheme.colors.muted)
            }
            WalletChip(wallet, onWallet)
            IconButton(onClick = onOpenSettings) { Icon(SniffIcons.Settings, contentDescription = "Settings", tint = SniffTheme.colors.muted) }
        }
        if (walletError != null) {
            Text(walletError, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.danger, modifier = Modifier.align(Alignment.End))
        }
    }
}

/** "Connect" without a wallet; the short address with one, which opens My wallet. */
@Composable
private fun WalletChip(wallet: WalletSession?, onClick: () -> Unit) {
    val connected = wallet != null
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (connected) SniffTheme.colors.raised else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, if (connected) SniffTheme.colors.line else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = Modifier
            .testTag("walletChip")
            .semantics { if (wallet != null) contentDescription = "My wallet, " + Format.shortAddress(wallet.address) },
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (wallet != null) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                Spacer(Modifier.width(7.dp))
                Text(Format.shortAddress(wallet.address), style = SniffType.mono, maxLines = 1)
            } else {
                Icon(SniffIcons.Wallet, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text("Connect", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun CheckCard(
    onCheck: (String) -> Unit,
    onSearch: (String) -> Unit,
    clipboardOffer: Boolean,
    onCheckClipboard: () -> Unit,
    onDismissClipboard: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun submit(value: String = text) {
        when (val query = AddressInput.route(value)) {
            is HomeQuery.Invalid -> error = query.message
            is HomeQuery.Check -> {
                error = null
                text = query.address
                // Close the keyboard first: a sheet opened under the IME inset lands off screen.
                focus.clearFocus()
                keyboard?.hide()
                onCheck(query.address)
            }
            is HomeQuery.Search -> {
                error = null
                focus.clearFocus()
                keyboard?.hide()
                // The field keeps the text: back from Search, it is still there to fix.
                onSearch(query.query)
            }
        }
    }
    SniffCard(padding = PaddingValues(18.dp)) {
        Text("Sniff a token before you ape in", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(4.dp))
        Text(
            "Paste an address or a pump.fun link, or type a ticker. Verdicts use CoinGecko on-chain data.",
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.muted,
        )
        if (clipboardOffer) {
            Spacer(Modifier.height(12.dp))
            ClipboardChip(onCheckClipboard, onDismissClipboard)
        }
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                error = null
            },
            modifier = Modifier.fillMaxWidth().testTag("addressField"),
            placeholder = { Text("Address, link or ticker", style = SniffType.mono) },
            textStyle = SniffType.mono.copy(color = MaterialTheme.colorScheme.onSurface),
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            trailingIcon = {
                Row {
                    IconButton(
                        onClick = { context.startActivity(Intent(context, QrScanActivity::class.java)) },
                        modifier = Modifier.testTag("qrButton"),
                    ) { Icon(SniffIcons.QrScan, contentDescription = "Scan a QR code", tint = MaterialTheme.colorScheme.primary) }
                    IconButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text.orEmpty()
                            if (pasted.isNotBlank()) {
                                text = pasted.trim()
                                submit(pasted)
                            } else {
                                error = "Your clipboard is empty."
                            }
                        },
                        modifier = Modifier.testTag("pasteButton"),
                    ) { Icon(SniffIcons.Paste, contentDescription = "Paste and check", tint = MaterialTheme.colorScheme.primary) }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = SniffTheme.colors.line),
        )
        Spacer(Modifier.height(8.dp))
        PrimaryButton("Sniff it", { submit() }, Modifier.fillMaxWidth().testTag("checkButton"), icon = SniffIcons.Search)
    }
}

/** One tap to check what was just copied in a chat. */
@Composable
private fun ClipboardChip(onCheck: () -> Unit, onDismiss: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onCheck,
        shape = CircleShape,
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().testTag("clipboardOffer"),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(SniffIcons.Paste, null, Modifier.size(16.dp), tint = accent)
            Spacer(Modifier.width(8.dp))
            Text(
                "Check the address in your clipboard",
                style = MaterialTheme.typography.labelLarge,
                color = accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp).testTag("clipboardDismiss")) {
                Icon(SniffIcons.Close, contentDescription = "Not now", Modifier.size(16.dp), tint = SniffTheme.colors.muted)
            }
        }
    }
}

/** "Chat alerts on · Telegram, X, Discord", or "Chat alerts off" with "Turn on". */
@Composable
private fun ChatAlertLine(status: ChatAlertStatus, onTurnOn: () -> Unit, onOpenSettings: () -> Unit) {
    val tint = if (status.on) SniffTheme.colors.noRedFlags else SniffTheme.colors.muted
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(
                onClickLabel = if (status.on) "Open settings" else ChatAlertStatus.TURN_ON,
                role = Role.Button,
                onClick = if (status.on) onOpenSettings else onTurnOn,
            )
            .padding(start = 4.dp, top = 2.dp, bottom = 2.dp)
            .testTag("chatAlertStatus"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(10.dp))
        Text(
            status.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (status.on) MaterialTheme.colorScheme.onSurface else SniffTheme.colors.muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 10.dp),
        )
        if (!status.on) {
            TextButton(onClick = onTurnOn, modifier = Modifier.testTag("turnOnAlerts")) { Text(ChatAlertStatus.TURN_ON) }
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, now: Instant, onClick: () -> Unit, onRemove: () -> Unit) {
    val dismiss = rememberSwipeToDismissBoxState()
    LaunchedEffect(dismiss.currentValue) {
        if (dismiss.currentValue != SwipeToDismissBoxValue.Settled) onRemove()
    }
    SwipeToDismissBox(
        state = dismiss,
        // Swiping is the only way to remove a row by touch; TalkBack offers it as an action.
        modifier = Modifier.semantics { customActions = listOf(CustomAccessibilityAction("Remove") { onRemove(); true }) },
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().clip(MaterialTheme.shapes.large).background(SniffTheme.colors.danger.copy(alpha = 0.18f)).padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Icon(SniffIcons.Delete, contentDescription = "Remove", tint = SniffTheme.colors.danger) }
        },
    ) {
        Surface(
            onClick = onClick,
            shape = MaterialTheme.shapes.large,
            color = SniffTheme.colors.raised,
            border = BorderStroke(1.dp, SniffTheme.colors.line),
        ) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                TokenAvatar(TokenLogos.get(entry.mint ?: entry.address), entry.symbol ?: "?", SniffTheme.colors.level(entry.level), size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            entry.symbol ?: Format.shortAddress(entry.address),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (entry.name != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(entry.name!!, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        }
                    }
                    // The verdict's headline outranks where and when it was caught.
                    Text(
                        entry.headline ?: "Tap to check",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SniffTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(sourceIcon(entry.source), null, Modifier.size(12.dp), tint = SniffTheme.colors.muted)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            sourceLabel(entry) + " · " + Format.ago(Instant.ofEpochMilli(entry.capturedAtEpochMs), now),
                            style = MaterialTheme.typography.bodySmall,
                            color = SniffTheme.colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (entry.level != null) LevelBadge(entry.level)
            }
        }
    }
}

private fun sourceIcon(source: CaptureSource): ImageVector = when (source) {
    CaptureSource.NOTIFICATION -> SniffIcons.Bell
    CaptureSource.SHARE_TEXT, CaptureSource.SHARE_IMAGE, CaptureSource.PROCESS_TEXT -> SniffIcons.Share
    CaptureSource.PASTE, CaptureSource.TILE -> SniffIcons.Paste
    CaptureSource.QR -> SniffIcons.QrScan
}

internal fun sourceLabel(entry: HistoryEntry): String = when (entry.source) {
    CaptureSource.NOTIFICATION -> when (val pkg = entry.sourcePackage) {
        null -> "Notification"
        LiveDemo.DEMO_PACKAGE -> LiveDemo.SOURCE_LABEL
        else -> KnownApps.label(pkg)
    }
    CaptureSource.SHARE_TEXT -> "Shared"
    CaptureSource.SHARE_IMAGE -> "Screenshot"
    CaptureSource.PASTE -> "Pasted"
    CaptureSource.PROCESS_TEXT -> "Selected text"
    CaptureSource.QR -> "QR code"
    CaptureSource.TILE -> "Clipboard"
}

@Composable
private fun EmptyState(showDemo: Boolean, risky: SampleToken?, onCheck: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SectionLabel("Ways to sniff · every check shows up here")
        Spacer(Modifier.height(8.dp))
        SniffCard {
            WayRow(SniffIcons.Paste, "Paste", "Drop an address or link in the box above, or type a ticker.")
            WayRow(SniffIcons.Share, "Share", "In Telegram or X, share a message or link to Sniff.")
            WayRow(SniffIcons.Bell, "Alerts", "Turn on chat alerts and Sniff checks addresses as they arrive.")
        }
        Spacer(Modifier.height(16.dp))
        SampleChips(showDemo, risky, onCheck)
    }
}

@Composable
private fun WayRow(icon: ImageVector, title: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        }
    }
}

/** Live tokens (one risky pick from "New on Solana" when known), plus the fixtures in debug builds. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SampleChips(showDemo: Boolean, risky: SampleToken?, onCheck: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        SectionLabel("Try one")
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SampleChip(SampleTokens.pinned, onCheck)
            risky?.let { SampleChip(it, onCheck) }
            SampleTokens.live.forEach { SampleChip(it, onCheck) }
            if (showDemo) SampleTokens.demo.forEach { SampleChip(it, onCheck) }
        }
    }
}

@Composable
private fun SampleChip(sample: SampleToken, onCheck: (String) -> Unit) {
    val color = sample.level?.let { SniffTheme.colors.level(it) } ?: MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = { onCheck(sample.address) },
        shape = CircleShape,
        color = SniffTheme.colors.raised,
        border = BorderStroke(1.dp, if (sample.level != null) color.copy(alpha = 0.5f) else SniffTheme.colors.line),
        modifier = Modifier.testTag("sample:${sample.label}"),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (sample.risky) {
                Icon(SniffIcons.Warning, null, Modifier.size(14.dp), tint = color)
                Spacer(Modifier.width(6.dp))
            } else if (sample.logoUrl != null) {
                TokenAvatar(sample.logoUrl, sample.label, color, size = 18.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(sample.label, style = MaterialTheme.typography.labelLarge, color = color)
        }
    }
}
