package com.hridpindo.app.data

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure math/layout helpers for the AI-chat TrendChart — a 1:1 port of the web
 * `src/lib/chartMath.js` so both clients lay charts out identically. Kept free
 * of Compose/Android imports so it is unit-testable.
 */
object ChartMath {

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** Round a rough step up to a "nice" 1/2/5×10ⁿ value. */
    fun niceStep(rough: Double): Double {
        if (!rough.isFinite() || rough <= 0) return 1.0
        val pow = 10.0.pow(floor(log10(rough)))
        val r = rough / pow
        val f = if (r <= 1) 1.0 else if (r <= 2) 2.0 else if (r <= 5) 5.0 else 10.0
        return f * pow
    }

    /** Nice-rounded tick values spanning [min, max] (inclusive of padded bounds). */
    fun niceTicks(minIn: Double, maxIn: Double, count: Int = 4): List<Double> {
        var min = minIn
        var max = maxIn
        if (!min.isFinite() || !max.isFinite()) return listOf(0.0, 1.0)
        if (min > max) { val t = min; min = max; max = t }
        if (min == max) { min -= 1; max += 1 }
        val step = niceStep((max - min) / count)
        val lo = floor(min / step) * step
        val hi = ceil(max / step) * step
        val ticks = mutableListOf<Double>()
        var v = lo
        while (v <= hi + step / 2) {
            ticks.add((v * 1000).roundToInt() / 1000.0)
            v += step
        }
        return ticks
    }

    /** Ordered union of every series' x labels, preserving first-seen order. */
    fun unionXLabels(series: List<ChartSeries>): List<String> {
        val seen = LinkedHashSet<String>()
        for (s in series) for (p in s.points) seen.add(p.x)
        return seen.toList()
    }

    /** Which x indices get an axis label (first + last always included). */
    fun xTickIndices(n: Int, maxTicks: Int = 6): List<Int> {
        if (n <= 0) return emptyList()
        if (n <= maxTicks) return (0 until n).toList()
        val step = ceil((n - 1).toDouble() / (maxTicks - 1)).toInt()
        val idx = mutableListOf<Int>()
        var i = 0
        while (i < n - 1) { idx.add(i); i += step }
        idx.add(n - 1)
        return idx
    }

    /** "2026-06-25…" → "25 Jun"; other labels pass through (truncated). */
    fun shortLabel(x: String): String {
        val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(x)
        if (m != null) {
            val mon = MONTHS.getOrNull(m.groupValues[2].toInt() - 1)
            if (mon != null) return "${m.groupValues[3].toInt()} $mon"
        }
        return if (x.length > 11) "${x.take(10)}…" else x
    }

    /** Axis label for a y tick: "1.5k" past 1000, trimmed decimals below. */
    fun yLabel(v: Double): String = when {
        abs(v) >= 1000 -> "${(v / 100).roundToInt() / 10.0}k"
        v == floor(v) -> v.toLong().toString()
        else -> ((v * 100).roundToInt() / 100.0).toString()
    }
}
