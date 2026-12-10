package app.sniff.ui.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.VerdictLevel
import app.sniff.data.Fixtures
import app.sniff.ui.preview.ListPreviewData
import app.sniff.ui.theme.SniffTheme
import java.time.Instant

// Previews of the v0.3 home states: risky demo, chat-alert status, clipboard offer, QR history.

private val previewNow: Instant = Instant.parse("2026-12-10T12:00:00Z")

private val riskyToken = DemoToken(Fixtures.danger.token.symbol, Fixtures.danger.mint)

private val qrEntry = HistoryEntry(
    address = Fixtures.caution.mint,
    mint = Fixtures.caution.mint,
    symbol = Fixtures.caution.token.symbol,
    name = Fixtures.caution.token.name,
    level = VerdictLevel.CAUTION,
    headline = Fixtures.caution.verdict.headline,
    source = CaptureSource.QR,
    capturedAtEpochMs = previewNow.toEpochMilli() - 5 * 60_000,
)

private val alertsOn = ChatAlertStatus.of(true, true, true, listOf("Telegram", "Telegram X", "X", "Discord", "WhatsApp"))
private val alertsOff = ChatAlertStatus.of(false, true, true, listOf("Telegram"))

@Composable
private fun PreviewScreen(content: @Composable () -> Unit) = SniffTheme {
    Surface(color = MaterialTheme.colorScheme.background, content = content)
}

@Preview(name = "Home: alerts off, clipboard offer, risky chip", widthDp = 400, heightDp = 1300)
@Composable
private fun HomeFirstRunOfferPreview() = PreviewScreen {
    HomeContent(
        HomeUiState(
            chatAlerts = alertsOff,
            clipboardOffer = true,
            riskySample = SampleToken(riskyToken.symbol, riskyToken.mint, VerdictLevel.DANGER, risky = true),
        ),
        {}, {}, {}, {}, {}, {}, now = previewNow,
    )
}

@Preview(name = "Home: alerts on, QR entry", widthDp = 400, heightDp = 700)
@Composable
private fun HomeAlertsOnPreview() = PreviewScreen {
    HomeContent(HomeUiState(history = listOf(qrEntry), chatAlerts = alertsOn), {}, {}, {}, {}, {}, {}, now = previewNow)
}

@Preview(name = "Home: demo preparing", widthDp = 400, heightDp = 700)
@Composable
private fun HomeDemoPreparingPreview() = PreviewScreen {
    HomeContent(HomeUiState(demo = DemoUiState.Preparing, chatAlerts = alertsOn), {}, {}, {}, {}, {}, {}, now = previewNow)
}

@Preview(name = "Home: demo caught a risky token", widthDp = 400, heightDp = 1000)
@Composable
private fun HomeDemoRiskyPreview() = PreviewScreen {
    HomeContent(
        HomeUiState(
            chatAlerts = alertsOn,
            demo = DemoUiState.Done(riskyToken, LiveDemo.messageFor(riskyToken), DemoOutcome.Alerted(Fixtures.danger), notified = true),
        ),
        {}, {}, {}, {}, {}, {}, now = previewNow,
    )
}

// Large font and narrow screens: shortcuts and demo buttons stack, chips wrap, nothing clips.

@Preview(name = "Home: font 1.5, history and discover", widthDp = 360, heightDp = 2600, fontScale = 1.5f)
@Composable
private fun HomeLargeFontPreview() = PreviewScreen {
    HomeContent(
        HomeUiState(
            history = listOf(qrEntry),
            chatAlerts = alertsOn,
            clipboardOffer = true,
            discover = ListPreviewData.discover,
            riskySample = SampleToken(riskyToken.symbol, riskyToken.mint, VerdictLevel.DANGER, risky = true),
        ),
        {}, {}, {}, {}, {}, {}, now = previewNow,
    )
}

@Preview(name = "Home: font 1.5, demo caught a risky token", widthDp = 360, heightDp = 1800, fontScale = 1.5f)
@Composable
private fun HomeLargeFontDemoPreview() = PreviewScreen {
    HomeContent(
        HomeUiState(
            chatAlerts = alertsOff,
            demo = DemoUiState.Done(riskyToken, LiveDemo.messageFor(riskyToken), DemoOutcome.Alerted(Fixtures.danger), notified = true),
        ),
        {}, {}, {}, {}, {}, {}, now = previewNow,
    )
}

@Preview(name = "Home light: narrow, font 1.3", widthDp = 320, heightDp = 1800, fontScale = 1.3f)
@Composable
private fun HomeNarrowLightPreview() = SniffTheme(darkTheme = false) {
    Surface(color = MaterialTheme.colorScheme.background) {
        HomeContent(
            HomeUiState(history = listOf(qrEntry), chatAlerts = alertsOff, discover = ListPreviewData.discover),
            {}, {}, {}, {}, {}, {}, now = previewNow,
        )
    }
}
