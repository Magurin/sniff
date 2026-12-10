package app.sniff.ui.wallet

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.sniff.appContainer
import app.sniff.core.model.Attribution
import app.sniff.core.model.GenesisStatus
import app.sniff.core.model.SeekerStatusResponse
import app.sniff.core.model.SkrBalance
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.WalletToken
import app.sniff.core.model.WalletTokensResponse
import app.sniff.data.Fixtures
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.Format
import app.sniff.ui.components.LevelBadge
import app.sniff.ui.components.Pill
import app.sniff.ui.components.Load
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SecondaryButton
import app.sniff.ui.components.SeekerVerifiedMark
import app.sniff.ui.components.SkeletonBlock
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.Spinner
import app.sniff.ui.components.TokenAvatar
import app.sniff.ui.components.UiError
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import app.sniff.ui.watch.WatchIcons
import app.sniff.watch.WatchAddMessages
import app.sniff.wallet.WalletUiState
import app.sniff.wallet.WalletViewModel
import com.solanamobile.seekerconnect.compose.SeekerConnectButton
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Callbacks of [WalletContent]. */
class WalletActions(
    val onBack: () -> Unit = {},
    val onConnect: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onOpenToken: (String) -> Unit = {},
    val onWatchRisky: () -> Unit = {},
    /** Empty wallet: back to the trending list, the next place to find a token. */
    val onBrowseTrending: () -> Unit = {},
)

/**
 * Route entry: the connected wallet's tokens, risky ones first, each with a Sniff verdict level.
 *
 * @param onBrowseTrending the empty state's next step
 */
@Composable
fun WalletScreen(onBack: () -> Unit, onOpenToken: (String) -> Unit, onBrowseTrending: () -> Unit = {}) {
    val container = LocalContext.current.appContainer
    val walletVm: WalletViewModel = viewModel(factory = WalletViewModel.factory(container))
    val holdingsVm: WalletHoldingsViewModel = viewModel {
        WalletHoldingsViewModel(container.api, container.wallet.session, container.watchlist, container.seeker)
    }
    val wallet by walletVm.state.collectAsStateWithLifecycle()
    val holdings by holdingsVm.state.collectAsStateWithLifecycle()
    val watchedFlow = remember(container) { container.watchlist.items.map { list -> list.mapTo(HashSet()) { it.mint } } }
    val watched by watchedFlow.collectAsStateWithLifecycle(initialValue = emptySet())
    val host = LocalActivity.current as? ComponentActivity
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    WalletContent(
        wallet = wallet,
        holdings = holdings,
        watched = watched,
        snackbar = snackbar,
        actions = WalletActions(
            onBack = onBack,
            onConnect = { host?.let(walletVm::connect) },
            onRefresh = holdingsVm::refresh,
            onOpenToken = onOpenToken,
            onBrowseTrending = onBrowseTrending,
            onWatchRisky = {
                scope.launch {
                    snackbar.showSnackbar(WatchAddMessages.all(holdingsVm.watchRisky()))
                }
            },
        ),
    )
}

@Composable
fun WalletContent(
    wallet: WalletUiState,
    holdings: HoldingsState,
    watched: Set<String>,
    actions: WalletActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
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
                Text("My wallet", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).semantics { heading() })
                if (wallet.connected) {
                    if (holdings.refreshing) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Spinner(Modifier.size(20.dp)) }
                    } else {
                        IconButton(onClick = actions.onRefresh) { Icon(SniffIcons.Refresh, contentDescription = "Refresh") }
                    }
                }
            }
            when {
                wallet.restoring -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(28.dp)) }
                !wallet.connected -> ConnectPrompt(wallet, actions.onConnect)
                else -> Holdings(wallet, holdings, watched, actions)
            }
        }
    }
}

@Composable
private fun ConnectPrompt(wallet: WalletUiState, onConnect: () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding()) {
        SniffCard {
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(SniffIcons.Wallet, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.height(14.dp))
            Text("Check what you hold", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "Connect your wallet to see every token in it with a Sniff verdict from CoinGecko onchain data, " +
                    "risky ones first. Sniff reads only your public address and never sees your keys.",
                style = MaterialTheme.typography.bodyMedium,
                color = SniffTheme.colors.muted,
            )
            Spacer(Modifier.height(16.dp))
            if (wallet.busy) {
                Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.Center) { Spinner(Modifier.size(24.dp)) }
            } else {
                SeekerConnectButton(onClick = onConnect, modifier = Modifier.fillMaxWidth().testTag("walletConnect"))
            }
            wallet.error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.danger)
            }
        }
        Spacer(Modifier.height(20.dp))
        AddressExplainer()
    }
}

/** What happens to the address once connected, in three lines, so the empty screen answers "why connect?". */
@Composable
private fun AddressExplainer() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("walletExplainer")) {
        Text(
            "What Sniff does with your address",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        WalletExplainerLines.forEach { (icon, text) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                Icon(icon, null, Modifier.padding(top = 2.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
            }
        }
    }
}

private val WalletExplainerLines = listOf(
    SniffIcons.Search to "Looks up the tokens at your public address on Solana and prices them with CoinGecko.",
    SniffIcons.Warning to "Gives each one a verdict, risky ones first. Watch them and Sniff tells you when one gets worse.",
    SniffIcons.Lock to "Never asks for your keys or seed phrase. Votes and buys open your wallet app to sign.",
)

@Composable
private fun Holdings(wallet: WalletUiState, holdings: HoldingsState, watched: Set<String>, actions: WalletActions) {
    val items = holdings.items
    LazyColumn(
        Modifier.fillMaxSize().testTag("walletList"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item("header") { Header(wallet, holdings, watched, actions.onWatchRisky) }
        when (val tokens = holdings.tokens) {
            Load.Loading -> items(4, key = { "skeleton$it" }) { SkeletonBlock(Modifier.fillMaxWidth().height(72.dp), MaterialTheme.shapes.large) }
            is Load.Failed -> item("error") { ErrorPanel(tokens.error, actions.onRefresh) }
            is Load.Ready -> {
                if (items.isEmpty()) {
                    item("empty") {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ErrorPanel(
                                UiError(UiError.Kind.NOT_FOUND, "No tokens to show", "This wallet holds no priced tokens. Dust under $0.01 is hidden.", retryable = false),
                                onRetry = null,
                            )
                            Text(
                                "Check a token before you buy it: start from what's trending, or paste an address on Home.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = SniffTheme.colors.muted,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                            Spacer(Modifier.height(14.dp))
                            PrimaryButton(
                                "Browse trending",
                                actions.onBrowseTrending,
                                Modifier.fillMaxWidth().testTag("walletBrowseTrending"),
                                icon = SniffIcons.TrendingUp,
                            )
                        }
                    }
                } else {
                    items(items, key = { it.mint }) { token ->
                        TokenRow(token, token.mint in watched) { actions.onOpenToken(token.mint) }
                    }
                    if (tokens.value.truncated) {
                        item("truncated") {
                            Text(
                                "Showing the ${items.size} largest holdings.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SniffTheme.colors.muted,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                item("attribution") {
                    Box(Modifier.fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                        CoinGeckoAttribution(tokens.value.attribution)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(wallet: WalletUiState, holdings: HoldingsState, watched: Set<String>, onWatchRisky: () -> Unit) {
    val address = wallet.address.orEmpty()
    val items = holdings.items
    val risky = WalletHoldings.risky(items)
    SniffCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(SniffIcons.Wallet, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    holdings.displayName ?: Format.shortAddress(address),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("walletName"),
                )
                Text(Format.shortAddress(address, 6, 6), style = SniffType.mono, color = SniffTheme.colors.muted)
            }
        }
        SeekerSection(holdings)
        val response = holdings.tokens.valueOrNull
        if (response != null) {
            Spacer(Modifier.height(16.dp))
            Text("Total value", style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
            Text(
                Format.usdCompact(WalletHoldings.totalUsd(response.items)),
                style = MaterialTheme.typography.headlineMedium.merge(SniffType.numeric),
            )
            Text(
                buildString {
                    append(if (items.size == 1) "1 token" else "${items.size} tokens")
                    if (risky.isNotEmpty()) append(" · ${risky.size} risky")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (risky.isNotEmpty()) SniffTheme.colors.caution else SniffTheme.colors.muted,
            )
            if (risky.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                val allWatched = risky.all { it.mint in watched }
                if (allWatched) {
                    SecondaryButton("Risky tokens are on your watchlist", {}, Modifier.fillMaxWidth(), enabled = false, icon = WatchIcons.Bell)
                } else {
                    PrimaryButton("Watch all risky (${risky.size})", onWatchRisky, Modifier.fillMaxWidth().testTag("watchRisky"), icon = WatchIcons.BellOutline)
                }
            }
        }
    }
}

/**
 * v1.3 Seeker status under the wallet name: a "Seeker verified" badge for Genesis Token holders
 * (tap: what it unlocks) and the SKR balance. Nothing at all when the backend has no Seeker status.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekerSection(holdings: HoldingsState) {
    val status = holdings.seeker ?: return
    var explain by rememberSaveable { mutableStateOf(false) }
    if (status.genesis.holder) {
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .clip(CircleShape)
                .clickable(onClickLabel = "What Seeker verified unlocks", role = Role.Button) { explain = true }
                .testTag("seekerVerified"),
        ) { SeekerVerifiedMark() }
    }
    status.skr?.let { skr ->
        Spacer(Modifier.height(12.dp))
        SkrRow(skr, holdings.skrLogoUrl)
    }
    if (explain) {
        ModalBottomSheet(onDismissRequest = { explain = false }) {
            SeekerPerksText(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp))
        }
    }
}

/** The one-line explanation of the Genesis perks. */
@Composable
internal fun SeekerPerksText(modifier: Modifier = Modifier) {
    Column(modifier.testTag("seekerPerks")) {
        SeekerVerifiedMark()
        Spacer(Modifier.height(12.dp))
        Text(
            SEEKER_PERKS_LINE,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

internal const val SEEKER_PERKS_LINE =
    "This wallet holds a Seeker Genesis Token: your scam/legit votes count as Seeker-verified, " +
        "and your watchlist is re-checked every 30 minutes instead of 60."

/** SKR held: logo, amount, USD value (CoinGecko). */
@Composable
private fun SkrRow(skr: SkrBalance, logoUrl: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("skrBalance"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TokenAvatar(logoUrl, "SKR", MaterialTheme.colorScheme.primary, size = 28.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("SKR", style = MaterialTheme.typography.titleSmall)
            Text(
                Format.amountCompact(skr.amountUi) + " SKR",
                style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric),
                color = SniffTheme.colors.muted,
            )
        }
        Text(Format.usdCompact(skr.valueUsd), style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric))
    }
}

@Composable
private fun TokenRow(token: WalletToken, watched: Boolean, onClick: () -> Unit) {
    val levelColor = SniffTheme.colors.level(token.level)
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = SniffTheme.colors.raised,
        border = BorderStroke(1.dp, if (WalletHoldings.isRisky(token.level)) levelColor.copy(alpha = 0.45f) else SniffTheme.colors.line),
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            TokenAvatar(token.imageUrl, token.symbol, levelColor, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(token.symbol.ifBlank { Format.shortAddress(token.mint) }, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    if (watched) {
                        Spacer(Modifier.width(6.dp))
                        Icon(WatchIcons.Bell, contentDescription = "Watched", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(
                    Format.amountCompact(token.amountUi) + " " + token.symbol,
                    style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric),
                    color = SniffTheme.colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Why a holding is risky, in the verdict's own words.
                val headline = token.headline?.trim()?.takeIf { it.isNotEmpty() && WalletHoldings.isRisky(token.level) }
                if (headline != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        headline,
                        style = MaterialTheme.typography.bodySmall,
                        color = levelColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("walletHeadline"),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(Format.usdCompact(token.valueUsd), style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric))
                Spacer(Modifier.height(4.dp))
                if (token.level != null) LevelBadge(token.level) else Pill("Not checked", SniffTheme.colors.muted)
            }
        }
    }
}

// --- Previews ---

internal object WalletPreviewData {
    private fun item(v: VerdictResponse, amount: String, value: String?) = WalletToken(
        mint = v.mint,
        name = v.token.name,
        symbol = v.token.symbol,
        imageUrl = v.token.imageUrl,
        priceUsd = v.market.priceUsd,
        level = v.verdict.level,
        headline = v.verdict.headline,
        amountUi = amount,
        amountRaw = "0",
        decimals = v.token.decimals,
        valueUsd = value,
    )

    val response = WalletTokensResponse(
        wallet = "7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU",
        items = listOf(
            item(Fixtures.noRedFlags, "12500000", "301.25"),
            item(Fixtures.caution, "2358.4", "41.2"),
            item(Fixtures.danger, "236800.12", "5.4"),
            item(Fixtures.unknown, "1000", null).copy(level = null, symbol = "NEWT", name = "Newt"),
        ),
        attribution = Attribution("Data provided by CoinGecko", "https://www.coingecko.com"),
    )

    /** A Genesis holder with SKR and a `.skr` name (only in the Seeker status). */
    val seekerHolder = SeekerStatusResponse(
        wallet = response.wallet,
        genesis = GenesisStatus(holder = true, mint = "GenesisMint111111111111111111111111111111111"),
        skr = SkrBalance(amountUi = "1520.5", amountRaw = "1520500000", valueUsd = "38.4"),
        skrName = "sniffer.skr",
        attribution = response.attribution,
    )

    val wallet = WalletUiState(
        restoring = false,
        session = app.sniff.core.model.WalletSession(
            address = response.wallet,
            publicKey = ByteArray(32),
            label = "Seed Vault",
            supportsSignTransactions = true,
        ),
    )
}

@Preview(name = "Wallet", widthDp = 400, heightDp = 900)
@Composable
private fun WalletPreview() = SniffTheme(darkTheme = true) {
    WalletContent(
        WalletPreviewData.wallet,
        HoldingsState(WalletPreviewData.response.wallet, skrName = "sniffer.skr", tokens = Load.Ready(WalletPreviewData.response)),
        watched = setOf(Fixtures.danger.mint),
        actions = WalletActions(),
    )
}

@Preview(name = "Wallet Seeker verified", widthDp = 400, heightDp = 900)
@Composable
private fun WalletSeekerPreview() = SniffTheme(darkTheme = true) {
    WalletContent(
        WalletPreviewData.wallet,
        HoldingsState(
            WalletPreviewData.response.wallet,
            tokens = Load.Ready(WalletPreviewData.response),
            seeker = WalletPreviewData.seekerHolder,
        ),
        watched = setOf(Fixtures.danger.mint),
        actions = WalletActions(),
    )
}

@Preview(name = "Wallet SKR, not a Genesis holder", widthDp = 400, heightDp = 500)
@Composable
private fun WalletSkrOnlyPreview() = SniffTheme(darkTheme = false) {
    WalletContent(
        WalletPreviewData.wallet,
        HoldingsState(
            WalletPreviewData.response.wallet,
            tokens = Load.Ready(WalletPreviewData.response),
            seeker = WalletPreviewData.seekerHolder.copy(genesis = GenesisStatus(holder = false), skrName = null),
        ),
        watched = emptySet(),
        actions = WalletActions(),
    )
}

@Preview(name = "Seeker perks sheet", widthDp = 400)
@Composable
private fun SeekerPerksPreview() = SniffTheme(darkTheme = true) {
    Surface { SeekerPerksText(Modifier.padding(24.dp)) }
}

@Preview(name = "Wallet light, no name", widthDp = 400, heightDp = 900)
@Composable
private fun WalletLightPreview() = SniffTheme(darkTheme = false) {
    WalletContent(
        WalletPreviewData.wallet,
        HoldingsState(WalletPreviewData.response.wallet, tokens = Load.Ready(WalletPreviewData.response)),
        watched = setOf(Fixtures.danger.mint, Fixtures.caution.mint),
        actions = WalletActions(),
    )
}

@Preview(name = "Wallet loading", widthDp = 400, heightDp = 700)
@Composable
private fun WalletLoadingPreview() = SniffTheme(darkTheme = true) {
    WalletContent(WalletPreviewData.wallet, HoldingsState(WalletPreviewData.response.wallet), emptySet(), WalletActions())
}

@Preview(name = "Wallet error", widthDp = 400, heightDp = 700)
@Composable
private fun WalletErrorPreview() = SniffTheme(darkTheme = true) {
    WalletContent(
        WalletPreviewData.wallet,
        HoldingsState(
            WalletPreviewData.response.wallet,
            tokens = Load.Failed(UiError(UiError.Kind.NOT_READY, "Wallet view isn't available yet", "Sniff's server can't list wallet tokens right now. Try again later.")),
        ),
        emptySet(),
        WalletActions(),
    )
}

@Preview(name = "Wallet not connected", widthDp = 400, heightDp = 700)
@Composable
private fun WalletConnectPreview() = SniffTheme(darkTheme = true) {
    WalletContent(WalletUiState(restoring = false), HoldingsState(), emptySet(), WalletActions())
}
