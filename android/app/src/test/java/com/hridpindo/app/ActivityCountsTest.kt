package com.hridpindo.app

import com.hridpindo.app.data.ble.ActivityCounts
import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.ble.PmdProtocol
import com.hridpindo.app.data.ble.WearInsights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Defect **C35** — `activityCounts` was never populated, so `quietLevel()` was
 * null in every wear and `WearInsights.recovery()` could never return a value.
 *
 * The existing `WearInsightsTest` stayed green throughout because it supplies
 * counts by hand. These tests cover the **wiring** instead: that counts are
 * produced from accelerometer samples at all, that a missing signal stays
 * distinguishable from a measured-still one, and — the regression that matters —
 * that automatic recovery is reachable once they are present.
 */
class ActivityCountsTest {

    private val t0 = 1_700_000_000_000L / HrRollup.MINUTE_MS * HrRollup.MINUTE_MS

    /** Still: gravity only. `sqrt(0+0+1000^2)` milli-g = 1 g, deviation 0. */
    private fun still(n: Int) = List(n) { PmdProtocol.AccSample(0, 0, 1000) }

    /** Moving: alternating ±400 milli-g on x, so |‖a‖ − 1g| is clearly non-zero. */
    private fun moving(n: Int) =
        List(n) { PmdProtocol.AccSample(if (it % 2 == 0) 400 else -400, 0, 1000) }

    @Test
    fun still_minute_scores_far_below_a_moving_one() {
        val acc = ActivityCounts.Accumulator()
        acc.add(still(1500), t0, 25)
        acc.add(moving(1500), t0 + HrRollup.MINUTE_MS, 25)
        val counts = acc.snapshot()
        assertEquals(2, counts.size)
        val quiet = counts.getValue(t0)
        val busy = counts.getValue(t0 + HrRollup.MINUTE_MS)
        assertTrue("still should be ~0, was $quiet", quiet < 0.01)
        assertTrue("moving ($busy) must exceed still ($quiet)", busy > quiet * 10)
    }

    /** A partial minute must not read as quiet — this is why the count is a mean. */
    @Test
    fun a_partial_minute_is_not_mistaken_for_a_still_one() {
        val full = ActivityCounts.Accumulator().apply { add(moving(1500), t0, 25) }
        val partial = ActivityCounts.Accumulator().apply { add(moving(200), t0, 25) }
        assertEquals(
            "same movement, different sample count, must give the same count",
            full.snapshot().getValue(t0),
            partial.snapshot().getValue(t0),
            1e-9,
        )
    }

    /** Too few samples is "unknown", not "still". */
    @Test
    fun a_minute_with_too_few_samples_is_omitted_rather_than_zeroed() {
        val acc = ActivityCounts.Accumulator()
        acc.add(moving(ActivityCounts.MIN_SAMPLES_PER_MINUTE - 1), t0, 25)
        assertTrue(acc.snapshot().isEmpty())
    }

    /** Missing accelerometer minutes stay null: null means unavailable, 0.0 means still. */
    @Test
    fun attach_leaves_unmeasured_minutes_null_not_zero() {
        val rollups = (0 until 3).map {
            MinuteRollup(
                minuteStartMs = t0 + it * HrRollup.MINUTE_MS,
                hrMin = 60, hrMean = 62.0, hrMax = 64, beatCount = 60,
                rmssdMs = 30.0, artefactPct = 0.0, quality = 1.0,
            )
        }
        val out = ActivityCounts.attach(rollups, mapOf(t0 to 0.5))
        assertEquals(0.5, out[0].activityCounts!!, 1e-9)
        assertNull("minute with no accelerometer data must stay null", out[1].activityCounts)
        assertNull(out[2].activityCounts)
    }

    /**
     * The C35 regression itself: with counts absent, `recovery()` returns null for
     * a textbook recovery; with counts present, it returns a value. Measured over
     * 98 real wears this was 0 recoveries vs 15 (TRAINING_PLAN §3.0).
     */
    @Test
    fun recovery_is_unreachable_without_counts_and_reachable_with_them() {
        fun minute(i: Int, hr: Double, act: Double?) = MinuteRollup(
            minuteStartMs = t0 + i * HrRollup.MINUTE_MS,
            hrMin = (hr - 2).toInt(), hrMean = hr, hrMax = (hr + 2).toInt(),
            beatCount = 60, rmssdMs = 30.0, artefactPct = 0.0, quality = 1.0,
            activityCounts = act,
        )
        // 20 quiet minutes, 10 of effort, then quiet again: a clean recovery.
        fun wear(withCounts: Boolean) =
            (0 until 20).map { minute(it, 60.0, if (withCounts) 0.01 else null) } +
                (20 until 30).map { minute(it, 100.0, if (withCounts) 5.0 else null) } +
                (30 until 40).map { minute(it, 62.0, if (withCounts) 0.01 else null) }

        val without = wear(false)
        val boutsWithout = WearInsights.bouts(without)
        assertTrue("a bout is still found on rate alone", boutsWithout.isNotEmpty())
        assertNull(
            "C35: with no counts, quietLevel() is null so recovery() cannot return",
            WearInsights.recovery(without, boutsWithout.first()),
        )

        val with = wear(true)
        val boutsWith = WearInsights.bouts(with)
        assertTrue(boutsWith.isNotEmpty())
        val rec = WearInsights.recovery(with, boutsWith.first())
        assertNotNull("with counts present, recovery must be reachable", rec)
        assertTrue("recovery should be a fall in rate", rec!!.dropBpm > 0)
    }

    /** Counts must survive the summary path that writes `hr_minute_rollups`. */
    @Test
    fun counts_reach_the_rollup_rows_that_get_persisted() {
        val ticks = (0 until 5).flatMap { m ->
            (0 until 60).map {
                com.hridpindo.app.data.ble.HrTick(
                    tMs = t0 + m * HrRollup.MINUTE_MS + it * 1000L,
                    hr = 70,
                    rrMs = listOf(857.0),
                )
            }
        }
        val counts = mapOf(t0 to 0.02, t0 + HrRollup.MINUTE_MS to 3.5)
        val r = com.hridpindo.app.data.ble.ContinuousSummary.build(
            "s1", ticks, utcOffsetMinutes = 360, activityByMinute = counts,
        )
        val byMinute = r.rollups.associateBy { it.minuteStartMs }
        assertEquals(0.02, byMinute.getValue(t0).activityCounts!!, 1e-9)
        assertEquals(3.5, byMinute.getValue(t0 + HrRollup.MINUTE_MS).activityCounts!!, 1e-9)
        assertNull(byMinute.getValue(t0 + 2 * HrRollup.MINUTE_MS).activityCounts)
    }
}
