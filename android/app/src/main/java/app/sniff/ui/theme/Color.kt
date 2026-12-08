package app.sniff.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.sniff.core.model.Severity
import app.sniff.core.model.VerdictLevel

// Brand palette, shared with docs/style.css and the launcher icon.
internal object Palette {
    val Ink = Color(0xFF0B0F14)
    val InkRaised = Color(0xFF131A22)
    val InkHigh = Color(0xFF1A2430)
    val Line = Color(0xFF223040)
    val Text = Color(0xFFE8EEF3)
    val Muted = Color(0xFF93A1B0)
    val Mint = Color(0xFF35E0A1)
    val MintDeep = Color(0xFF0E9F6E)
    val Red = Color(0xFFFF5A5F)
    val RedDeep = Color(0xFFD92D20)
    val Amber = Color(0xFFFFB020)
    val AmberDeep = Color(0xFFB54708)
    val Slate = Color(0xFF93A1B0)
    val SlateDeep = Color(0xFF5B6878)
    val Paper = Color(0xFFF5F7F9)
    val PaperRaised = Color(0xFFFFFFFF)
    val PaperHigh = Color(0xFFEDF1F5)
    val PaperLine = Color(0xFFD9E0E7)
    val InkText = Color(0xFF0B0F14)
    val InkMuted = Color(0xFF5B6878)
}

/** Colors Material does not model: verdict levels, market direction, hairlines. */
@Immutable
data class SniffColors(
    val danger: Color,
    val caution: Color,
    val noRedFlags: Color,
    val unknown: Color,
    /** Text/icon color on top of a solid level color. */
    val onLevel: Color,
    val up: Color,
    val down: Color,
    val line: Color,
    val muted: Color,
    val raised: Color,
    val high: Color,
    val isDark: Boolean,
) {
    fun level(level: VerdictLevel?): Color = when (level) {
        VerdictLevel.DANGER -> danger
        VerdictLevel.CAUTION -> caution
        VerdictLevel.NO_RED_FLAGS -> noRedFlags
        VerdictLevel.UNKNOWN, null -> unknown
    }

    fun severity(severity: Severity): Color = when (severity) {
        Severity.DANGER -> danger
        Severity.WARN -> caution
        Severity.OK -> noRedFlags
        Severity.INFO -> unknown
    }
}

internal val DarkSniffColors = SniffColors(
    danger = Palette.Red,
    caution = Palette.Amber,
    noRedFlags = Palette.Mint,
    unknown = Palette.Slate,
    onLevel = Palette.Ink,
    up = Palette.Mint,
    down = Palette.Red,
    line = Palette.Line,
    muted = Palette.Muted,
    raised = Palette.InkRaised,
    high = Palette.InkHigh,
    isDark = true,
)

internal val LightSniffColors = SniffColors(
    danger = Palette.RedDeep,
    caution = Palette.AmberDeep,
    noRedFlags = Palette.MintDeep,
    unknown = Palette.SlateDeep,
    onLevel = Color.White,
    up = Palette.MintDeep,
    down = Palette.RedDeep,
    line = Palette.PaperLine,
    muted = Palette.InkMuted,
    raised = Palette.PaperRaised,
    high = Palette.PaperHigh,
    isDark = false,
)

val LocalSniffColors = staticCompositionLocalOf { DarkSniffColors }
