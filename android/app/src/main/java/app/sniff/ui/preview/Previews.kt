package app.sniff.ui.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import app.sniff.core.model.LookalikeOf
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.components.TokenListRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.Settings
import app.sniff.core.model.Skr
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletSession
import app.sniff.data.Fixtures
import app.sniff.data.ThemeMode
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import app.sniff.ui.home.HomeContent
import app.sniff.ui.home.HomeUiState
import app.sniff.ui.onboarding.OnboardingContent
import app.sniff.ui.onboarding.OnboardingStep
import app.sniff.ui.onboarding.OnboardingUiState
import app.sniff.ui.settings.SettingsActions
import app.sniff.ui.settings.SettingsContent
import app.sniff.ui.settings.SettingsUiState
import app.sniff.ui.sheet.VerdictSheetContent
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.token.TokenScreenContent
import app.sniff.ui.token.TokenUiState
import app.sniff.ui.trade.BuyPanelContent
import app.sniff.ui.trade.BuyTarget
import app.sniff.ui.trade.BuyUiState
import app.sniff.ui.trade.PayAsset
import app.sniff.trade.SimulationStatus
import app.sniff.trade.SwapSide
import app.sniff.trade.TokenBalance
import app.sniff.trade.TxCheck
import app.sniff.ui.trade.TxStage
import app.sniff.ui.trade.VotePanelContent
import app.sniff.ui.trade.VoteStage
import app.sniff.ui.trade.VoteUiState
import java.time.Instant

// Previews for every screen on all four contract fixtures (danger, caution, no red flags, unknown).

/** The four contract fixtures. */
class VerdictFixtureProvider : PreviewParameterProvider<VerdictResponse> {
    override val values: Sequence<VerdictResponse> = Fixtures.all.asSequence()
}

class OnboardingStepProvider : PreviewParameterProvider<OnboardingStep> {
    override val values: Sequence<OnboardingStep> = OnboardingStep.entries.asSequence()
}

internal object PreviewData {
    val now: Instant = Instant.parse("2026-12-09T11:30:00Z")

    val wallet = WalletSession(
        address = "7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU",
        publicKey = ByteArray(32),
        label = "Seed Vault",
        supportsSignTransactions = true,
    )

    /** 1,520.5 SKR. */
    val skrHeld = TokenBalance(Skr.MINT, java.math.BigInteger.valueOf(1_520_500_000L), Skr.DECIMALS)

    fun quote(v: VerdictResponse) = SwapOrderResponse(
        requestId = "preview",
        transaction = "",
        lastValidBlockHeight = "0",
        inLamports = "50000000",
        outAmount = "236800000000",
        outAmountUi = when (v) {
            Fixtures.noRedFlags -> "467289.7"
            Fixtures.caution -> "2358.4"
            else -> "236800.12"
        },
        priceImpactPct = if (v == Fixtures.danger) "6.4" else "0.12",
        feeBps = 10,
        router = "metis",
    )

    val history: List<HistoryEntry> = Fixtures.all.mapIndexed { i, v ->
        HistoryEntry(
            address = v.mint,
            mint = v.mint,
            symbol = v.token.symbol.takeIf { it != "?" },
            name = v.token.name,
            level = v.verdict.level,
            headline = v.verdict.headline,
            source = listOf(CaptureSource.NOTIFICATION, CaptureSource.SHARE_TEXT, CaptureSource.PASTE, CaptureSource.SHARE_IMAGE)[i],
            sourcePackage = if (i == 0) "org.telegram.messenger" else null,
            capturedAtEpochMs = now.minusSeconds(60L * (3 + i * 47)).toEpochMilli(),
        )
    }
}

/** Full-screen previews: theme plus a background Surface for the content color, as in SniffRoot. */
@Composable
private fun Screen(dark: Boolean = true, content: @Composable () -> Unit) {
    SniffTheme(darkTheme = dark) {
        Surface(color = MaterialTheme.colorScheme.background, content = content)
    }
}

@Composable
private fun PreviewSurface(dark: Boolean = true, content: @Composable () -> Unit) {
    SniffTheme(darkTheme = dark) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { Box(Modifier.fillMaxWidth()) { content() } }
    }
}

// --- Verdict sheet ---

@Preview(name = "Sheet", widthDp = 400)
@Composable
private fun VerdictSheetPreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = PreviewSurface {
    VerdictSheetContent(v.mint, Load.Ready(v), {}, {}, {}, {}, {})
}

@Preview(name = "Sheet light", widthDp = 400)
@Composable
private fun VerdictSheetLightPreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = PreviewSurface(dark = false) {
    VerdictSheetContent(v.mint, Load.Ready(v), {}, {}, {}, {}, {})
}

@Preview(name = "Sheet loading", widthDp = 400)
@Composable
private fun VerdictSheetLoadingPreview() = PreviewSurface {
    VerdictSheetContent(Fixtures.danger.mint, Load.Loading, {}, {}, {}, {}, {})
}

@Preview(name = "Sheet offline", widthDp = 400)
@Composable
private fun VerdictSheetErrorPreview() = PreviewSurface {
    VerdictSheetContent(
        Fixtures.danger.mint,
        Load.Failed(UiError(UiError.Kind.OFFLINE, "Can't reach Sniff", "Check your connection and try again.")),
        {}, {}, {}, {}, {},
    )
}

/** v1.2: the full check found more than the quick one, and some checks couldn't run. */
private val upgradedDanger: VerdictResponse
    get() = Fixtures.danger.let { it.copy(verdict = it.verdict.copy(fastLevel = VerdictLevel.CAUTION, partial = true)) }

@Preview(name = "Sheet full check found more, partial", widthDp = 400)
@Composable
private fun VerdictSheetUpgradedPreview() = PreviewSurface {
    VerdictSheetContent(upgradedDanger.mint, Load.Ready(upgradedDanger), {}, {}, {}, {}, {})
}

@Preview(name = "Sheet narrow, large font", widthDp = 340, fontScale = 1.3f)
@Composable
private fun VerdictSheetNarrowPreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = PreviewSurface {
    VerdictSheetContent(v.mint, Load.Ready(v), {}, {}, {}, {}, {})
}

@Preview(name = "Search rows: look-alike, not the real one, not checked", widthDp = 400)
@Composable
private fun TokenListRowsPreview() = PreviewSurface {
    val wif = TokenListItem(
        mint = "WiFfakeMint1111111111111111111111111111111",
        name = "dogwifhat",
        symbol = "WIF",
        liquidityUsd = "8200",
        dex = "pumpswap",
        priceUsd = "0.0000412",
        priceChangeH24 = "312.5",
        level = VerdictLevel.DANGER,
        lookalikeOf = LookalikeOf("WIF", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"),
    )
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TokenListRow(wif, onClick = {})
        TokenListRow(wif.copy(mint = "WifSol1111", name = "Wif on Sol", liquidityUsd = "2400000", level = VerdictLevel.NO_RED_FLAGS), onClick = {})
        TokenListRow(wif.copy(mint = "other", symbol = "NEWT", name = "Newt", level = null, lookalikeOf = null), onClick = {})
    }
}

// --- Token screen ---

private fun tokenState(v: VerdictResponse) = TokenUiState(
    address = v.mint,
    verdict = Load.Ready(v),
    chart = Load.Ready(Fixtures.chart(v)),
    holders = Load.Ready(Fixtures.holders(v)),
    activity = Load.Ready(Fixtures.activity(v)),
)

@Preview(name = "Token", widthDp = 400, heightDp = 2400)
@Composable
private fun TokenScreenPreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = Screen {
    TokenScreenContent(tokenState(v), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

@Preview(name = "Token light", widthDp = 400, heightDp = 2400)
@Composable
private fun TokenScreenLightPreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = Screen(dark = false) {
    TokenScreenContent(tokenState(v), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

@Preview(name = "Token full check found more", widthDp = 400, heightDp = 1600)
@Composable
private fun TokenScreenUpgradedPreview() = Screen {
    TokenScreenContent(tokenState(upgradedDanger), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

@Preview(name = "Token narrow, large font", widthDp = 340, heightDp = 1600, fontScale = 1.3f)
@Composable
private fun TokenScreenNarrowPreview() = Screen {
    TokenScreenContent(tokenState(Fixtures.danger), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

@Preview(name = "Token loading details", widthDp = 400, heightDp = 1600)
@Composable
private fun TokenScreenLoadingPreview() = Screen {
    TokenScreenContent(TokenUiState(Fixtures.caution.mint, Load.Ready(Fixtures.caution), deepening = true), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

@Preview(name = "Token not found", widthDp = 400, heightDp = 700)
@Composable
private fun TokenScreenNotFoundPreview() = Screen {
    TokenScreenContent(
        TokenUiState(
            "So11111111111111111111111111111111111111112",
            Load.Failed(UiError(UiError.Kind.NOT_FOUND, "No token at this address", "CoinGecko knows no Solana token or pool at this address.", false)),
        ),
        {}, {}, {}, {}, {}, {},
    )
}

// --- Buy and vote ---

@Preview(name = "Buy", widthDp = 400)
@Composable
private fun BuyPreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = PreviewSurface {
    BuyPanelContent(
        BuyUiState(BuyTarget.of(v), preset = 50_000_000L, wallet = PreviewData.wallet, quote = Load.Ready(PreviewData.quote(v))),
        {}, {}, {}, {}, {}, {}, {}, {},
    )
}

@Preview(name = "Buy no wallet", widthDp = 400)
@Composable
private fun BuyNoWalletPreview() = PreviewSurface {
    BuyPanelContent(BuyUiState(BuyTarget.of(Fixtures.caution), preset = null, customText = "0.25"), {}, {}, {}, {}, {}, {}, {}, {})
}

@Preview(name = "Buy done", widthDp = 400)
@Composable
private fun BuyDonePreview() = PreviewSurface {
    BuyPanelContent(
        BuyUiState(
            BuyTarget.of(Fixtures.noRedFlags),
            wallet = PreviewData.wallet,
            stage = TxStage.Bought("5VERv8NMvzbJMEkV8xnrLkEaWRtSz9CosKDYjCJjBRnbJLgp8uirBgmQpjKhoR4tjF3ZpRzrFmBV6UjKdiSZkQUW", "467289.7"),
        ),
        {}, {}, {}, {}, {}, {}, {}, {},
    )
}

@Preview(name = "Buy not enough SOL", widthDp = 400)
@Composable
private fun BuyFailedPreview() = PreviewSurface {
    BuyPanelContent(
        BuyUiState(
            BuyTarget.of(Fixtures.danger),
            wallet = PreviewData.wallet,
            stage = TxStage.Failed(UiError(UiError.Kind.INSUFFICIENT_SOL, "Not enough SOL", "Your wallet needs this amount plus network fees.", false)),
        ),
        {}, {}, {}, {}, {}, {}, {}, {},
    )
}

@Preview(name = "Buy paying with SKR", widthDp = 400)
@Composable
private fun BuySkrPreview() = PreviewSurface {
    val v = Fixtures.noRedFlags
    BuyPanelContent(
        BuyUiState(
            BuyTarget.of(v),
            wallet = PreviewData.wallet,
            payWith = PayAsset.SKR,
            skr = PreviewData.skrHeld,
            skrPreset = 500L,
            quote = Load.Ready(PreviewData.quote(v).copy(inLamports = "0", inputMint = Skr.MINT, inAmount = "500000000")),
            check = TxCheck(
                side = SwapSide.BUY,
                feePayerIsWallet = true,
                walletSlot = 0,
                requiredSignatures = 1,
                routers = listOf("Jupiter"),
                simulation = SimulationStatus.VERIFIED,
                minOutVerified = true,
                payMint = Skr.MINT,
            ),
        ),
        {}, {}, {}, {}, {}, {}, {}, {},
    )
}

@Preview(name = "Buy SKR custom over balance", widthDp = 400)
@Composable
private fun BuySkrCustomPreview() = PreviewSurface {
    BuyPanelContent(
        BuyUiState(
            BuyTarget.of(Fixtures.caution),
            wallet = PreviewData.wallet,
            payWith = PayAsset.SKR,
            skr = PreviewData.skrHeld,
            skrPreset = null,
            skrCustomText = "2500",
        ),
        {}, {}, {}, {}, {}, {}, {}, {},
    )
}

@Preview(name = "Buy, wallet holds no SKR", widthDp = 400)
@Composable
private fun BuyNoSkrPreview() = PreviewSurface {
    val v = Fixtures.noRedFlags
    BuyPanelContent(
        BuyUiState(BuyTarget.of(v), preset = 50_000_000L, wallet = PreviewData.wallet, quote = Load.Ready(PreviewData.quote(v))),
        {}, {}, {}, {}, {}, {}, {}, {},
    )
}

@Preview(name = "Vote, Seeker verified wallet", widthDp = 400)
@Composable
private fun VoteSeekerPreview() = PreviewSurface {
    val v = Fixtures.danger
    VotePanelContent(
        VoteUiState(v.mint, v.token.symbol, v.community, choice = Vote.SCAM, wallet = PreviewData.wallet, seekerVerified = true),
        {}, {}, {}, {}, {}, {},
    )
}

@Preview(name = "Vote", widthDp = 400)
@Composable
private fun VotePreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = PreviewSurface {
    VotePanelContent(VoteUiState(v.mint, v.token.symbol, v.community, choice = Vote.SCAM, wallet = PreviewData.wallet), {}, {}, {}, {}, {}, {})
}

@Preview(name = "Vote counted", widthDp = 400)
@Composable
private fun VoteCountedPreview() = PreviewSurface {
    val c = Fixtures.danger.community.let { it.copy(scam = it.scam + 1, verifiedScam = it.verifiedScam + 1) }
    VotePanelContent(
        VoteUiState(Fixtures.danger.mint, "MFROG", c, Vote.SCAM, PreviewData.wallet, VoteStage.Counted(c, verified = true)),
        {}, {}, {}, {}, {}, {},
    )
}

// --- Home, onboarding, settings ---

@Preview(name = "Home", widthDp = 400, heightDp = 900)
@Composable
private fun HomePreview() = Screen {
    HomeContent(HomeUiState(PreviewData.history, online = true, wallet = PreviewData.wallet), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

@Preview(name = "Home light", widthDp = 400, heightDp = 900)
@Composable
private fun HomeLightPreview() = Screen(dark = false) {
    HomeContent(HomeUiState(PreviewData.history, online = true, wallet = PreviewData.wallet), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

@Preview(name = "Home empty offline", widthDp = 400, heightDp = 900)
@Composable
private fun HomeEmptyPreview() = Screen {
    HomeContent(HomeUiState(emptyList(), online = false, wallet = null, showDemo = true), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

/** One history row per fixture level. */
@Preview(name = "Home entry", widthDp = 400, heightDp = 360)
@Composable
private fun HomeEntryPreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = Screen {
    HomeContent(HomeUiState(PreviewData.history.filter { it.mint == v.mint }, wallet = null), {}, {}, {}, {}, {}, {}, now = PreviewData.now)
}

@Preview(name = "Onboarding", widthDp = 400, heightDp = 860)
@Composable
private fun OnboardingPreview(@PreviewParameter(OnboardingStepProvider::class) step: OnboardingStep) = Screen {
    OnboardingContent(OnboardingUiState(step), {}, {}, {}, {}, {})
}

@Preview(name = "Settings", widthDp = 400, heightDp = 1900)
@Composable
private fun SettingsPreview() = Screen {
    SettingsContent(
        SettingsUiState(Settings(onboardingDone = true), ThemeMode.DARK, PreviewData.wallet, listenerEnabled = true, canPostNotifications = false, apiBaseUrl = "http://10.0.2.2:8787", versionName = "0.1.0"),
        SettingsActions({}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {}),
    )
}
