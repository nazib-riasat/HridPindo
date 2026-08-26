package com.hridpindo.app

import com.hridpindo.app.data.ble.HrSessionStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HrSessionStatsTest {

    @Test
    fun empty_summary_is_all_null() {
        val s = HrSessionStats().summary()
        assertEquals(0, s.count)
        assertNull(s.min)
        assertNull(s.avg)
        assertNull(s.max)
    }

    @Test
    fun accumulates_min_avg_max_and_rr() {
        val st = HrSessionStats()
        st.add(1_000, 80, 1)
        st.add(2_000, 100, 2)
        st.add(3_000, 90, 0)
        val s = st.summary()
        assertEquals(3, s.count)
        assertEquals(80, s.min!!)
        assertEquals(100, s.max!!)
        assertEquals(90.0, s.avg!!, 0.001)
        assertEquals(3, s.rrCount)
    }

    @Test
    fun ignores_nonpositive_hr() {
        val st = HrSessionStats()
        st.add(1_000, 0, 0)
        st.add(2_000, -5, 0)
        assertEquals(0, st.summary().count)
    }

    @Test
    fun zone_time_integrates_one_second_ticks() {
        val st = HrSessionStats(targetLow = 90, targetHigh = 110)
        var t = 0L
        // 3 s below, 4 s in, 2 s above (1 Hz stream; first sample counts 1 s).
        repeat(3) { st.add(t, 80, 0); t += 1000 }
        repeat(4) { st.add(t, 100, 0); t += 1000 }
        repeat(2) { st.add(t, 120, 0); t += 1000 }
        val s = st.summary()
        assertEquals(3, s.belowZoneSec)
        assertEquals(4, s.inZoneSec)
        assertEquals(2, s.aboveZoneSec)
    }

    /**
     * Regression: a real strap does NOT notify on exact 1000 ms boundaries — the gap
     * follows the negotiated BLE connection interval (~937 ms here) plus jitter. The
     * original code truncated each gap with toInt(), so every sub-second gap scored
     * 0 s and a whole session reported ~1 s in zone. Both existing zone tests used
     * exact 1000 ms ticks, which is precisely why they never caught it.
     */
    @Test
    fun zone_time_survives_sub_second_jitter() {
        val st = HrSessionStats(targetLow = 90, targetHigh = 110)
        var t = 0L
        repeat(60) { st.add(t, 100, 0); t += 937 }   // ~56 s of in-zone walking
        val sec = st.summary().inZoneSec
        assertTrue("expected ~56 s in zone, got $sec", sec in 54..58)
    }

    /** Mixed jitter either side of 1 s must not bias the total either way. */
    @Test
    fun zone_time_unbiased_under_two_sided_jitter() {
        val st = HrSessionStats(targetLow = 90, targetHigh = 110)
        val gaps = listOf(880L, 1120L, 950L, 1050L, 990L, 1010L)  // mean exactly 1000
        var t = 0L
        repeat(10) { gaps.forEach { g -> st.add(t, 100, 0); t += g } }
        assertEquals(60, st.summary().inZoneSec)  // 1000 ms seed + 59 gaps ≈ 60 s
    }

    @Test
    fun zone_time_caps_reconnect_gaps() {
        val st = HrSessionStats(targetLow = 90, targetHigh = 110)
        st.add(0, 100, 0)
        st.add(60_000, 100, 0) // 60 s dropout → capped at 5 s, not 60
        assertEquals(1 + 5, st.summary().inZoneSec)
    }
}
