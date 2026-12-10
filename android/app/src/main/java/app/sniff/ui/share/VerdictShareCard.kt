package app.sniff.ui.share

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sniff.core.model.VerdictResponse
import app.sniff.ui.components.Format
import app.sniff.ui.components.SignalRow
import app.sniff.ui.components.SniffMark
import app.sniff.ui.components.TokenAvatar
import app.sniff.ui.components.VerdictHero
import app.sniff.ui.components.VerdictSummary
import app.sniff.ui.components.headlineSignals
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType

/** Card width; with [CARD_DENSITY] the PNG is 1080 px wide whatever the phone. */
internal val CARD_WIDTH = 360.dp
internal const val CARD_DENSITY = 3f

/**
 * The shareable verdict: token, level, headline, red-flag count, top signals, key stats, when it
 * was checked, the full mint, the CoinGecko attribution and a link back to Sniff. Always the dark brand look, at a fixed density and font scale so the
 * image looks the same from every phone.
 *
 * @param logo the token logo, already loaded (the card is captured in one frame, so it cannot
 *   wait for an async image); null draws the monogram
 */
@Composable
fun VerdictShareCard(verdict: VerdictResponse, logo: ImageBitmap?, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalDensity provides Density(CARD_DENSITY, fontScale = 1f)) {
        SniffTheme(darkTheme = true) {
            val levelColor = SniffTheme.colors.level(verdict.verdict.level)
            Surface(modifier.width(CARD_WIDTH), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.background(Brush.verticalGradient(0f to levelColor.copy(alpha = 0.20f), 0.45f to Color.Transparent))) {
                    Column(Modifier.padding(20.dp)) {
                        Brand()
                        Spacer(Modifier.height(18.dp))
                        TokenLine(verdict, logo, levelColor)
                        Spacer(Modifier.height(14.dp))
                        VerdictHero(verdict, note = null) // the card keeps its fixed layout
                        val top = verdict.headlineSignals(ShareText.CARD_SIGNALS)
                        if (top.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            top.forEachIndexed { i, s ->
                                if (i > 0) HorizontalDivider(color = SniffTheme.colors.line)
                                SignalRow(s, expanded = false, showWhy = i == 0)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        StatsRow(verdict)
                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(color = SniffTheme.colors.line)
                        Spacer(Modifier.height(12.dp))
                        Footer(verdict)
                    }
                }
            }
        }
    }
}

@Composable
private fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SniffMark(28.dp)
        Spacer(Modifier.width(8.dp))
        Text("Sniff", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        Text("Solana token check", style = MaterialTheme.typography.labelMedium, color = SniffTheme.colors.muted)
    }
}

@Composable
private fun TokenLine(v: VerdictResponse, logo: ImageBitmap?, tint: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (logo != null) {
            Image(logo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(52.dp).clip(CircleShape))
        } else {
            TokenAvatar(null, v.token.symbol, tint, size = 52.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                v.token.name.ifBlank { v.token.symbol.ifBlank { "Token" } },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(
                    v.token.symbol.takeUnless { it.isBlank() || it.equals(v.token.name, ignoreCase = true) },
                    Format.shortAddress(v.mint, 6, 6),
                ).filterNotNull().joinToString(" · "),
                style = SniffType.mono,
                color = SniffTheme.colors.muted,
                maxLines = 1,
            )
        }
    }
}

/** Liquidity · Sell $1k · Pool age: facts a reader can check for themselves. */
@Composable
private fun StatsRow(v: VerdictResponse) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(SniffTheme.colors.raised)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        ShareText.stats(v).forEach { (label, value) ->
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = SniffTheme.colors.muted, maxLines = 1)
                Text(value, style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Footer(v: VerdictResponse) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        VerdictSummary.checkedAt(v.asOf)?.let { checked ->
            Text(checked, style = MaterialTheme.typography.labelMedium, color = SniffTheme.colors.muted)
        }
        // The full mint, so a reader can paste it into any explorer and see it is the same token.
        Text(
            v.mint,
            style = SniffType.mono.copy(fontSize = 9.sp, letterSpacing = 0.sp),
            color = SniffTheme.colors.muted,
            maxLines = 2,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(CoinGeckoGreen))
            Spacer(Modifier.width(8.dp))
            Text(ShareText.ATTRIBUTION, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(ShareText.CHECKED_WITH, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(ShareText.SITE_LABEL, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            "Observable on-chain facts, not financial advice.",
            style = MaterialTheme.typography.bodySmall,
            color = SniffTheme.colors.muted.copy(alpha = 0.8f),
        )
    }
}

/** CoinGecko brand green, as in the in-app attribution. */
private val CoinGeckoGreen = Color(0xFF8DC63F)
