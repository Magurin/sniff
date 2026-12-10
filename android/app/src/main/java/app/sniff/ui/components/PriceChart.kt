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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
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
 *
 * Touch moves only redraw the chart and recompose the readout row (when the touched candle
 * changes); the line and area paths are rebuilt only when the size or the candles change.
 */
@Composable
fun PriceChart(candles: List<Candle>, daily: Boolean, modifier: Modifier = Modifier, height: Dp = 180.dp) {
    val series = remember(candles) { ChartSeries.of(candles) }
    if (series == null) {
        Box(modifier.fillMaxWidth().height(height))
        return
    }
    val color = if (series.up) SniffTheme.colors.up else SniffTheme.colors.down
    val grid = SniffTheme.colors.line

    val width = remember { mutableIntStateOf(1) }
    val touchX = remember(candles) { mutableStateOf<Float?>(null) }
    // Read only by the readout row and the draw phase, so dragging does not recompose the chart.
    val selected = remember(series) {
        derivedStateOf { touchX.value?.let { ((it / width.intValue) * (series.size - 1) + 0.5f).toInt().coerceIn(0, series.lastIndex) } }
    }

    Column(modifier.fillMaxWidth()) {
        ChartReadout(series, selected, daily)
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .onSizeChanged { width.intValue = it.width.coerceAtLeast(1) }
                .pointerInput(candles) {
                    detectHorizontalDragGestures(
                        onDragStart = { touchX.value = it.x },
                        onDragEnd = { touchX.value = null },
                        onDragCancel = { touchX.value = null },
                        onHorizontalDrag = { change, _ -> touchX.value = change.position.x },
                    )
                }
                .pointerInput(candles) {
                    detectTapGestures(onPress = {
                        touchX.value = it.x
                        tryAwaitRelease()
                        touchX.value = null
                    })
                }
                .drawWithCache {
                    val closes = series.closes
                    val w = size.width
                    val h = size.height
                    val top = 8.dp.toPx()
                    val bottom = h - 8.dp.toPx()
                    fun x(i: Int) = w * i / (closes.size - 1)
                    fun y(v: Double) = (bottom - (v - series.min) / series.span * (bottom - top)).toFloat()

                    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))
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
                    val fill = Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent), startY = top, endY = h)
                    val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val cursorWidth = 1.dp.toPx()
                    val haloRadius = 9.dp.toPx()
                    val dotRadius = 4.dp.toPx()
                    onDrawBehind {
                        drawLine(grid, Offset(0f, top), Offset(w, top), 1f, pathEffect = dash)
                        drawLine(grid, Offset(0f, bottom), Offset(w, bottom), 1f, pathEffect = dash)
                        drawPath(area, fill)
                        drawPath(line, color, style = stroke)

                        val sel = selected.value
                        val shown = sel ?: closes.lastIndex
                        val p = Offset(x(shown), y(closes[shown]))
                        if (sel != null) drawLine(grid, Offset(p.x, 0f), Offset(p.x, h), cursorWidth)
                        drawCircle(color.copy(alpha = 0.25f), haloRadius, p)
                        drawCircle(color, dotRadius, p)
                    }
                },
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            val style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric)
            Text("Low " + series.lowLabel, style = style, color = SniffTheme.colors.muted, modifier = Modifier.weight(1f))
            Text("High " + series.highLabel, style = style, color = SniffTheme.colors.muted)
        }
    }
}

/** Price and time of the touched (or last) candle, and the change since the first candle. */
@Composable
private fun ChartReadout(series: ChartSeries, selected: State<Int?>, daily: Boolean) {
    val shown = selected.value ?: series.lastIndex
    Row(Modifier.fillMaxWidth()) {
        Text(
            Format.price(series.closes[shown].toBigDecimal().toPlainString()),
            style = MaterialTheme.typography.titleSmall.merge(SniffType.numeric),
            modifier = Modifier.weight(1f),
        )
        Text(
            candleTime(series.times[shown], daily),
            style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric),
            color = SniffTheme.colors.muted,
        )
    }
    // The change the line draws, with its start: a red 1h chart next to a green "24h +1.4%"
    // otherwise reads as a contradiction (the chart spans days, not 24 hours).
    val first = series.closes.first()
    val current = series.closes[shown]
    rangeChange(first, current)?.let { change ->
        val changeColor = when {
            current > first -> SniffTheme.colors.up
            current < first -> SniffTheme.colors.down
            else -> SniffTheme.colors.muted
        }
        Row(Modifier.fillMaxWidth().testTag("chartRangeChange"), verticalAlignment = Alignment.CenterVertically) {
            Text(change, style = MaterialTheme.typography.labelLarge.merge(SniffType.numeric), color = changeColor)
            Spacer(Modifier.width(6.dp))
            Text(
                "since " + candleTime(series.times.first(), daily),
                style = MaterialTheme.typography.bodySmall,
                color = SniffTheme.colors.muted,
                maxLines = 1,
            )
        }
    }
}

/** Candles with a parsable close, and the figures the chart draws from them. */
private class ChartSeries(val times: LongArray, val closes: DoubleArray) {
    val size: Int get() = closes.size
    val lastIndex: Int get() = closes.lastIndex
    val up: Boolean = closes.last() >= closes.first()
    val min: Double = closes.min()
    val max: Double = closes.max()
    val span: Double = (max - min).takeIf { it > 0 } ?: (max * 0.01).coerceAtLeast(1e-12)
    val lowLabel: String = Format.price(min.toBigDecimal().toPlainString())
    val highLabel: String = Format.price(max.toBigDecimal().toPlainString())

    companion object {
        /** Null when fewer than two candles have a close (nothing to draw). */
        fun of(candles: List<Candle>): ChartSeries? {
            val points = candles.mapNotNull { c -> c.close.toDoubleOrNull()?.let { c.timeSec to it } }
            if (points.size < 2) return null
            return ChartSeries(LongArray(points.size) { points[it].first }, DoubleArray(points.size) { points[it].second })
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
    val fmt = if (daily) DAY_FORMAT else TIME_FORMAT
    return fmt.withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(sec))
}

// Parsed once: the readout formats a time on every touched candle.
private val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")
private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, HH:mm")
