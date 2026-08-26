package com.hridpindo.app

import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.ble.Diurnal
import com.hridpindo.app.data.ble.HRV_ANALYSIS_VERSION
import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.HrTick
import com.hridpindo.app.data.ble.Hrv
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.ble.RrArtefact
import com.hridpindo.app.data.ble.RrIrregularity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Block 3.3 — R-R/HRV extraction.
 *
 * The HRV numbers below are computed BY HAND from the Task Force (1996)
 * definitions, not captured from a previous run of this code: a regression test
 * that only asserts what the implementation already does cannot catch a formula
 * error, and a wrong HRV number looks entirely plausible on screen.
 */
class HrvAnalysisTest {

    private val eps = 1e-6

    // ── artefact correction ─────────────────────────────────────────────────

    @Test
    fun a_clean_series_is_left_alone() {
        val r = RrArtefact.clean(listOf(800.0, 800.0, 800.0, 800.0, 800.0))
        assertEquals(5, r.rrMs.size)
        assertEquals(0, r.correctedCount)
        assertEquals(0.0, r.artefactPct, eps)
    }

    /**
     * The reason the filter is RELATIVE to a rolling median rather than absolute:
     * a regular series at 150 bpm is exercise data, not artefact. A fixed
     * threshold would flag every exercise session in the pilot.
     */
    @Test
    fun regular_series_at_any_rate_are_not_flagged() {
        assertEquals(0.0, RrArtefact.clean(List(10) { 400.0 }).artefactPct, eps)   // 150 bpm
        assertEquals(0.0, RrArtefact.clean(List(10) { 1200.0 }).artefactPct, eps)  // 50 bpm
    }

    @Test
    fun a_gradual_exercise_ramp_is_not_flagged() {
        // 800 → 640 ms over 9 beats: each step is 2.5%, far inside the limit.
        val ramp = (0 until 9).map { 800.0 - it * 20.0 }
        assertEquals(0.0, RrArtefact.clean(ramp).artefactPct, eps)
    }

    @Test
    fun implausible_intervals_are_rejected_not_smoothed() {
        val r = RrArtefact.clean(listOf(800.0, 800.0, 100.0, 800.0, 2500.0, 800.0))
        assertEquals(2, r.rejectedCount)
        assertEquals(4, r.rrMs.size)                       // dropped, not replaced
        assertEquals(100.0 * 2 / 6, r.artefactPct, eps)
    }

    @Test
    fun a_missed_beat_is_split_into_two_intervals() {
        val r = RrArtefact.clean(listOf(800.0, 800.0, 800.0, 1600.0, 800.0))
        assertEquals(1, r.splitCount)
        assertEquals(6, r.rrMs.size)                       // 1600 became 800 + 800
        assertTrue(r.rrMs.all { kotlin.math.abs(it - 800.0) < eps })
        assertEquals(100.0 * 1 / 5, r.artefactPct, eps)
    }

    @Test
    fun a_detection_covering_three_beats_is_split_into_three() {
        val r = RrArtefact.clean(listOf(600.0, 600.0, 600.0, 1800.0, 600.0))
        assertEquals(1, r.splitCount)
        assertEquals(7, r.rrMs.size)
        assertTrue(r.rrMs.all { kotlin.math.abs(it - 600.0) < eps })
    }

    @Test
    fun an_ectopic_beat_and_its_compensatory_pause_are_replaced_by_the_local_median() {
        // The classic ectopic signature: a short interval followed by a long one.
        val r = RrArtefact.clean(listOf(800.0, 800.0, 800.0, 400.0, 1200.0, 800.0))
        assertEquals(2, r.interpolatedCount)
        assertEquals(0, r.rejectedCount)
        assertEquals(6, r.rrMs.size)
        assertTrue(r.rrMs.all { kotlin.math.abs(it - 800.0) < eps })
        assertEquals(100.0 * 2 / 6, r.artefactPct, eps)
    }

    // ── time-domain HRV, hand-computed ──────────────────────────────────────

    /**
     * rr = 800, 860, 800, 860, 800 (ms)
     *   mean   = 4120/5                      = 824
     *   SDNN   = sqrt(4320/4)                = sqrt(1080) = 32.863353…
     *   RMSSD  = sqrt((60²×4)/4)             = 60
     *   pNN50  = 4 of 4 diffs exceed 50 ms   = 100 %
     *   SD1    = RMSSD/√2                    = 42.426407…
     *   SD2    = sqrt(2·1080 − 1800)         = sqrt(360) = 18.973666…
     */
    @Test
    fun hrv_metrics_match_hand_computed_values() {
        val m = Hrv.fromRaw(listOf(800.0, 860.0, 800.0, 860.0, 800.0))!!
        assertEquals(5, m.beatCount)
        assertEquals(4.12, m.windowSec, eps)
        assertEquals(824.0, m.meanRrMs, eps)
        assertEquals(kotlin.math.sqrt(1080.0), m.sdnnMs, 1e-9)
        assertEquals(60.0, m.rmssdMs, 1e-9)
        assertEquals(100.0, m.pnn50Pct, eps)
        assertEquals(60.0 / kotlin.math.sqrt(2.0), m.sd1Ms, 1e-9)
        assertEquals(kotlin.math.sqrt(360.0), m.sd2Ms, 1e-9)
        assertEquals(60_000.0 / 824.0, m.meanHr, eps)
        assertEquals(70, m.minHr)          // 60000/860 = 69.77 → slowest instant rate
        assertEquals(75, m.maxHr)          // 60000/800
        assertEquals(0.0, m.artefactPct, eps)
    }

    @Test
    fun pnn50_counts_differences_strictly_greater_than_50ms() {
        // diffs are exactly ±50 ms — the definition is ">", so none count.
        val m = Hrv.fromRaw(listOf(800.0, 850.0, 800.0, 850.0, 800.0))!!
        assertEquals(0.0, m.pnn50Pct, eps)
        assertEquals(50.0, m.rmssdMs, 1e-9)
    }

    @Test
    fun hrv_is_null_rather_than_meaningless_below_the_minimum_beat_count() {
        assertNull(Hrv.fromRaw(List(Tuning.HRV_MIN_BEATS - 1) { 800.0 }))
        assertNotNull(Hrv.fromRaw(List(Tuning.HRV_MIN_BEATS) { 800.0 }))
    }

    /**
     * The load-bearing behaviour: HRV is measured on the CORRECTED series.
     * One misdetected beat in an otherwise perfectly regular series would push a
     * naive RMSSD from 0 to ~214 ms — the kind of number that reads as a finding.
     */
    @Test
    fun hrv_is_computed_on_the_corrected_series_not_the_raw_one() {
        val raw = listOf(800.0, 800.0, 800.0, 800.0, 400.0, 800.0, 800.0, 800.0)
        val naiveRmssd = kotlin.math.sqrt(
            raw.zipWithNext { a, b -> b - a }.sumOf { it * it } / (raw.size - 1),
        )
        assertTrue("naive RMSSD should be large", naiveRmssd > 200.0)

        val m = Hrv.fromRaw(raw)!!
        assertEquals(0.0, m.rmssdMs, 1e-9)
        assertEquals(100.0 * 1 / 8, m.artefactPct, eps)
    }

    @Test
    fun every_result_carries_the_analysis_version() {
        assertEquals(HRV_ANALYSIS_VERSION, Hrv.fromRaw(List(6) { 800.0 })!!.analysisVersion)
        assertEquals(
            HRV_ANALYSIS_VERSION,
            HrRollup.perMinute(listOf(HrTick(0L, 70))).first().analysisVersion,
        )
        assertEquals(HRV_ANALYSIS_VERSION, Diurnal.split(listOf(HrTick(0L, 70)), 360).analysisVersion)
    }

    // ── irregularity counts (never a label) ─────────────────────────────────

    @Test
    fun irregular_interval_counts_travel_with_the_rule_that_produced_them() {
        val c = RrIrregularity.count(listOf(800.0, 800.0, 1200.0, 800.0))
        assertEquals(3, c.totalPairs)
        assertEquals(2, c.irregularPairs)          // 800→1200 (+50 %), 1200→800 (−33 %)
        assertEquals(100.0 * 2 / 3, c.pct, eps)
        assertTrue(c.rule.contains("20%"))
        assertTrue(c.rule.contains("R-R"))
    }

    @Test
    fun irregularity_needs_at_least_one_pair() {
        assertEquals(0, RrIrregularity.count(listOf(800.0)).totalPairs)
        assertEquals(0.0, RrIrregularity.count(emptyList()).pct, eps)
    }

    /** The rule text is a description, never a diagnosis (BLOCK3_CONTINUOUS §6). */
    @Test
    fun no_surface_here_emits_interpretive_language() {
        val banned = listOf("af", "fibrillation", "arrhythmi", "abnormal", "ischaem", "ischem")
        val rule = RrIrregularity.RULE.lowercase()
        for (word in banned) assertFalse("rule text must stay descriptive: $word", rule.contains(word))
    }

    // ── per-minute rollups ──────────────────────────────────────────────────

    private val minute = HrRollup.MINUTE_MS
    private val base = minute * 1000   // an arbitrary minute-aligned instant

    @Test
    fun rollups_bucket_ticks_by_wall_clock_minute() {
        val ticks = (0 until 60).map { HrTick(base + it * 1000L, 70) } +
            (0 until 30).map { HrTick(base + minute + it * 1000L, 90) }
        val r = HrRollup.perMinute(ticks)
        assertEquals(2, r.size)
        assertEquals(base, r[0].minuteStartMs)
        assertEquals(base + minute, r[1].minuteStartMs)
        assertEquals(70, r[0].hrMin)
        assertEquals(70, r[0].hrMax)
        assertEquals(70.0, r[0].hrMean!!, eps)
        assertEquals(90.0, r[1].hrMean!!, eps)
    }

    @Test
    fun rollup_quality_reports_how_much_of_the_minute_is_real_data() {
        // No R-R: quality falls back to sample count against the ~1 Hz rate.
        val full = HrRollup.perMinute((0 until 60).map { HrTick(base + it * 1000L, 70) })
        assertEquals(1.0, full.first().quality, eps)
        val half = HrRollup.perMinute((0 until 30).map { HrTick(base + it * 1000L, 70) })
        assertEquals(0.5, half.first().quality, eps)
    }

    @Test
    fun rollup_quality_uses_rr_coverage_when_intervals_are_present() {
        // 30 s of 800 ms intervals inside one minute → half the minute accounted for.
        val ticks = (0 until 37).map { HrTick(base + it * 800L, 75, listOf(800.0)) }
        val q = HrRollup.perMinute(ticks).first().quality
        assertEquals(37 * 800.0 / 60_000.0, q, 1e-3)
        assertTrue(q < 1.0)
    }

    @Test
    fun rollup_reports_beat_count_rmssd_and_artefact_pct_per_minute() {
        val ticks = (0 until 10).map { HrTick(base + it * 1000L, 75, listOf(800.0)) } +
            listOf(HrTick(base + 11_000L, 75, listOf(100.0)))     // one implausible
        val r = HrRollup.perMinute(ticks).first()
        assertEquals(10, r.beatCount)                 // the rejected one is not a beat
        assertEquals(0.0, r.rmssdMs!!, 1e-9)          // the ten survivors are identical
        assertEquals(100.0 * 1 / 11, r.artefactPct, eps)
    }

    @Test
    fun accelerometer_columns_stay_null_until_stage_3_2_fills_them() {
        val r = HrRollup.perMinute(listOf(HrTick(base, 70))).first()
        assertNull(r.activityCounts)
        assertNull(r.posture)
    }

    // ── lowest sustained HR (the resting-HR trend input) ─────────────────────

    private fun rollup(minuteIndex: Long, hr: Double) = MinuteRollup(
        minuteStartMs = base + minuteIndex * minute,
        hrMin = hr.toInt(), hrMean = hr, hrMax = hr.toInt(),
        beatCount = 60, rmssdMs = 0.0, artefactPct = 0.0, quality = 1.0,
    )

    @Test
    fun lowest_sustained_hr_takes_the_quietest_contiguous_window() {
        val rollups = listOf(
            rollup(0, 90.0), rollup(1, 60.0), rollup(2, 58.0),
            rollup(3, 56.0), rollup(4, 58.0), rollup(5, 60.0), rollup(6, 95.0),
        )
        // minutes 1..5 mean = (60+58+56+58+60)/5 = 58.4
        assertEquals(58.4, HrRollup.lowestSustainedHr(rollups, windowMin = 5)!!, eps)
    }

    /** A gap must break the window — otherwise a sleep gap reads as a low resting rate. */
    @Test
    fun lowest_sustained_hr_will_not_bridge_a_gap() {
        val rollups = listOf(
            rollup(0, 50.0), rollup(1, 50.0),
            rollup(9, 50.0), rollup(10, 50.0), rollup(11, 50.0),
        )
        assertNull(HrRollup.lowestSustainedHr(rollups, windowMin = 5))
        assertEquals(50.0, HrRollup.lowestSustainedHr(rollups, windowMin = 3)!!, eps)
    }

    @Test
    fun lowest_sustained_hr_needs_enough_minutes() {
        assertNull(HrRollup.lowestSustainedHr(listOf(rollup(0, 60.0)), windowMin = 5))
    }

    // ── nocturnal vs daytime ────────────────────────────────────────────────

    @Test
    fun local_hour_applies_the_utc_offset() {
        assertEquals(0, Diurnal.localHourOfDay(0L, 0))
        assertEquals(6, Diurnal.localHourOfDay(0L, 360))    // Bangladesh, UTC+6
        assertEquals(19, Diurnal.localHourOfDay(0L, -300))  // UTC−5, wraps to the day before
    }

    @Test
    fun the_night_window_wraps_past_midnight() {
        assertTrue(Diurnal.isNight(23, 22, 6))
        assertTrue(Diurnal.isNight(0, 22, 6))
        assertFalse(Diurnal.isNight(6, 22, 6))     // end hour is exclusive
        assertFalse(Diurnal.isNight(21, 22, 6))
        assertTrue(Diurnal.isNight(3, 0, 6))       // non-wrapping window still works
        assertFalse(Diurnal.isNight(6, 0, 6))
    }

    @Test
    fun split_separates_night_and_day_and_states_the_window_it_used() {
        val dayBase = 86_400_000L * 20_000            // a UTC midnight
        val offset = 360                              // UTC+6 → local = UTC hour + 6
        val nightTick = HrTick(dayBase + 20 * 3_600_000L, 52)   // local 02:00
        val dayTick = HrTick(dayBase + 8 * 3_600_000L, 92)      // local 14:00
        val d = Diurnal.split(listOf(nightTick, dayTick), offset)

        assertEquals(52.0, d.nightMeanHr!!, eps)
        assertEquals(1, d.nightSamples)
        assertEquals(92.0, d.dayMeanHr!!, eps)
        assertEquals(1, d.daySamples)
        // The window travels with the number — a reader cannot judge one without it.
        assertEquals(Tuning.NIGHT_START_HOUR, d.nightStartHour)
        assertEquals(Tuning.NIGHT_END_HOUR, d.nightEndHour)
        assertEquals(offset, d.utcOffsetMinutes)
    }

    @Test
    fun split_returns_nulls_rather_than_zeros_for_an_empty_half() {
        val d = Diurnal.split(listOf(HrTick(86_400_000L * 20_000 + 8 * 3_600_000L, 92)), 360)
        assertNull(d.nightMeanHr)
        assertNull(d.nightMinHr)
        assertEquals(0, d.nightSamples)
    }
}
