package app.sniff.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sniff.R
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter

/** Raised surface with a hairline border: the basic building block of every screen. */
@Composable
fun SniffCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(16.dp),
    border: Color = SniffTheme.colors.line,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = SniffTheme.colors.raised,
        border = BorderStroke(1.dp, border),
    ) {
        Column(Modifier.padding(padding), content = content)
    }
}

/** Small caps label above a section. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text.uppercase(),
            style = SniffType.overline,
            color = SniffTheme.colors.muted,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        trailing()
    }
}

/** Label over a value, used in stat grids. */
@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = Color.Unspecified, caption: String? = null) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleMedium.merge(SniffType.numeric),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted, maxLines = 1)
        }
    }
}

/** Rounded pill with an optional leading icon. */
@Composable
fun Pill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    filled: Boolean = false,
) {
    val bg = if (filled) color else color.copy(alpha = 0.14f)
    val fg = if (filled) SniffTheme.colors.onLevel else color
    Row(
        modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(14.dp), tint = fg)
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Accent filled button, full width by default. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    loading: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.height(52.dp),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = color,
            contentColor = if (color == MaterialTheme.colorScheme.primary) MaterialTheme.colorScheme.onPrimary else SniffTheme.colors.onLevel,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp),
    ) {
        if (loading) {
            Spinner(Modifier.size(18.dp), color = LocalContentColor.current)
        } else if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp))
        }
        if (loading || icon != null) Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(52.dp),
        shape = CircleShape,
        border = BorderStroke(1.dp, SniffTheme.colors.line),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Indeterminate arc spinner. */
@Composable
fun Spinner(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    androidx.compose.material3.CircularProgressIndicator(modifier = modifier, color = color, strokeWidth = 2.dp)
}

/** Shimmering placeholder block for loading states. */
@Composable
fun SkeletonBlock(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(8.dp)) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Reverse),
        label = "skeletonAlpha",
    )
    Box(modifier.clip(shape).background(SniffTheme.colors.high.copy(alpha = alpha)))
}

/** Error with an optional retry, sized for a card or a full screen. */
@Composable
fun ErrorPanel(error: UiError, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    val icon = when (error.kind) {
        UiError.Kind.OFFLINE -> SniffIcons.Offline
        UiError.Kind.NOT_FOUND, UiError.Kind.BAD_ADDRESS -> SniffIcons.Search
        else -> SniffIcons.Info
    }
    Column(modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(SniffTheme.colors.high),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(26.dp), tint = SniffTheme.colors.muted)
        }
        Spacer(Modifier.height(14.dp))
        Text(error.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(
            error.message,
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (onRetry != null && error.retryable) {
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onRetry) {
                Icon(SniffIcons.Refresh, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Try again")
            }
        }
    }
}

/** Thin banner shown while the device is offline. */
@Composable
fun OfflineBanner(modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(SniffTheme.colors.caution.copy(alpha = 0.14f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(SniffIcons.Offline, null, Modifier.size(18.dp), tint = SniffTheme.colors.caution)
        Spacer(Modifier.width(10.dp))
        Text("You're offline. Checks resume when you're back.", style = MaterialTheme.typography.bodyMedium, color = SniffTheme.colors.caution)
    }
}

/** Token logo from CoinGecko, with a monogram on a level-tinted disc while loading or without one. */
@Composable
fun TokenAvatar(imageUrl: String?, symbol: String, tint: Color, size: Dp = 44.dp, modifier: Modifier = Modifier) {
    val monogram: @Composable () -> Unit = {
        Box(
            Modifier.size(size).clip(CircleShape).background(tint.copy(alpha = 0.16f)).border(1.dp, tint.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                symbol.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { "?" },
                color = tint,
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.34f).sp,
            )
        }
    }
    if (imageUrl.isNullOrBlank()) {
        Box(modifier) { monogram() }
    } else {
        // AsyncImage over the monogram rather than SubcomposeAsyncImage: subcomposition in every
        // row of a lazy list is slow (Coil's own advice), and the home and search lists are full of logos.
        var loaded by remember(imageUrl) { mutableStateOf(false) }
        Box(modifier.size(size)) {
            if (!loaded) monogram()
            AsyncImage(
                model = imageUrl,
                imageLoader = TokenImages.loader(LocalContext.current),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().clip(CircleShape),
                onState = { loaded = it is AsyncImagePainter.State.Success },
            )
        }
    }
}

/** The Sniff mark (launcher foreground) for headers and empty states. */
@Composable
fun SniffMark(size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            // The layer is a 108-unit canvas with the mark inside the 66-unit safe zone.
            modifier = Modifier.requiredSize(size * (108f / 66f)),
        )
    }
}

/** Drag handle for sheets drawn by the app. */
@Composable
fun SheetHandle(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(SniffTheme.colors.line))
    }
}
