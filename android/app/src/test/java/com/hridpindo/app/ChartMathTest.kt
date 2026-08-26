package com.hridpindo.app

import com.hridpindo.app.data.ChartMath
import com.hridpindo.app.data.ChartPoint
import com.hridpindo.app.data.ChartSeries
import org.junit.Assert.assertEquals
import org.junit.Test

/** Mirrors the web `chartMath.js` behaviour so both clients lay charts out identically. */
class ChartMathTest {

    @Test
    fun niceStep_rounds_to_1_2_5_powers() {
        assertEquals(1.0, ChartMath.niceStep(0.8), 1e-9)
        assertEquals(2.0, ChartMath.niceStep(1.4), 1e-9)
        assertEquals(5.0, ChartMath.niceStep(3.7), 1e-9)
        assertEquals(10.0, ChartMath.niceStep(7.2), 1e-9)
        assertEquals(50.0, ChartMath.niceStep(34.0), 1e-9)
        assertEquals(1.0, ChartMath.niceStep(0.0), 1e-9)     // degenerate → 1
        assertEquals(1.0, ChartMath.niceStep(-3.0), 1e-9)
    }

    @Test
    fun niceTicks_spans_range_with_nice_bounds() {
        val ticks = ChartMath.niceTicks(72.0, 128.0, 4)
        assertEquals(60.0, ticks.first(), 1e-9)
        assertEquals(140.0, ticks.last(), 1e-9)
        assertEquals(listOf(60.0, 80.0, 100.0, 120.0, 140.0), ticks)
    }

    @Test
    fun niceTicks_handles_equal_and_swapped_bounds() {
        val equal = ChartMath.niceTicks(5.0, 5.0, 4)
        assertEquals(4.0, equal.first(), 1e-9)
        assertEquals(6.0, equal.last(), 1e-9)
        val swapped = ChartMath.niceTicks(10.0, 2.0, 4)
        assertEquals(swapped, ChartMath.niceTicks(2.0, 10.0, 4))
    }

    @Test
    fun unionXLabels_preserves_first_seen_order() {
        val s1 = ChartSeries("a", listOf(ChartPoint("2026-07-01", 1.0), ChartPoint("2026-07-02", 2.0)))
        val s2 = ChartSeries("b", listOf(ChartPoint("2026-07-02", 3.0), ChartPoint("2026-07-03", 4.0)))
        assertEquals(listOf("2026-07-01", "2026-07-02", "2026-07-03"), ChartMath.unionXLabels(listOf(s1, s2)))
    }

    @Test
    fun xTickIndices_always_includes_first_and_last() {
        assertEquals(listOf(0, 1, 2), ChartMath.xTickIndices(3, 6))
        val thinned = ChartMath.xTickIndices(20, 6)
        assertEquals(0, thinned.first())
        assertEquals(19, thinned.last())
        assert(thinned.size <= 7)
        assertEquals(emptyList<Int>(), ChartMath.xTickIndices(0, 6))
    }

    @Test
    fun shortLabel_formats_iso_dates_and_truncates() {
        assertEquals("25 Jun", ChartMath.shortLabel("2026-06-25"))
        assertEquals("1 Jan", ChartMath.shortLabel("2026-01-01 08:12"))
        assertEquals("Week 3", ChartMath.shortLabel("Week 3"))
        assertEquals("abcdefghij…", ChartMath.shortLabel("abcdefghijkl"))
    }

    @Test
    fun yLabel_abbreviates_thousands() {
        assertEquals("1.5k", ChartMath.yLabel(1500.0))
        assertEquals("120", ChartMath.yLabel(120.0))
        assertEquals("0.5", ChartMath.yLabel(0.5))
    }
}
