package app.sniff.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.sniff.core.model.Candle
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Close-price line with a gradient area: green when the range closes up, red when down.
 * Press and drag to read a candle; the readout row shows the touched (or last) point.
 */
@Composable
fun PriceChart(candles: List<Candle>, daily: Boolean, modifier: Modifier = Modifier, height: Dp = 180.dp) {
    val points = remember(candles) { candles.mapNotNull { c -> c.close.toDoubleOrNull()?.let { c.timeSec to it } } }
    if (points.size < 2) {
        Box(modifier.fillMaxWidth().height(height))
        return
    }
    val closes = points.map { it.second }
    val up = closes.last() >= closes.first()
    val color = if (up) SniffTheme.colors.up else SniffTheme.colors.down
    val grid = SniffTheme.colors.line
    val min = closes.min()
    val max = closes.max()
    val span = (max - min).takeIf { it > 0 } ?: (max * 0.01).coerceAtLeast(1e-12)

    var width by remember { mutableIntStateOf(1) }
    var touchX by remember(candles) { mutableStateOf<Float?>(null) }
    val selected = touchX?.let { ((it / width) * (closes.size - 1) + 0.5f).toInt().coerceIn(0, closes.lastIndex) }
    val shown = selected ?: closes.lastIndex

    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                Format.price(closes[shown].toBigDecimal().toPlainString()),
                style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric),
                modifier = Modifier.weight(1f),
            )
            Text(
                candleTime(points[shown].first, daily),
                style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric),
                color = SniffTheme.colors.muted,
            )
        }
        // The change the line draws, with its start: a red 1h chart next to a green "24h +1.4%"
        // otherwise reads as a contradiction (the chart spans days, not 24 hours).
        rangeChange(closes.first(), closes[shown])?.let { change ->
            val changeColor = when {
                closes[shown] > closes.first() -> SniffTheme.colors.up
                closes[shown] < closes.first() -> SniffTheme.colors.down
                else -> SniffTheme.colors.muted
            }
            Row(Modifier.fillMaxWidth().testTag("chartRangeChange"), verticalAlignment = Alignment.CenterVertically) {
                Text(change, style = MaterialTheme.typography.labelLarge.merge(SniffType.numeric), color = changeColor)
                Spacer(Modifier.width(6.dp))
                Text(
                    "since " + candleTime(points.first().first, daily),
                    style = MaterialTheme.typography.bodySmall,
                    color = SniffTheme.colors.muted,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .onSizeChanged { width = it.width.coerceAtLeast(1) }
                .pointerInput(candles) {
                    detectHorizontalDragGestures(
                        onDragStart = { touchX = it.x },
                        onDragEnd = { touchX = null },
                        onDragCancel = { touchX = null },
                        onHorizontalDrag = { change, _ -> touchX = change.position.x },
                    )
                }
                .pointerInput(candles) {
                    detectTapGestures(onPress = {
                        touchX = it.x
                        tryAwaitRelease()
                        touchX = null
                    })
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val top = 8.dp.toPx()
                val bottom = h - 8.dp.toPx()
                fun x(i: Int) = w * i / (closes.size - 1)
                fun y(v: Double) = (bottom - (v - min) / span * (bottom - top)).toFloat()

                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))
                drawLine(grid, Offset(0f, top), Offset(w, top), 1f, pathEffect = dash)
                drawLine(grid, Offset(0f, bottom), Offset(w, bottom), 1f, pathEffect = dash)

                val line = Path().apply {
                    moveTo(0f, y(closes[0]))
                    for (i in 1 until closes.size) lineTo(x(i), y(closes[i]))
                }
                val area = Path().apply {
                    addPath(line)
                    lineTo(w, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent), startY = top, endY = h))
                drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

                val p = Offset(x(shown), y(closes[shown]))
                if (selected != null) drawLine(grid, Offset(p.x, 0f), Offset(p.x, h), 1.dp.toPx())
                drawCircle(color.copy(alpha = 0.25f), 9.dp.toPx(), p)
                drawCircle(color, 4.dp.toPx(), p)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            val style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric)
            Text("Low " + Format.price(min.toBigDecimal().toPlainString()), style = style, color = SniffTheme.colors.muted, modifier = Modifier.weight(1f))
            Text("High " + Format.price(max.toBigDecimal().toPlainString()), style = style, color = SniffTheme.colors.muted)
        }
    }
}

/** Change from [first] to [current] as "+4.21%" / "−25%"; null when it cannot be computed. */
internal fun rangeChange(first: Double, current: Double): String? {
    if (!first.isFinite() || !current.isFinite() || first <= 0.0) return null
    return Format.signedPercent(String.format(Locale.US, "%.4f", (current - first) / first * 100))
}

/** Mini line for lists and the holders trend. */
@Composable
fun Sparkline(values: List<Double>, color: Color, modifier: Modifier = Modifier) {
    if (values.size < 2) return
    Canvas(modifier) {
        val min = values.min()
        val span = (values.max() - min).takeIf { it > 0 } ?: 1.0
        val path = Path().apply {
            values.forEachIndexed { i, v ->
                val x = size.width * i / (values.size - 1)
                val y = (size.height - (v - min) / span * size.height).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(path, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Short time label for a candle. */
fun candleTime(sec: Long, daily: Boolean): String {
    val fmt = if (daily) DateTimeFormatter.ofPattern("MMM d, yyyy") else DateTimeFormatter.ofPattern("MMM d, HH:mm")
    return fmt.withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(sec))
}
