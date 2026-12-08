package app.sniff.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import app.sniff.data.ThemeMode

private val DarkScheme = darkColorScheme(
    primary = Palette.Mint,
    onPrimary = Palette.Ink,
    primaryContainer = Palette.Mint.copy(alpha = 0.16f),
    onPrimaryContainer = Palette.Mint,
    secondary = Palette.Muted,
    onSecondary = Palette.Ink,
    background = Palette.Ink,
    onBackground = Palette.Text,
    surface = Palette.Ink,
    onSurface = Palette.Text,
    surfaceVariant = Palette.InkHigh,
    onSurfaceVariant = Palette.Muted,
    surfaceContainerLowest = Palette.Ink,
    surfaceContainerLow = Palette.InkRaised,
    surfaceContainer = Palette.InkRaised,
    surfaceContainerHigh = Palette.InkHigh,
    surfaceContainerHighest = Palette.InkHigh,
    outline = Palette.Line,
    outlineVariant = Palette.Line,
    error = Palette.Red,
    onError = Palette.Ink,
    inverseSurface = Palette.Text,
    inverseOnSurface = Palette.Ink,
)

private val LightScheme = lightColorScheme(
    primary = Palette.MintDeep,
    onPrimary = Palette.PaperRaised,
    primaryContainer = Palette.MintDeep.copy(alpha = 0.12f),
    onPrimaryContainer = Palette.MintDeep,
    secondary = Palette.InkMuted,
    background = Palette.Paper,
    onBackground = Palette.InkText,
    surface = Palette.Paper,
    onSurface = Palette.InkText,
    surfaceVariant = Palette.PaperHigh,
    onSurfaceVariant = Palette.InkMuted,
    surfaceContainerLowest = Palette.PaperRaised,
    surfaceContainerLow = Palette.PaperRaised,
    surfaceContainer = Palette.PaperRaised,
    surfaceContainerHigh = Palette.PaperHigh,
    surfaceContainerHighest = Palette.PaperHigh,
    outline = Palette.PaperLine,
    outlineVariant = Palette.PaperLine,
    error = Palette.RedDeep,
)

private val SniffShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Resolves the stored [ThemeMode]; dark unless the user picked otherwise. */
@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

/** Sniff look: dark by default, brand colors, no dynamic color (verdict colors must stay stable). */
@Composable
fun SniffTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalSniffColors provides if (darkTheme) DarkSniffColors else LightSniffColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = Typography,
            shapes = SniffShapes,
            content = content,
        )
    }
}

/** Access point for [SniffColors], mirroring `MaterialTheme.colorScheme`. */
object SniffTheme {
    val colors: SniffColors
        @Composable @ReadOnlyComposable get() = LocalSniffColors.current
}
