package app.sniff.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType

/** "Liq $1.2M · Raydium" under a list row; empty parts are left out. */
internal fun TokenListItem.marketLine(): String {
    val parts = ArrayList<String>(2)
    if (liquidityUsd != null) parts += "Liq " + Format.usdCompact(liquidityUsd)
    dex?.takeIf { it.isNotBlank() }?.let { parts += it.replaceFirstChar { c -> c.uppercase() } }
    return parts.joinToString(" · ")
}

/**
 * The chip on a v1.2 search item that shares the name or ticker of a better-established token,
 * always with warning styling: "Look-alike of $WIF", or the softer "Not the real $WIF" when the
 * item's quick check found no red flags. Not a neutral chip even then: search levels are quick
 * checks, whose look-alike lookup only uses what is cached, so the full check can still find the
 * copy CAUTION and the chip is the row's only copycat warning. Null for an item that looks like
 * nothing.
 */
internal fun TokenListItem.lookalikeLabel(): String? {
    val of = lookalikeOf ?: return null
    val symbol = of.symbol.trim().removePrefix("$")
    val target = if (symbol.isEmpty()) Format.shortAddress(of.mint) else "\$$symbol"
    return if (level == VerdictLevel.NO_RED_FLAGS) "Not the real $target" else "Look-alike of $target"
}

/**
 * One token of a discover, search or wallet list: logo, symbol, name, liquidity, price, 24 h
 * change, and a level badge when the server attached a fast verdict ("Not checked" otherwise).
 * Look-alikes of a better-established token get a warning label ([lookalikeLabel]) and border.
 */
@Composable
fun TokenListRow(item: TokenListItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val lookalike = item.lookalikeLabel()
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = SniffTheme.colors.raised,
        border = BorderStroke(1.dp, if (lookalike != null) SniffTheme.colors.caution.copy(alpha = 0.55f) else SniffTheme.colors.line),
        modifier = modifier.fillMaxWidth().testTag("tokenRow:${item.mint}"),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TokenAvatar(item.imageUrl, item.symbol, SniffTheme.colors.level(item.level), size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.symbol.ifBlank { Format.shortAddress(item.mint) },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    if (item.level != null) {
                        LevelBadge(item.level)
                    } else {
                        // The server left this one unchecked (rate limits): say so rather than show nothing.
                        Pill("Not checked", SniffTheme.colors.muted, Modifier.testTag("notChecked"))
                    }
                }
                val sub = listOf(item.name.takeIf { it.isNotBlank() && !it.equals(item.symbol, ignoreCase = true) }, item.marketLine().ifEmpty { null })
                    .filterNotNull()
                    .joinToString(" · ")
                if (sub.isNotEmpty()) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                lookalike?.let { label ->
                    Spacer(Modifier.height(4.dp))
                    Pill(label, SniffTheme.colors.caution, Modifier.testTag("lookalike"), icon = SniffIcons.Warning)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(Format.price(item.priceUsd), style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric), maxLines = 1)
                ChangeText(item.priceChangeH24)
            }
        }
    }
}

/** Placeholder with the shape of a [TokenListRow]. */
@Composable
fun TokenListRowSkeleton(modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = SniffTheme.colors.raised,
        border = BorderStroke(1.dp, SniffTheme.colors.line),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            SkeletonBlock(Modifier.size(40.dp), shape = CircleShape)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SkeletonBlock(Modifier.width(72.dp).height(14.dp))
                Spacer(Modifier.height(6.dp))
                SkeletonBlock(Modifier.width(140.dp).height(10.dp))
            }
            Column(horizontalAlignment = Alignment.End) {
                SkeletonBlock(Modifier.width(56.dp).height(14.dp))
                Spacer(Modifier.height(6.dp))
                SkeletonBlock(Modifier.width(40.dp).height(10.dp))
            }
        }
    }
}
