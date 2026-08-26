package com.hridpindo.app

import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.ble.WearInsights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automatic detection from a wear (Block 3.11).
 *
 * The properties under test are mostly about **refusing to answer**: a recovery
 * measured across continued effort, a resting rate bridged over a dropout, or a
 * bout inferred from rate alone when movement was available are each a wrong
 * number dressed as a real one. Every "returns null" test below is guarding a
 * figure that would otherwise reach a doctor looking exactly like a measurement.
 */
class WearInsightsTest {

    private val t0 = 1_700_000_000_000L / HrRollup.MINUTE_MS * HrRollup.MINUTE_MS

    private fun minute(
        i: Int,
        hr: Double,
        activity: Double? = null,
        quality: Double = 1.0,
    ) = MinuteRollup(
        minuteStartMs = t0 + i * HrRollup.MINUTE_MS,
        hrMin = (hr - 2).toInt(),
        hrMean = hr,
        hrMax = (hr + 2).toInt(),
        beatCount = 60,
        rmssdMs = 30.0,
        artefactPct = 0.0,
        quality = quality,
        activityCounts = activity,
    )

    /** A wear: 20 quiet minutes, 10 of walking, 10 quiet again. */
    private fun wear(): List<MinuteRollup> =
        (0 until 20).map { minute(it, 60.0, activity = 1.0) } +
            (20 until 30).map { minute(it, 100.0, activity = 50.0) } +
            (30 until 40).map { minute(it, 62.0, activity = 1.0) }

    // ── resting heart rate ─────────────────────────────────────────────────

    @Test
    fun resting_hr_comes_from_the_quiet_minutes_not_the_walk() {
        val r = WearInsights.restingHr(wear())
        assertNotNull(r)
        assertEquals(60.0, r!!.bpm, 0.01)
        assertTrue("accelerometer was present, so stillness should be confirmed", r.stillnessUsed)
    }

    @Test
    fun resting_hr_says_so_when_it_could_not_confirm_stillness() {
        val noAcc = (0 until 30).map { minute(it, 58.0) }
        val r = WearInsights.restingHr(noAcc)
        assertNotNull(r)
        assertTrue(!r!!.stillnessUsed)
        assertTrue(r.rule.contains("movement not available"))
    }

    /** The dangerous direction: a gap must never read as a very low resting rate,
     *  because this number feeds the Karvonen target zone. */
    @Test
    fun a_recording_gap_is_not_bridged_into_a_low_resting_rate() {
        val before = (0 until 3).map { minute(it, 90.0, activity = 1.0) }
        val afterGap = (30 until 33).map { minute(it, 40.0, activity = 1.0) }
        // Only 3 contiguous minutes either side of the gap; the 5-minute window
        // cannot be satisfied, so there is no answer rather than a wrong one.
        assertNull(WearInsights.restingHr(before + afterGap))
    }

    // ── activity bouts ─────────────────────────────────────────────────────

    @Test
    fun finds_the_walk_and_nothing_else() {
        val bouts = WearInsights.bouts(wear())
        assertEquals(1, bouts.size)
        val b = bouts.first()
        assertEquals(10, b.minutes)
        assertEquals(t0 + 20 * HrRollup.MINUTE_MS, b.startMs)
        assertEquals(t0 + 30 * HrRollup.MINUTE_MS, b.endMs)
        assertEquals(102, b.peakHr)
    }

    /** Rate up but sitting still — a fright, a fever, a coffee. Not a session. */
    @Test
    fun raised_rate_without_movement_is_not_a_bout() {
        val stillButFast = (0 until 20).map { minute(it, 60.0, activity = 1.0) } +
            (20 until 30).map { minute(it, 100.0, activity = 1.0) } +
            (30 until 40).map { minute(it, 60.0, activity = 1.0) }
        assertTrue(WearInsights.bouts(stillButFast).isEmpty())
    }

    /** Moving but rate flat — a bus, a rickshaw. Not a session either. */
    @Test
    fun movement_without_a_rate_rise_is_not_a_bout() {
        val jostled = (0 until 20).map { minute(it, 60.0, activity = 1.0) } +
            (20 until 30).map { minute(it, 62.0, activity = 50.0) } +
            (30 until 40).map { minute(it, 60.0, activity = 1.0) }
        assertTrue(WearInsights.bouts(jostled).isEmpty())
    }

    @Test
    fun a_brief_pause_does_not_split_one_walk_into_two_sessions() {
        val withPause = (0 until 20).map { minute(it, 60.0, activity = 1.0) } +
            (20 until 26).map { minute(it, 100.0, activity = 50.0) } +
            listOf(minute(26, 70.0, activity = 2.0)) +          // waiting at a kerb
            (27 until 33).map { minute(it, 100.0, activity = 50.0) } +
            (33 until 43).map { minute(it, 60.0, activity = 1.0) }
        val bouts = WearInsights.bouts(withPause)
        assertEquals("one walk, not two", 1, bouts.size)
        // The bout ends on the last minute that actually qualified, not on the
        // quiet minutes the hysteresis absorbed.
        assertEquals(t0 + 33 * HrRollup.MINUTE_MS, bouts.first().endMs)
    }

    /**
     * There is still a floor — but it moved from 5 minutes to 2 (C36).
     *
     * This test previously asserted that a **two-minute** effort was "too short to
     * be a session", quoting the old constant's comment: *"below this it is a
     * flight of stairs, not a session."* Measured against 98 real cardiac-rehab
     * wears, that assumption is inverted for this population — **a flight of
     * stairs is a prescribed test**, and a 5-minute floor admitted only the 6MWT
     * while rejecting TUG (8.5 s), gait analysis (30 s), stair climbing (~45 s)
     * and veloergometry (2.4 min median, taken to exhaustion).
     *
     * So the property under test is unchanged — a single elevated minute is not a
     * session — while the boundary now matches the population.
     */
    @Test
    fun one_minute_is_not_a_session_but_two_is() {
        fun burst(n: Int) = (0 until 20).map { minute(it, 60.0, activity = 1.0) } +
            (20 until 20 + n).map { minute(it, 110.0, activity = 60.0) } +
            (20 + n until 40).map { minute(it, 60.0, activity = 1.0) }

        assertTrue(
            "a single elevated minute must not be reported as a session",
            WearInsights.bouts(burst(1)).isEmpty(),
        )
        val stairs = WearInsights.bouts(burst(2))
        assertEquals(
            "two minutes of stair climbing IS a prescribed rehabilitation test (C36)",
            1, stairs.size,
        )
        assertEquals(2, stairs.first().minutes)
    }

    // ── heart-rate recovery ────────────────────────────────────────────────

    @Test
    fun measures_the_drop_after_effort_stops() {
        val w = wear()
        val bout = WearInsights.bouts(w).single()
        val hrr = WearInsights.recovery(w, bout)
        assertNotNull(hrr)
        assertEquals(102, hrr!!.peakHr)
        assertEquals(62, hrr.hrAfterWindow)
        assertEquals(40, hrr.dropBpm)
        assertEquals(60, hrr.windowSec)
    }

    /** The property that matters most here: a recovery computed across continued
     *  effort is not a poor recovery, it is a wrong number — and this measurement
     *  is prognostic enough that a wrong one is worse than none. */
    @Test
    fun refuses_when_the_patient_never_actually_stopped() {
        val keptGoing = (0 until 20).map { minute(it, 60.0, activity = 1.0) } +
            (20 until 30).map { minute(it, 100.0, activity = 50.0) } +
            (30 until 40).map { minute(it, 98.0, activity = 50.0) }
        val bout = WearInsights.bouts(keptGoing).first()
        assertNull(WearInsights.recovery(keptGoing, bout))
    }

    @Test
    fun refuses_when_the_recovery_minute_is_missing() {
        val w = wear().filter { it.minuteStartMs != t0 + 30 * HrRollup.MINUTE_MS }
        val bout = WearInsights.bouts(wear()).single()
        assertNull(WearInsights.recovery(w, bout))
    }

    @Test
    fun refuses_when_movement_is_unavailable_so_stopping_cannot_be_confirmed() {
        val noAcc = (0 until 20).map { minute(it, 60.0) } +
            (20 until 30).map { minute(it, 100.0) } +
            (30 until 40).map { minute(it, 62.0) }
        val bout = WearInsights.bouts(noAcc).firstOrNull()
        assertNotNull("rate alone can still bound a bout", bout)
        assertNull("but it cannot confirm the patient stopped", WearInsights.recovery(noAcc, bout!!))
    }

    // ── claims discipline (BLOCK3 §6) ──────────────────────────────────────

    /**
     * Rule text goes verbatim to the doctor's report and into the AI summary
     * layer, so no detection may describe itself in interpretive language. Same
     * guard as `SegmentDetectorTest`. "diagnos" is deliberately absent from the
     * banned list — the disclaimer "not diagnostic" is legitimate copy.
     */
    @Test
    fun no_rule_text_uses_interpretive_language() {
        val banned = listOf(
            "abnormal", "arrhythm", "fibrillat", "ischaem", "ischem",
            "tachycard", "bradycard", "ectopic beat", "patholog", "unhealthy",
            "poor", "concerning", "dangerous",
        )
        val w = wear()
        val texts = buildList {
            WearInsights.restingHr(w)?.let { add(it.rule) }
            val bouts = WearInsights.bouts(w)
            bouts.forEach { add(it.rule) }
            bouts.forEach { b -> WearInsights.recovery(w, b)?.let { add(it.rule) } }
        }
        assertTrue("expected some rule text to check", texts.isNotEmpty())
        for (text in texts) {
            for (word in banned) {
                assertTrue("rule text must not say '$word': $text", !text.lowercase().contains(word))
            }
        }
    }

    /** Every detection must be able to say why it fired. */
    @Test
    fun every_result_carries_its_rule() {
        val w = wear()
        assertTrue(WearInsights.restingHr(w)!!.rule.isNotBlank())
        val bout = WearInsights.bouts(w).single()
        assertTrue(bout.rule.isNotBlank())
        assertTrue(WearInsights.recovery(w, bout)!!.rule.isNotBlank())
    }

    /** The bout rule must state the patient's own resting rate, because "20 bpm
     *  above resting" is only checkable if the reader knows what resting was. */
    @Test
    fun the_bout_rule_states_the_baseline_it_compared_against() {
        val bout = WearInsights.bouts(wear()).single()
        assertTrue(bout.rule.contains("60 bpm"))
        assertTrue(bout.rule.contains(Tuning.BOUT_HR_RISE_BPM.toInt().toString()))
    }

    @Test
    fun an_empty_wear_produces_nothing_rather_than_failing() {
        assertNull(WearInsights.restingHr(emptyList()))
        assertTrue(WearInsights.bouts(emptyList()).isEmpty())
    }
}
