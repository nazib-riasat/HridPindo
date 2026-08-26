package com.hridpindo.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hridpindo.app.data.ChartMath
import com.hridpindo.app.data.ChartSpec
import com.hridpindo.app.ui.theme.HpTheme

/**
 * TrendChart — native Compose port of the web `TrendChart.jsx`. Renders a
 * ChartSpec emitted by the gemini-chat agent's `render_chart` tool inside a
 * chat bubble: line trends or grouped bars, nice-rounded y ticks, thinned x
 * labels, legend for multi-series. Pure Canvas — no chart dependency.
 */
@Composable
fun TrendChart(spec: ChartSpec, modifier: Modifier = Modifier) {
    val series = spec.series.filter { it.points.isNotEmpty() }
    if (series.isEmpty()) return
    val c = HpTheme.colors
    // Same palette order as the web COLORS array (accent, danger, warning, success, accent-ink).
    val palette = listOf(c.accent, c.alert, c.warn, c.good, c.accentInk)

    Column(
        modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.surface)
            .border(1.dp, c.border, RoundedCornerShape(12.dp))
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                spec.title,
                color = c.ink,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
            if (!spec.y_label.isNullOrBlank()) {
                Spacer(Modifier.width(6.dp))
                Text("(${spec.y_label})", color = c.ink3, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (series.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                series.forEachIndexed { i, s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(10.dp).clip(RoundedCornerShape(3.dp))
                                .background(palette[i % palette.size]),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(s.name, color = c.ink2, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        ChartCanvas(spec, palette)
    }
}

@Composable
private fun ChartCanvas(spec: ChartSpec, palette: List<Color>) {
    val c = HpTheme.colors
    val series = spec.series.filter { it.points.isNotEmpty() }
    val isBar = spec.type == "bar"

    val labels = ChartMath.unionXLabels(series)
    val xIndex = labels.withIndex().associate { (i, x) -> x to i }
    val n = labels.size

    val allY = series.flatMap { s -> s.points.map { it.y } }.filter { it.isFinite() }
    if (allY.isEmpty()) return
    var yMin = allY.min()
    val yMax = allY.max()
    if (isBar) yMin = minOf(0.0, yMin) // bars grow from zero
    val ticks = ChartMath.niceTicks(yMin, yMax, 4)
    val lo = ticks.first()
    val hi = ticks.last()
    val rng = (hi - lo).takeIf { it != 0.0 } ?: 1.0
    val tickIdx = ChartMath.xTickIndices(n, 6)

    val measurer = rememberTextMeasurer()
    val axisStyle = TextStyle(color = c.ink3, fontSize = 10.sp)
    val density = LocalDensity.current

    Canvas(Modifier.fillMaxWidth().aspectRatio(2f)) {
        val padL = with(density) { 40.dp.toPx() }
        val padR = with(density) { 8.dp.toPx() }
        val padT = with(density) { 8.dp.toPx() }
        val padB = with(density) { 22.dp.toPx() }
        val plotW = size.width - padL - padR
        val plotH = size.height - padT - padB
        fun yPos(v: Double) = (padT + plotH - ((v - lo) / rng) * plotH).toFloat()
        fun xPos(i: Int) = if (n == 1) padL + plotW / 2 else (padL + (i.toDouble() / (n - 1)) * plotW).toFloat()

        // Horizontal gridlines + y tick labels.
        ticks.forEach { tval ->
            val y = yPos(tval)
            drawLine(
                color = c.border.copy(alpha = if (tval == lo) 1f else 0.6f),
                start = Offset(padL, y), end = Offset(size.width - padR, y), strokeWidth = 1f,
            )
            val layout = measurer.measure(ChartMath.yLabel(tval), axisStyle)
            drawText(layout, topLeft = Offset(padL - layout.size.width - 6f, y - layout.size.height / 2f))
        }
        // X labels (thinned).
        tickIdx.forEach { i ->
            val layout = measurer.measure(ChartMath.shortLabel(labels[i]), axisStyle)
            val x = (xPos(i) - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
            drawText(layout, topLeft = Offset(x, padT + plotH + 6f))
        }

        if (isBar) {
            val slotW = plotW / maxOf(n, 1)
            val groupW = slotW * 0.72f
            val barW = maxOf(2f, groupW / series.size)
            series.forEachIndexed { si, s ->
                val color = palette[si % palette.size]
                s.points.forEach { p ->
                    val i = xIndex[p.x] ?: return@forEach
                    if (!p.y.isFinite()) return@forEach
                    val cx = xPos(i) - groupW / 2 + si * barW
                    val y0 = yPos(maxOf(0.0, lo))
                    val y1 = yPos(p.y)
                    drawRect(
                        color = color.copy(alpha = 0.85f),
                        topLeft = Offset(cx, minOf(y0, y1)),
                        size = Size(barW - 1f, maxOf(1.5f, kotlin.math.abs(y0 - y1))),
                    )
                }
            }
        } else {
            series.forEachIndexed { si, s ->
                val color = palette[si % palette.size]
                val pts = s.points.mapNotNull { p ->
                    val i = xIndex[p.x] ?: return@mapNotNull null
                    if (!p.y.isFinite()) return@mapNotNull null
                    Offset(xPos(i), yPos(p.y))
                }
                if (pts.size > 1) {
                    val path = Path().apply {
                        moveTo(pts[0].x, pts[0].y)
                        for (k in 1 until pts.size) lineTo(pts[k].x, pts[k].y)
                    }
                    drawPath(
                        path, color = color,
                        style = Stroke(width = with(density) { 2.2.dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                if (pts.size <= 40) {
                    pts.forEach { drawCircle(color = color, radius = with(density) { 3.dp.toPx() }, center = it) }
                }
            }
        }
    }
}
