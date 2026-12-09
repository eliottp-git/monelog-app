package com.monelog.app.ui.analytics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.ui.theme.Muted
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

private val Grid = Color(0x22FFFFFF)

/** A round number at or above [v], for the top of an axis. */
fun niceMax(v: Double): Double {
    if (v <= 0) return 1.0
    val p = 10.0.pow(kotlin.math.floor(log10(v)))
    val m = v / p
    // Tops that split into 4 round steps.
    val n = listOf(1.0, 1.2, 1.6, 2.0, 2.4, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0).first { m <= it + 1e-9 }
    return n * p
}

/** Grows from 0 to 1 whenever [key] changes, for entry animations. */
@Composable
fun rememberGrow(key: Any?): Float {
    val a = remember { Animatable(0f) }
    LaunchedEffect(key) { a.snapTo(0f); a.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
    return a.value
}

private fun TextMeasurer.label(scope: androidx.compose.ui.graphics.drawscope.DrawScope, text: String, x: Float, y: Float, color: Color = Muted, size: Int = 10, center: Boolean = true) {
    val l = measure(text, TextStyle(color = color, fontSize = size.sp))
    scope.drawText(l, topLeft = Offset(if (center) x - l.size.width / 2f else x, y))
}

/**
 * Bars per bucket. With [stacks] each bar is split by series (bottom to top); otherwise it is one
 * colour. [second] draws a thinner bar beside each one (income vs expenses). Tapping picks a bar.
 */
@Composable
fun BarChart(
    labels: List<String>,
    values: List<Double>,
    color: Color,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    axis: (Double) -> String,
    modifier: Modifier = Modifier,
    height: Dp = 190.dp,
    stacks: List<List<Pair<Color, Double>>>? = null,
    second: List<Double>? = null,
    secondColor: Color = Color.White,
    average: Double? = null,
) {
    val tm = rememberTextMeasurer()
    val grow = rememberGrow(values.hashCode() + (second?.hashCode() ?: 0))
    val top = niceMax(max(values.maxOrNull() ?: 0.0, second?.maxOrNull() ?: 0.0))
    Canvas(
        modifier.fillMaxWidth().height(height).pointerInput(labels.size) {
            detectTapGestures { p ->
                val left = 44.dp.toPx()
                val w = (size.width - left) / labels.size.coerceAtLeast(1)
                val i = ((p.x - left) / w).toInt()
                onSelect(if (i in labels.indices && i != selected) i else null)
            }
        }
    ) {
        val left = 44.dp.toPx()
        val bottom = size.height - 18.dp.toPx()
        val chartH = bottom - 8.dp.toPx()
        // Grid and axis labels
        for (k in 0..4) {
            val y = bottom - chartH * k / 4f
            drawLine(Grid, Offset(left, y), Offset(size.width, y), 1f)
            tm.label(this, axis(top * k / 4), 0f, y - 7.dp.toPx(), center = false)
        }
        val n = labels.size.coerceAtLeast(1)
        val slot = (size.width - left) / n
        val barW = min(slot * (if (second != null) 0.36f else 0.62f), 26.dp.toPx())
        val radius = CornerRadius(min(barW / 2, 6.dp.toPx()))
        val every = ceil(n / 7.0).toInt().coerceAtLeast(1)
        values.forEachIndexed { i, v ->
            val cx = left + slot * i + slot / 2
            val dim = selected != null && selected != i
            val alpha = if (dim) 0.35f else 1f
            val x0 = if (second != null) cx - barW - 1.dp.toPx() else cx - barW / 2
            val st = stacks?.getOrNull(i)
            if (st != null) {
                // One bar with rounded top corners, cut into flat segments.
                val total = (st.sumOf { it.second } / top * chartH * grow).toFloat()
                if (total > 0f) {
                    val r = CornerRadius(min(barW / 4, 4.dp.toPx()))
                    val clip = Path().apply {
                        addRoundRect(RoundRect(Rect(Offset(x0, bottom - total), Size(barW, total)),
                            topLeft = r, topRight = r, bottomLeft = CornerRadius.Zero, bottomRight = CornerRadius.Zero))
                    }
                    clipPath(clip) {
                        var y = bottom
                        st.forEach { (c, a) ->
                            val h = (a / top * chartH * grow).toFloat()
                            if (h > 0f) { drawRect(c.copy(alpha = alpha), Offset(x0, y - h), Size(barW, h + 0.5f)); y -= h }
                        }
                    }
                }
            } else {
                val h = (v / top * chartH * grow).toFloat()
                if (h > 0) drawRoundRect(color.copy(alpha = alpha), Offset(x0, bottom - h), Size(barW, h), radius)
            }
            second?.getOrNull(i)?.let { s2 ->
                val h = (s2 / top * chartH * grow).toFloat()
                if (h > 0) drawRoundRect(secondColor.copy(alpha = alpha), Offset(cx + 1.dp.toPx(), bottom - h), Size(barW, h), radius)
            }
            if (i % every == 0 || i == selected) tm.label(this, labels[i], cx, bottom + 4.dp.toPx(), if (i == selected) Color.White else Muted)
        }
        average?.takeIf { it > 0 }?.let { a ->
            val y = bottom - (a / top * chartH).toFloat()
            drawLine(Color.White.copy(alpha = 0.55f), Offset(left, y), Offset(size.width, y), 1.5f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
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
    val grow = rememberGrow(slices.map { it.key to it.amount }.hashCode())
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size).pointerInput(slices) {
            detectTapGestures { p ->
                val c = Offset(this.size.width / 2f, this.size.height / 2f)
                val d = p - c
                val r = sqrt(d.x * d.x + d.y * d.y)
                if (r < this.size.width * 0.28f || r > this.size.width / 2f) { onSelect(null); return@detectTapGestures }
                var ang = Math.toDegrees(atan2(d.y.toDouble(), d.x.toDouble())) + 90
                if (ang < 0) ang += 360
                var acc = 0.0
                for (s in slices) {
                    acc += s.amount / total * 360
                    if (ang <= acc) { onSelect(if (s.key == selected) null else s.key); break }
                }
            }
        }) {
            val stroke = this.size.width * 0.15f
            val inset = stroke / 2 + 6.dp.toPx()
            val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            var start = -90f
            slices.forEach { s ->
                val sweep = (s.amount / total * 360 * grow).toFloat()
                val sel = s.key == selected
                val dim = selected != null && !sel
                val extra = if (sel) 5.dp.toPx() else 0f
                drawArc(
                    Color(s.color).copy(alpha = if (dim) 0.3f else 1f), start + 0.8f, (sweep - 1.6f).coerceAtLeast(0.1f), false,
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
        drawArc(Grid, 180f, 180f, false, tl, Size(d, d), style = Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        drawArc(color, 180f, 180f * v, false, tl, Size(d, d), style = Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}
