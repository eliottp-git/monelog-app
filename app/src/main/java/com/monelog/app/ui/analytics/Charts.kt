package com.monelog.app.ui.analytics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.ui.theme.Muted
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

private val Grid = Color(0x22FFFFFF)

/** A round number at or above [v], for the top of an axis. */
fun niceMax(v: Double): Double {
    if (v <= 0) return 1.0
    val p = 10.0.pow(floor(log10(v)))
    val m = v / p
    // Tops that split into 4 round steps.
    val n = listOf(1.0, 1.2, 1.6, 2.0, 2.4, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0).first { m <= it + 1e-9 }
    return n * p
}

/**
 * Moves a chart's numbers from what is on screen to [values]. When the shape of the data changes
 * there is nothing to move from, so they rise from zero, or appear at once if [rise] is off.
 * Read [at] while drawing, so a frame only redraws the chart.
 */
class Morph {
    private var from by mutableStateOf(emptyList<Double>())
    private var to by mutableStateOf(emptyList<Double>())
    private val progress = Animatable(1f)

    fun at(i: Int): Double {
        val b = to.getOrElse(i) { 0.0 }
        val a = from.getOrElse(i) { b }
        return a + (b - a) * progress.value
    }

    suspend fun moveTo(values: List<Double>, rise: Boolean) {
        val start = when {
            to.size == values.size -> values.indices.map(::at)
            rise -> values.map { 0.0 }
            else -> values
        }
        progress.snapTo(0f)
        from = start; to = values
        progress.animateTo(1f, tween(600, easing = FastOutSlowInEasing))
    }
}

@Composable
fun rememberMorph(values: List<Double>, rise: Boolean = true): Morph {
    val m = remember { Morph() }
    LaunchedEffect(values) { m.moveTo(values, rise) }
    return m
}

/** [target], counting up or down to it when it changes. */
@Composable
fun animatedAmount(target: Double): Double {
    val m = rememberMorph(listOf(target))
    return m.at(0)
}

private fun TextMeasurer.label(scope: DrawScope, text: String, x: Float, y: Float, color: Color = Muted, size: Int = 10, center: Boolean = true) {
    val l = measure(text, TextStyle(color = color, fontSize = size.sp))
    scope.drawText(l, topLeft = Offset(if (center) x - l.size.width / 2f else x, y))
}

/** One category (or the total) across the buckets; [values] are zero while its caption is off. */
data class Series(val color: Color, val values: List<Double>)

private val AxisWidth = 44.dp

/** Grid lines with their amounts, on 0..[top]. */
private fun DrawScope.axes(tm: TextMeasurer, top: Double, bottom: Float, chartH: Float, axis: (Double) -> String) {
    var last: String? = null
    for (k in 0..4) {
        val y = bottom - chartH * k / 4f
        drawLine(Grid, Offset(AxisWidth.toPx(), y), Offset(size.width, y), 1f)
        // Small amounts can round to the same label twice.
        val text = axis(top * k / 4)
        if (text != last) tm.label(this, text, 0f, y - 7.dp.toPx(), center = false)
        last = text
    }
}

/** Bars per bucket, each split by [series] (bottom to top). Tapping picks a bar, tapping it again lets go. */
@Composable
fun BarChart(
    labels: List<String>,
    series: List<Series>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    axis: (Double) -> String,
    modifier: Modifier = Modifier,
    height: Dp = 190.dp,
    average: Double? = null,
) {
    val tm = rememberTextMeasurer()
    val n = labels.size.coerceAtLeast(1)
    val morph = rememberMorph(remember(series) { series.flatMap { it.values } })
    val top = niceMax(labels.indices.maxOfOrNull { i -> series.sumOf { it.values[i] } } ?: 0.0)
    val scale by animateFloatAsState(top.toFloat(), tween(600, easing = FastOutSlowInEasing), label = "scale")
    val line by animateFloatAsState((average ?: 0.0).toFloat(), tween(600, easing = FastOutSlowInEasing), label = "average")
    val current by rememberUpdatedState(selected)
    val pick by rememberUpdatedState(onSelect)
    Canvas(
        modifier.fillMaxWidth().height(height).pointerInput(n) {
            detectTapGestures { p ->
                val left = AxisWidth.toPx()
                val i = floor((p.x - left) / ((size.width - left) / n)).toInt()
                pick(if (i in 0 until n && i != current) i else null)
            }
        }
    ) {
        val left = AxisWidth.toPx()
        val bottom = size.height - 18.dp.toPx()
        val chartH = bottom - 8.dp.toPx()
        axes(tm, top, bottom, chartH, axis)
        val slot = (size.width - left) / n
        val barW = min(slot * 0.62f, 26.dp.toPx())
        val every = ceil(n / 7.0).toInt().coerceAtLeast(1)
        val gap = 1.dp.toPx()
        labels.forEachIndexed { i, label ->
            val cx = left + slot * i + slot / 2
            val alpha = if (selected != null && selected != i) 0.35f else 1f
            val heights = series.indices.map { s -> (morph.at(s * n + i) / scale * chartH).toFloat() }
            val total = heights.sum()
            if (total > 0f) {
                // One bar with rounded top corners, cut into flat segments.
                val r = CornerRadius(min(barW / 3, 5.dp.toPx()))
                val clip = Path().apply {
                    addRoundRect(RoundRect(Rect(Offset(cx - barW / 2, bottom - total), Size(barW, total)),
                        topLeft = r, topRight = r, bottomLeft = CornerRadius.Zero, bottomRight = CornerRadius.Zero))
                }
                clipPath(clip) {
                    var y = bottom
                    heights.forEachIndexed { s, h ->
                        if (h > 0f) {
                            val cut = if (h > gap * 4 && y < bottom) gap else 0f
                            drawRect(series[s].color.copy(alpha = alpha), Offset(cx - barW / 2, y - h), Size(barW, h - cut))
                            y -= h
                        }
                    }
                }
            }
            if (i % every == 0 && (selected == null || i == selected || abs(i - selected) >= every) || i == selected)
                tm.label(this, label, cx, bottom + 4.dp.toPx(), if (i == selected) Color.White else Muted)
        }
        if (average != null && average > 0) {
            val y = bottom - line / scale * chartH
            drawLine(Color.White.copy(alpha = 0.55f), Offset(left, y), Offset(size.width, y), 1.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        }
    }
}

/**
 * A line per series over time. When the points would be too close together the plot scrolls
 * sideways, starting at the latest. Tapping picks a point in time, tapping it again lets go.
 * [span] names the stretch of time shown; a new one draws the lines from left to right.
 */
@Composable
fun LineChart(
    labels: List<String>,
    series: List<Series>,
    span: Any,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    axis: (Double) -> String,
    modifier: Modifier = Modifier,
    height: Dp = 220.dp,
    minStep: Dp = 9.dp,
) {
    val tm = rememberTextMeasurer()
    val n = labels.size.coerceAtLeast(1)
    val morph = rememberMorph(remember(series) { series.flatMap { it.values } }, rise = false)
    val top = niceMax(series.maxOfOrNull { it.values.maxOrNull() ?: 0.0 } ?: 0.0)
    val scale by animateFloatAsState(top.toFloat(), tween(600, easing = FastOutSlowInEasing), label = "scale")
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(span) { reveal.snapTo(0f); reveal.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val current by rememberUpdatedState(selected)
    val pick by rememberUpdatedState(onSelect)

    BoxWithConstraints(modifier.fillMaxWidth().height(height)) {
        val density = LocalDensity.current
        val left = with(density) { AxisWidth.toPx() }
        val plotW = (constraints.maxWidth - left).coerceAtLeast(1f)
        val slot = max(plotW / n, with(density) { minStep.toPx() })
        val maxScroll = (slot * n - plotW).coerceAtLeast(0f)
        var scrolled by remember(span, maxScroll) { mutableFloatStateOf(maxScroll) }
        val scroll = rememberScrollableState { delta ->
            val before = scrolled
            scrolled = (before - delta).coerceIn(0f, maxScroll)
            before - scrolled
        }
        Canvas(
            Modifier.fillMaxSize().scrollable(scroll, Orientation.Horizontal, enabled = maxScroll > 0f)
                .pointerInput(n, slot, maxScroll) {
                    detectTapGestures { p ->
                        val i = floor((p.x - left + scrolled) / slot).toInt()
                        pick(if (p.x >= left && i in 0 until n && i != current) i else null)
                    }
                }
        ) {
            val bottom = size.height - 18.dp.toPx()
            val chartH = bottom - 8.dp.toPx()
            axes(tm, top, bottom, chartH, axis)
            fun x(i: Int) = left + slot * i + slot / 2 - scrolled
            fun y(s: Int, i: Int) = bottom - (morph.at(s * n + i) / scale * chartH).toFloat()
            val first = floor(scrolled / slot).toInt().coerceIn(0, n - 1)
            val last = ceil((scrolled + plotW) / slot).toInt().coerceIn(first, n - 1)
            clipRect(left = left, right = size.width) {
                val every = ceil(44.dp.toPx() / slot).toInt().coerceAtLeast(1)
                for (i in (first - every).coerceAtLeast(0)..(last + every).coerceAtMost(labels.lastIndex)) {
                    // Counted from the end, so the latest one always has its label.
                    if ((labels.lastIndex - i) % every == 0 && (selected == null || abs(i - selected) >= every) || i == selected) {
                        val w = tm.measure(labels[i], TextStyle(fontSize = 10.sp)).size.width / 2f
                        // The first and last labels stay inside the plot.
                        val start = left - scrolled + w
                        val cx = x(i).coerceIn(start, max(start, left + slot * n - scrolled - w))
                        tm.label(this, labels[i], cx, bottom + 4.dp.toPx(), if (i == selected) Color.White else Muted)
                    }
                }
                if (selected != null) drawLine(Color.White.copy(alpha = 0.4f), Offset(x(selected), 8.dp.toPx()), Offset(x(selected), bottom), 1.dp.toPx())
                clipRect(left = left, right = left + plotW * reveal.value) {
                    // Biggest category last, so it is drawn on top.
                    for (s in series.indices.reversed()) {
                        val path = Path()
                        var drawing = false
                        for (i in (first - 1).coerceAtLeast(0) until (last + 1).coerceAtMost(n - 1)) {
                            // Stretches with nothing spent are left out: they would pile up on the axis.
                            if (morph.at(s * n + i) <= 0.0 && morph.at(s * n + i + 1) <= 0.0) { drawing = false; continue }
                            if (!drawing) path.moveTo(x(i), y(s, i))
                            path.lineTo(x(i + 1), y(s, i + 1))
                            drawing = true
                        }
                        drawPath(path, series[s].color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        for (i in first..last) {
                            val lone = n == 1 || slot >= 14.dp.toPx()
                            if ((lone || i == selected) && morph.at(s * n + i) > 0.0)
                                drawCircle(series[s].color, (if (i == selected) 4.5.dp else 3.dp).toPx(), Offset(x(i), y(s, i)))
                        }
                    }
                }
            }
        }
    }
}

/** Donut of category shares; tapping a slice selects it. */
@Composable
fun Donut(
    slices: List<Slice>,
    selected: String?,
    onSelect: (String?) -> Unit,
    center: @Composable () -> Unit,
    size: Dp = 210.dp,
) {
    val total = slices.sumOf { it.amount }.takeIf { it > 0 } ?: 1.0
    val shares = rememberMorph(remember(slices) { slices.map { it.amount / total } })
    val current by rememberUpdatedState(selected)
    val pick by rememberUpdatedState(onSelect)
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size).pointerInput(slices) {
            detectTapGestures { p ->
                val c = Offset(this.size.width / 2f, this.size.height / 2f)
                val d = p - c
                val r = sqrt(d.x * d.x + d.y * d.y)
                if (r < this.size.width * 0.28f || r > this.size.width / 2f) { pick(null); return@detectTapGestures }
                var ang = Math.toDegrees(atan2(d.y.toDouble(), d.x.toDouble())) + 90
                if (ang < 0) ang += 360
                var acc = 0.0
                val hit = slices.firstOrNull { acc += it.amount / total * 360; ang <= acc } ?: slices.lastOrNull()
                pick(hit?.key?.takeIf { it != current })
            }
        }) {
            val stroke = this.size.width * 0.15f
            val inset = stroke / 2 + 6.dp.toPx()
            val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            var start = -90f
            // A lone slice is a full ring, with no seam.
            val seam = if (slices.size > 1) 0.8f else 0f
            slices.forEachIndexed { i, s ->
                val sweep = (shares.at(i) * 360).toFloat()
                val sel = s.key == selected
                val dim = selected != null && !sel
                val extra = if (sel) 5.dp.toPx() else 0f
                drawArc(
                    Color(s.color).copy(alpha = if (dim) 0.3f else 1f), start + seam, (sweep - seam * 2).coerceAtLeast(0.1f), false,
                    topLeft = Offset(inset - extra, inset - extra), size = Size(arcSize.width + extra * 2, arcSize.height + extra * 2),
                    style = Stroke(stroke + extra),
                )
                start += sweep
            }
        }
        center()
    }
}

/** Thin horizontal share bar. */
@Composable
fun ShareBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val f by animateFloatAsState(fraction, tween(600), label = "share")
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Grid, size = size, cornerRadius = r)
        drawRoundRect(color, size = Size(size.width * f.coerceIn(0f, 1f), size.height), cornerRadius = r)
    }
}

/** Semicircle gauge for a ratio; full at 100 %. */
@Composable
fun Gauge(value: Float, color: Color, modifier: Modifier = Modifier) {
    val v by animateFloatAsState(value.coerceIn(0f, 1f), tween(800, easing = FastOutSlowInEasing), label = "gauge")
    Canvas(modifier) {
        val stroke = 9.dp.toPx()
        val d = min(size.width, size.height * 2) - stroke
        val tl = Offset((size.width - d) / 2, stroke / 2)
        drawArc(Grid, 180f, 180f, false, tl, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Round))
        drawArc(color, 180f, 180f * v, false, tl, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Round))
    }
}
