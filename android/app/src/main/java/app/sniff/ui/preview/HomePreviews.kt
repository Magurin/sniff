package app.sniff.ui.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import app.sniff.core.model.Attribution
import app.sniff.core.model.DiscoverList
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.TokenListResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.data.Fixtures
import app.sniff.ui.components.Load
import app.sniff.ui.components.SignalRow
import app.sniff.ui.home.DemoOutcome
import app.sniff.ui.home.DemoStep
import app.sniff.ui.home.DemoUiState
import app.sniff.ui.home.DiscoverUiState
import app.sniff.ui.home.HomeContent
import app.sniff.ui.home.HomeUiState
import app.sniff.ui.home.LiveDemo
import app.sniff.ui.search.SearchContent
import app.sniff.ui.search.SearchUiState
import app.sniff.ui.theme.SniffTheme

// v1.1 home previews (discover, live demo), search, and the signal "why" line. Kept apart from
// Previews.kt so parallel streams do not collide there.

internal object ListPreviewData {
    private val attribution = Attribution("Data provided by CoinGecko", "https://www.coingecko.com")

    val trending = TokenListResponse(
        list = DiscoverList.TRENDING,
        items = listOf(
            TokenListItem("EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm", "dogwifhat", "WIF", priceUsd = "1.92", priceChangeH24 = "6.4", liquidityUsd = "18400000", dex = "raydium", level = VerdictLevel.NO_RED_FLAGS),
            TokenListItem("DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263", "Bonk", "BONK", priceUsd = "0.0000214", priceChangeH24 = "-2.1", liquidityUsd = "9100000", dex = "orca", level = VerdictLevel.NO_RED_FLAGS),
            TokenListItem(Fixtures.caution.mint, Fixtures.caution.token.name, Fixtures.caution.token.symbol, priceUsd = "0.00318", priceChangeH24 = "41.7", liquidityUsd = "41200", dex = "pump-amm", level = VerdictLevel.CAUTION),
            TokenListItem(Fixtures.danger.mint, Fixtures.danger.token.name, Fixtures.danger.token.symbol, priceUsd = "0.0000412", priceChangeH24 = "-63.0", liquidityUsd = "6150", dex = "pump-amm", level = VerdictLevel.DANGER),
            TokenListItem("7GCihgDB8fe6KNjn2MYtkzZcRjQy3t9GHdC8uHYmW2hr", "Popcat", "POPCAT", priceUsd = "0.41", priceChangeH24 = "0", liquidityUsd = "3300000", dex = "raydium"),
        ),
        attribution = attribution,
    )

    val discover = DiscoverUiState(lists = mapOf(DiscoverList.TRENDING to Load.Ready(trending)))

    val demoMessage = LiveDemo.messageFor(LiveDemo.WIF)
}

@Composable
private fun HomeScreenPreview(dark: Boolean = true, content: @Composable () -> Unit) {
    SniffTheme(darkTheme = dark) { Surface(color = MaterialTheme.colorScheme.background, content = content) }
}

@Preview(name = "Home with discover", widthDp = 400, heightDp = 1500)
@Composable
private fun HomeDiscoverPreview() = HomeScreenPreview {
    HomeContent(
        HomeUiState(PreviewData.history, online = true, wallet = PreviewData.wallet, discover = ListPreviewData.discover),
        {}, {}, {}, {}, {}, {}, now = PreviewData.now,
    )
}

@Preview(name = "Home first run", widthDp = 400, heightDp = 1500)
@Composable
private fun HomeFirstRunPreview() = HomeScreenPreview {
    HomeContent(
        HomeUiState(emptyList(), wallet = null, discover = DiscoverUiState(lists = mapOf(DiscoverList.TRENDING to Load.Loading))),
        {}, {}, {}, {}, {}, {}, now = PreviewData.now,
    )
}

@Preview(name = "Home demo running", widthDp = 400, heightDp = 900)
@Composable
private fun HomeDemoRunningPreview() = HomeScreenPreview {
    HomeContent(
        HomeUiState(PreviewData.history, wallet = PreviewData.wallet, demo = DemoUiState.Running(LiveDemo.WIF, ListPreviewData.demoMessage, DemoStep.CHECKING)),
        {}, {}, {}, {}, {}, {}, now = PreviewData.now,
    )
}

@Preview(name = "Home demo done", widthDp = 400, heightDp = 900)
@Composable
private fun HomeDemoDonePreview(@PreviewParameter(VerdictFixtureProvider::class) v: VerdictResponse) = HomeScreenPreview {
    HomeContent(
        HomeUiState(
            emptyList(),
            wallet = null,
            demo = DemoUiState.Done(LiveDemo.WIF, ListPreviewData.demoMessage, DemoOutcome.Alerted(v), notified = v != Fixtures.unknown),
        ),
        {}, {}, {}, {}, {}, {}, now = PreviewData.now,
    )
}

@Preview(name = "Search results", widthDp = 400, heightDp = 900)
@Composable
private fun SearchResultsPreview() = HomeScreenPreview {
    SearchContent(SearchUiState("bo", results = Load.Ready(ListPreviewData.trending)), {}, {}, {}, {}, autoFocus = false)
}

@Preview(name = "Search address", widthDp = 400, heightDp = 700)
@Composable
private fun SearchAddressPreview() = HomeScreenPreview {
    val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    SearchContent(
        SearchUiState("https://pump.fun/coin/$bonk", address = bonk, results = Load.Ready(ListPreviewData.trending.copy(items = ListPreviewData.trending.items.take(1)))),
        {}, {}, {}, {}, autoFocus = false,
    )
}

@Preview(name = "Search loading", widthDp = 400, heightDp = 600)
@Composable
private fun SearchLoadingPreview() = HomeScreenPreview {
    SearchContent(SearchUiState("pepe", results = Load.Loading, loading = true), {}, {}, {}, {}, autoFocus = false)
}

@Preview(name = "Search hint light", widthDp = 400, heightDp = 600)
@Composable
private fun SearchHintPreview() = HomeScreenPreview(dark = false) {
    SearchContent(SearchUiState(), {}, {}, {}, {}, autoFocus = false)
}

@Preview(name = "Signal with why", widthDp = 400)
@Composable
private fun SignalWhyPreview() = SniffTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        val s = Fixtures.danger.signals.first().copy(why = "Whoever holds the mint authority can print new tokens and dilute every holder.")
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                SignalRow(s, expanded = false)
                SignalRow(s, expanded = true)
            }
        }
    }
}
