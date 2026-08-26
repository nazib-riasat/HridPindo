package com.hridpindo.app

import com.hridpindo.app.data.ble.ContinuousSummary
import com.hridpindo.app.data.ble.Hrv
import com.hridpindo.app.data.ble.PhonelessRecording
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Block 3.8b — importing a wear the strap recorded on its own.
 *
 * The whole point of this conversion is that nothing downstream should be able to
 * tell the difference between a phoneless wear and a live one, so these tests
 * check the seam by running the converted output through the real pipeline rather
 * than by inspecting the intermediate list.
 */
class PhonelessRecordingTest {

    private val start = 1_800_000_000_000L

    // ── R-R: the intervals are the clock ────────────────────────────────────

    @Test
    fun beat_times_are_reconstructed_by_cumulative_sum() {
        val ticks = PhonelessRecording.toTicks(listOf(800, 800, 1000), start)
        assertEquals(listOf(start + 800, start + 1600, start + 2600), ticks.map { it.tMs })
    }

    @Test
    fun each_tick_carries_its_own_interval_so_hrv_sees_a_live_shaped_wear() {
        val ticks = PhonelessRecording.toTicks(listOf(800, 860, 800, 860, 800), start)
        assertTrue(ticks.all { it.rrMs.size == 1 })
        assertEquals(listOf(800.0, 860.0, 800.0, 860.0, 800.0), ticks.flatMap { it.rrMs })
    }

    @Test
    fun heart_rate_is_derived_from_the_interval() {
        val ticks = PhonelessRecording.toTicks(listOf(1000, 500), start)
        assertEquals(60, ticks[0].hr)     // 60000/1000
        assertEquals(120, ticks[1].hr)    // 60000/500
    }

    @Test
    fun a_zero_interval_is_a_dropout_and_is_skipped_not_counted_as_a_beat() {
        val ticks = PhonelessRecording.toTicks(listOf(800, 0, 800), start)
        assertEquals(2, ticks.size)
        // …and time does not advance across the dropout, because no beat occurred.
        assertEquals(listOf(start + 800, start + 1600), ticks.map { it.tMs })
    }

    /** The seam that matters: converted output must feed the real pipeline. */
    @Test
    fun an_imported_wear_summarises_exactly_like_a_live_one() {
        val rr = List(600) { 1000 }   // 10 minutes at 60 bpm
        val ticks = PhonelessRecording.toTicks(rr, start)
        val summary = ContinuousSummary.build("phoneless-1", ticks, utcOffsetMinutes = 360)
        // 11, not 10: rollups bucket by WALL-CLOCK minute, and the first beat
        // lands at start+1 s, so a 600-second wear touches eleven minutes — the
        // last of them holding a single beat. That is correct behaviour for a
        // wear that does not begin exactly on a minute boundary, which is every
        // real wear.
        assertEquals(11, summary.rollups.size)
        val f = summary.features!!
        assertEquals(60.0, f.meanHr!!, 0.5)
        assertEquals(600, f.beatCount)
        assertNotNull(f.sdnn)
        assertNotNull(f.rmssd)
    }

    @Test
    fun hrv_works_on_a_phoneless_wear_which_is_the_reason_to_record_rr() {
        val ticks = PhonelessRecording.toTicks(listOf(800, 860, 800, 860, 800, 860), start)
        val m = Hrv.fromRaw(ticks.flatMap { it.rrMs })
        assertNotNull("R-R recording must still yield HRV", m)
        assertEquals(60.0, m!!.rmssdMs, 1e-9)
    }

    // ── HR fallback: honest about what it cannot give ───────────────────────

    @Test
    fun an_hr_recording_spaces_ticks_by_the_recording_interval() {
        val ticks = PhonelessRecording.toTicks(listOf(60, 61, 62), start, intervalSec = 5, isRrSeries = false)
        assertEquals(listOf(start, start + 5000, start + 10000), ticks.map { it.tMs })
        assertEquals(listOf(60, 61, 62), ticks.map { it.hr })
    }

    /**
     * The load-bearing property of the HR fallback: it carries NO intervals, so
     * HRV comes back null rather than as a number invented from an averaged rate.
     * Fabricating intervals here would produce entirely plausible, entirely
     * fictional RMSSD — the worst failure mode in a measurement system.
     */
    @Test
    fun an_hr_recording_yields_no_hrv_rather_than_fabricated_hrv() {
        val ticks = PhonelessRecording.toTicks(List(60) { 60 }, start, isRrSeries = false)
        assertTrue(ticks.all { it.rrMs.isEmpty() })
        assertNull(Hrv.fromRaw(ticks.flatMap { it.rrMs }))

        val summary = ContinuousSummary.build("hr-only", ticks, utcOffsetMinutes = 360)
        assertTrue(summary.rollups.isNotEmpty())          // HR rollups still work
        assertNull(summary.features?.rmssd)               // but HRV does not
        assertEquals(0, summary.beatCount)
    }

    // ── duration + clock honesty ────────────────────────────────────────────

    @Test
    fun duration_is_the_summed_intervals_for_rr_and_the_span_for_hr() {
        assertEquals(2600L, PhonelessRecording.durationMs(listOf(800, 800, 1000)))
        assertEquals(15_000L, PhonelessRecording.durationMs(listOf(60, 61, 62), intervalSec = 5, isRrSeries = false))
    }

    @Test
    fun a_small_clock_drift_is_not_worth_mentioning() {
        assertNull(PhonelessRecording.clockWarning(0L))
        assertNull(PhonelessRecording.clockWarning(30_000L))
        assertNull(PhonelessRecording.clockWarning(null))
    }

    /** Drift is reported, never silently corrected — shifting a recording is a
     *  judgement about which clock was right. */
    @Test
    fun a_real_drift_is_reported_with_its_direction_and_size() {
        val ahead = PhonelessRecording.clockWarning(5 * 60_000L)!!
        assertTrue(ahead.contains("5 min"))
        assertTrue(ahead.contains("ahead of"))
        val behind = PhonelessRecording.clockWarning(-7 * 60_000L)!!
        assertTrue(behind.contains("7 min"))
        assertTrue(behind.contains("behind"))
    }

    @Test
    fun an_empty_recording_imports_as_nothing_rather_than_a_zero_length_session() {
        assertTrue(PhonelessRecording.toTicks(emptyList(), start).isEmpty())
        assertEquals(0L, PhonelessRecording.durationMs(emptyList()))
    }
}
