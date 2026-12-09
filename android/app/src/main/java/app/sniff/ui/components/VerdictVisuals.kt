package app.sniff.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sniff.core.model.Attribution
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType

/** How a verdict level reads: label and glyph. Labels describe facts, never promises. */
data class LevelStyle(val label: String, val icon: ImageVector)

fun VerdictLevel?.style(): LevelStyle = when (this) {
    VerdictLevel.DANGER -> LevelStyle("Danger", SniffIcons.Danger)
    VerdictLevel.CAUTION -> LevelStyle("Caution", SniffIcons.Warning)
    VerdictLevel.NO_RED_FLAGS -> LevelStyle("No red flags", SniffIcons.CheckCircle)
    VerdictLevel.UNKNOWN, null -> LevelStyle("Unknown", SniffIcons.Help)
}

fun Severity.icon(): ImageVector = when (this) {
    Severity.DANGER -> SniffIcons.Danger
    Severity.WARN -> SniffIcons.Warning
    Severity.OK -> SniffIcons.CheckCircle
    Severity.INFO -> SniffIcons.Info
}

/** Small level pill for lists. */
@Composable
fun LevelBadge(level: VerdictLevel?, modifier: Modifier = Modifier, filled: Boolean = false) {
    val style = level.style()
    Pill(style.label.uppercase(), SniffTheme.colors.level(level), modifier, icon = style.icon, filled = filled)
}

/**
 * The verdict at a glance: level, headline and score ring, on a card tinted with the level color.
 */
@Composable
fun VerdictHero(
    level: VerdictLevel,
    headline: String,
    score: Int,
    modifier: Modifier = Modifier,
    footnote: String? = null,
) {
    val color = SniffTheme.colors.level(level)
    val style = level.style()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = SniffTheme.colors.raised,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Box(
            Modifier.background(
                Brush.linearGradient(listOf(color.copy(alpha = 0.22f), color.copy(alpha = 0.04f))),
            ),
        ) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(style.icon, null, Modifier.size(20.dp), tint = color)
                        Spacer(Modifier.width(8.dp))
                        Text(style.label.uppercase(), style = SniffType.overline.copy(fontSize = 13.sp), color = color)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(headline, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    if (footnote != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(footnote, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
                    }
                }
                if (level != VerdictLevel.UNKNOWN) {
                    Spacer(Modifier.width(14.dp))
                    ScoreRing(score, color)
                }
            }
        }
    }
}

/** 0–100 ring; informational only (the level is authoritative). */
@Composable
fun ScoreRing(score: Int, color: Color, modifier: Modifier = Modifier) {
    val track = SniffTheme.colors.line
    Box(modifier.size(58.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(58.dp)) {
            val stroke = 5.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            drawArc(color, -90f, 360f * score.coerceIn(0, 100) / 100f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$score", style = MaterialTheme.typography.titleMedium.merge(SniffType.numeric), fontWeight = FontWeight.Bold)
            Text("score", style = MaterialTheme.typography.labelSmall.copy(letterSpacing = SniffType.overline.letterSpacing), color = SniffTheme.colors.muted)
        }
    }
}

/**
 * One signal: severity glyph, title, value; [expanded] adds the explanation and the CoinGecko
 * endpoint it came from.
 */
@Composable
fun SignalRow(signal: Signal, modifier: Modifier = Modifier, expanded: Boolean = true) {
    val color = SniffTheme.colors.severity(signal.severity)
    Row(modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(signal.severity.icon(), null, Modifier.size(17.dp), tint = color)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(signal.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (signal.value != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(signal.value!!, style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric), color = color)
                }
            }
            if (expanded) {
                Spacer(Modifier.height(2.dp))
                Text(signal.detail, style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
                Spacer(Modifier.height(4.dp))
                Text(
                    "CoinGecko · " + signal.source,
                    style = SniffType.mono.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                    color = SniffTheme.colors.muted.copy(alpha = 0.7f),
                )
            } else {
                Text(signal.detail, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, maxLines = 2)
            }
            signal.why?.trim()?.takeIf { it.isNotEmpty() }?.let { why ->
                Spacer(Modifier.height(if (expanded) 4.dp else 2.dp))
                SignalWhy(why, maxLines = if (expanded) Int.MAX_VALUE else 2)
            }
        }
    }
}

/** v1.1 `why`: why the fact matters to a buyer. Quieter than the detail line above it. */
@Composable
private fun SignalWhy(why: String, maxLines: Int) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 3.dp)
                .width(2.dp)
                .height(12.dp)
                .clip(CircleShape)
                .background(SniffTheme.colors.muted.copy(alpha = 0.4f)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            why,
            style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
            color = SniffTheme.colors.muted.copy(alpha = 0.85f),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("signalWhy"),
        )
    }
}

/** Signals worth showing first: the server already sorts by severity (danger, warn, info, ok). */
fun List<Signal>.topSignals(n: Int = 3): List<Signal> = take(n)

/**
 * "Data provided by CoinGecko" with a link, as the CoinGecko attribution guide asks.
 * Required on every surface that shows their data.
 */
@Composable
fun CoinGeckoAttribution(attribution: Attribution?, modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    val url = attribution?.url ?: COINGECKO_URL
    val text = attribution?.text ?: "Data provided by CoinGecko"
    val brand = "CoinGecko"
    val label = buildAnnotatedString {
        val i = text.indexOf(brand)
        if (i < 0) {
            withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(text) }
        } else {
            append(text.substring(0, i))
            withStyle(SpanStyle(color = CoinGeckoGreen, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)) { append(brand) }
            append(text.substring(i + brand.length))
        }
    }
    Row(
        modifier
            .clip(CircleShape)
            .clickable { runCatching { uri.openUri(url) } }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(CoinGeckoGreen))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
    }
}

const val COINGECKO_URL = "https://www.coingecko.com"
private val CoinGeckoGreen = Color(0xFF8DC63F)

/** Colored percentage for a price change; neutral when unknown. */
@Composable
fun ChangeText(value: String?, modifier: Modifier = Modifier, prefix: String? = null) {
    val v = Format.toDouble(value)
    val color = when {
        v == null || v == 0.0 -> SniffTheme.colors.muted
        v < 0 -> SniffTheme.colors.down
        else -> SniffTheme.colors.up
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (prefix != null) {
            Text(prefix, style = MaterialTheme.typography.labelMedium, color = SniffTheme.colors.muted)
            Spacer(Modifier.width(4.dp))
        }
        Text(Format.signedPercent(value), style = MaterialTheme.typography.labelLarge.merge(SniffType.numeric), color = color)
    }
}
