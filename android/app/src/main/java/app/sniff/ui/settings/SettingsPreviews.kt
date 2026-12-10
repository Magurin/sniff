package app.sniff.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.sniff.core.model.Settings
import app.sniff.data.ThemeMode
import app.sniff.ui.preview.PreviewData
import app.sniff.ui.theme.SniffTheme

// Large-font and narrow-screen checks of Settings: toggle rows, access rows, the theme selector.

private val previewActions = SettingsActions({}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {})

@Composable
private fun SettingsPreviewScreen(dark: Boolean, state: SettingsUiState) = SniffTheme(darkTheme = dark) {
    Surface(color = MaterialTheme.colorScheme.background) { SettingsContent(state, previewActions) }
}

@Preview(name = "Settings, font 1.5", widthDp = 360, heightDp = 2200, fontScale = 1.5f)
@Composable
private fun SettingsLargeFontPreview() = SettingsPreviewScreen(
    dark = true,
    state = SettingsUiState(
        Settings(onboardingDone = true),
        ThemeMode.DARK,
        PreviewData.wallet,
        listenerEnabled = false,
        canPostNotifications = false,
        versionName = "0.3.0",
    ),
)

@Preview(name = "Settings light, narrow, font 1.3", widthDp = 320, heightDp = 1900, fontScale = 1.3f)
@Composable
private fun SettingsNarrowLightPreview() = SettingsPreviewScreen(
    dark = false,
    state = SettingsUiState(
        Settings(onboardingDone = true),
        ThemeMode.LIGHT,
        wallet = null,
        listenerEnabled = true,
        canPostNotifications = true,
        versionName = "0.3.0",
    ),
)
