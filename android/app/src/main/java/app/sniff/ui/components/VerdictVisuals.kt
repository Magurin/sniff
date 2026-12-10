package app.sniff.ui.components

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sniff.core.model.Attribution
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import app.sniff.ui.theme.coinGecko

/** How a verdict level reads: label and glyph. Labels describe facts, never promises. */
data class LevelStyle(val label: String, val icon: ImageVector)

fun VerdictLevel?.style(): LevelStyle = LevelStyle(
    VerdictSummary.levelLabel(this),
    when (this) {
        VerdictLevel.DANGER -> SniffIcons.Danger
        VerdictLevel.CAUTION -> SniffIcons.Warning
        VerdictLevel.NO_RED_FLAGS -> SniffIcons.CheckCircle
        VerdictLevel.UNKNOWN, null -> SniffIcons.Help
    },
)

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
 * The verdict at a glance: level, headline and a count ("3 red flags", "13 checks passed") on a
 * card tinted with the level color. The count replaced a 0–100 score ring, which read like a
 * grade and was easy to misread.
 *
 * @param levelChange "Caution → Danger" when the full check found more than the quick one
 * @param partial some checks could not run (v1.2 `verdict.partial`)
 * @param onRefresh makes the partial notice a refresh button
 * @param stale the backend served cached data because CoinGecko was unreachable (v1.2 `stale`)
 * @param note one line under the headline ("1 note: mint authority held by the issuer"), see
 *   [VerdictSummary.heroNote]
 */
@Composable
fun VerdictHero(
    level: VerdictLevel,
    headline: String,
    count: VerdictCount?,
    modifier: Modifier = Modifier,
    footnote: String? = null,
    levelChange: String? = null,
    partial: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    stale: Boolean = false,
    note: String? = null,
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
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(style.icon, null, Modifier.size(20.dp), tint = color)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                style.label.uppercase(),
                                style = SniffType.overline.copy(fontSize = 13.sp),
                                color = color,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(headline, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                        if (note != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                note,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SniffTheme.colors.muted,
                                maxLines = VerdictSummary.HERO_NOTE_MAX_LINES,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("heroNote"),
                            )
                        }
                    }
                    if (count != null) {
                        Spacer(Modifier.width(14.dp))
                        CountBadge(count, if (level == VerdictLevel.NO_RED_FLAGS) SniffTheme.colors.noRedFlags else color)
                    }
                }
                if (footnote != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(footnote, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
                }
                if (stale) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        VerdictSummary.STALE_NOTE,
                        style = MaterialTheme.typography.bodySmall,
                        color = SniffTheme.colors.caution,
                        modifier = Modifier.testTag("staleNote"),
                    )
                }
                if (levelChange != null) {
                    Spacer(Modifier.height(10.dp))
                    Pill(
                        "Full check found more: $levelChange",
                        color,
                        Modifier.testTag("levelChange").semantics { liveRegion = LiveRegionMode.Polite },
                        icon = SniffIcons.Warning,
                    )
                }
                if (partial) {
                    Spacer(Modifier.height(6.dp))
                    PartialNotice(onRefresh)
                }
            }
        }
    }
}

/**
 * [VerdictHero] for a whole response: count, fast-level change, partial flag and the
 * NO_RED_FLAGS note line filled in ([note] = null leaves the note out).
 */
@Composable
fun VerdictHero(
    v: VerdictResponse,
    modifier: Modifier = Modifier,
    footnote: String? = null,
    onRefresh: (() -> Unit)? = null,
    note: String? = VerdictSummary.heroNote(v),
) {
    VerdictHero(
        level = v.verdict.level,
        headline = v.verdict.headline,
        count = VerdictSummary.heroCount(v),
        modifier = modifier,
        footnote = footnote,
        levelChange = VerdictSummary.levelChange(v.verdict.fastLevel, v.verdict.level, v.verdict.partial),
        partial = v.verdict.partial,
        onRefresh = onRefresh,
        stale = v.stale,
        note = note,
    )
}

/**
 * One haptic tick when a verdict lands on screen, so it is felt before it is read: a reject
 * buzz for Danger, a short tick for Caution, a confirm for No red flags. Felt again only when the
 * level changes (the full check escalating the quick one), not on recomposition or rotation, and
 * not when another surface felt the same level of the same [mint] moments ago (the sheet handing
 * off to the token screen, see [FeltVerdicts]). Follows the system's touch-feedback setting.
 */
@Composable
fun VerdictArrivalHaptic(level: VerdictLevel?, key: String?, mint: String? = key) {
    val haptics = LocalHapticFeedback.current
    var felt by rememberSaveable(key) { mutableStateOf<VerdictLevel?>(null) }
    LaunchedEffect(level, key, mint) {
        val now = SystemClock.elapsedRealtime()
        val recently = FeltVerdicts.recentlyFelt(mint, level, now)
        if (!VerdictSummary.buzzOnArrival(felt, level, recently)) {
            if (recently) felt = level
            return@LaunchedEffect
        }
        felt = level
        FeltVerdicts.record(mint, level, now)
        haptics.performHapticFeedback(
            when (level) {
                VerdictLevel.DANGER -> HapticFeedbackType.Reject
                VerdictLevel.CAUTION -> HapticFeedbackType.ContextClick
                else -> HapticFeedbackType.Confirm
            },
        )
    }
}

/** "3" over "red flags": the number reads first, the label explains it. */
@Composable
private fun CountBadge(count: VerdictCount, color: Color) {
    Column(
        Modifier
            .widthIn(min = 58.dp, max = 96.dp)
            .clearAndSetSemantics { contentDescription = count.text }
            .testTag("verdictCount"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "${count.number}",
            style = MaterialTheme.typography.headlineMedium.merge(SniffType.numeric),
            fontWeight = FontWeight.Bold,
            color = color,
        )
        Text(
            count.label,
            style = MaterialTheme.typography.labelSmall,
            color = SniffTheme.colors.muted,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** v1.2 partial verdict: some checks were skipped. A refresh button when [onRefresh] is set. */
@Composable
private fun PartialNotice(onRefresh: (() -> Unit)?) {
    val text = if (onRefresh != null) "Some checks couldn't run — tap refresh" else "Some checks couldn't run"
    RefreshNotice(text, onRefresh, Modifier.testTag("partialNotice"))
}

/**
 * One caution-coloured line saying that something did not load; tapping it runs [onRefresh]
 * (no tap target and an info glyph without one).
 */
@Composable
fun RefreshNotice(text: String, onRefresh: (() -> Unit)?, modifier: Modifier = Modifier) {
    val color = SniffTheme.colors.caution
    Row(
        Modifier
            .clip(CircleShape)
            .then(if (onRefresh != null) Modifier.clickable(role = Role.Button, onClick = onRefresh) else Modifier)
            .heightIn(min = if (onRefresh != null) 48.dp else 0.dp)
            .padding(vertical = 4.dp)
            .then(modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (onRefresh != null) SniffIcons.Refresh else SniffIcons.Info, null, Modifier.size(16.dp), tint = color)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/**
 * One signal: severity glyph, title, value; [expanded] adds the explanation, why it matters and
 * the CoinGecko endpoint it came from (lowest emphasis). Collapsed rows clip with an ellipsis.
 *
 * @param showWhy show the `why` line (compact lists show it only for the first row)
 */
@Composable
fun SignalRow(signal: Signal, modifier: Modifier = Modifier, expanded: Boolean = true, showWhy: Boolean = true) {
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
                Text(
                    signal.title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = if (expanded) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val value = signal.value
                if (value != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        value,
                        style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric),
                        color = color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 120.dp),
                    )
                }
            }
            if (expanded) {
                Spacer(Modifier.height(2.dp))
                Text(signal.detail, style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.muted)
            } else {
                Text(
                    signal.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = SniffTheme.colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val why = signal.why?.trim()?.takeIf { it.isNotEmpty() }
            if (why != null && showWhy) {
                Spacer(Modifier.height(if (expanded) 4.dp else 2.dp))
                SignalWhy(why, maxLines = if (expanded) Int.MAX_VALUE else 2)
            }
            if (expanded) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "CoinGecko · " + signal.source,
                    style = SniffType.mono.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                    // Full muted: at 60 % alpha it fell under AA contrast (about 3.3:1 on the card).
                    color = SniffTheme.colors.muted,
                )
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
            color = SniffTheme.colors.muted,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("signalWhy"),
        )
    }
}

/** Signals worth showing first: the server already sorts by severity (danger, warn, info, ok). */
fun List<Signal>.topSignals(n: Int = 3): List<Signal> = take(n)

/**
 * Up to [n] red flags (danger, warn), the one behind the headline first
 * ([VerdictSummary.headlineSignal]); without any, the first [n] signals. For compact lists.
 */
fun VerdictResponse.headlineSignals(n: Int = 3): List<Signal> =
    VerdictSummary.redFlagsHeadlineFirst(this).take(n).ifEmpty { signals.take(n) }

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
    val green = SniffTheme.colors.coinGecko
    val label = buildAnnotatedString {
        val i = text.indexOf(brand)
        if (i < 0) {
            withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(text) }
        } else {
            append(text.substring(0, i))
            withStyle(SpanStyle(color = green, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)) { append(brand) }
            append(text.substring(i + brand.length))
        }
    }
    Row(
        modifier
            .clip(CircleShape)
            .clickable(onClickLabel = "Open CoinGecko", role = Role.Button) { runCatching { uri.openUri(url) } }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(green))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
    }
}

const val COINGECKO_URL = "https://www.coingecko.com"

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
