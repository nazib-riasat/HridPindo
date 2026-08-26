package com.hridpindo.app

import com.hridpindo.app.data.cr.Adherence
import com.hridpindo.app.data.cr.AssignedTest
import com.hridpindo.app.data.cr.PerformedSession
import com.hridpindo.app.data.cr.PrescribedExercise
import com.hridpindo.app.data.cr.Programme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Adherence arithmetic.
 *
 * The tests that matter most are the ones pinning what adherence must NOT do:
 * let one long session hide three missed ones, score a hand-logged session as
 * zero intensity, or produce a rate from a few days of data.
 */
class AdherenceTest {

    private val start = 1_800_000_000_000L
    private val fourWeeks = start + 28 * Programme.DAY_MS

    private fun rx(freq: Int = 3, dur: Int? = 30) = listOf(PrescribedExercise(1, freq, dur))

    private fun sessions(n: Int, durationMin: Int = 30, inZone: Int? = null, total: Int? = null) =
        (0 until n).map {
            PerformedSession(
                startedAtMs = start + it.toLong() * Programme.DAY_MS,
                durationMin = durationMin,
                inZoneSec = inZone,
                sessionSeconds = total,
            )
        }

    // ── completion ─────────────────────────────────────────────────────────

    @Test
    fun a_patient_doing_every_prescribed_session_is_at_full_completion() {
        val a = Adherence.exercise(rx(), sessions(12), start, fourWeeks)!!
        assertEquals(12, a.sessionsPrescribed)   // 3/week x 4 weeks
        assertEquals(12, a.sessionsPerformed)
        assertEquals(1.0, a.completion, 0.001)
    }

    @Test
    fun half_the_sessions_is_half_completion() {
        val a = Adherence.exercise(rx(), sessions(6), start, fourWeeks)!!
        assertEquals(0.5, a.completion, 0.01)
    }

    @Test
    fun doing_more_than_prescribed_caps_at_one_rather_than_exceeding_it() {
        val a = Adherence.exercise(rx(), sessions(20), start, fourWeeks)!!
        assertEquals(1.0, a.completion, 0.001)
    }

    @Test
    fun sessions_outside_the_period_are_not_counted() {
        val old = listOf(PerformedSession(start - 10 * Programme.DAY_MS, 30))
        val a = Adherence.exercise(rx(), old + sessions(3), start, fourWeeks)!!
        assertEquals(3, a.sessionsPerformed)
    }

    // ── dose: the property that stops overcompensation masking absence ──────

    /** THE dose test. Without the per-session cap this returns full marks for a
     *  patient who attended a quarter of their sessions. */
    @Test
    fun one_very_long_session_does_not_pay_for_the_ones_never_done() {
        val marathon = listOf(PerformedSession(start, durationMin = 360))  // 6 h
        val a = Adherence.exercise(rx(), marathon, start, fourWeeks)!!
        // 12 x 30 min prescribed; the single session counts for 30, not 360.
        assertEquals(360, a.minutesPrescribed)
        assertEquals(30, a.minutesPerformed)
        assertEquals(1.0 / 12, a.dose!!, 0.01)
    }

    @Test
    fun short_sessions_reduce_dose_while_completion_stays_high() {
        val a = Adherence.exercise(rx(), sessions(12, durationMin = 15), start, fourWeeks)!!
        assertEquals("they turned up every time", 1.0, a.completion, 0.001)
        assertEquals("but did half the work", 0.5, a.dose!!, 0.01)
    }

    // ── intensity: absence of evidence is not evidence of absence ───────────

    /** A hand-logged session has no intensity evidence. Scoring it zero would
     *  penalise a patient for not owning a strap. */
    @Test
    fun intensity_is_null_not_zero_when_no_session_was_measured() {
        val a = Adherence.exercise(rx(), sessions(12), start, fourWeeks)!!
        assertNull(a.intensity)
        assertEquals(0, a.measuredSessions)
    }

    @Test
    fun intensity_is_time_in_zone_over_measured_time() {
        val measured = sessions(6, inZone = 900, total = 1800)   // half the time in zone
        val a = Adherence.exercise(rx(), measured, start, fourWeeks)!!
        assertEquals(0.5, a.intensity!!, 0.01)
        assertEquals(6, a.measuredSessions)
    }

    @Test
    fun unmeasured_sessions_are_excluded_from_intensity_rather_than_dragging_it_down() {
        val mixed = sessions(3, inZone = 1800, total = 1800) +          // fully in zone
            sessions(3).map { it.copy(startedAtMs = it.startedAtMs + 5) } // hand-logged
        val a = Adherence.exercise(rx(), mixed, start, fourWeeks)!!
        assertEquals("only the measured half counts", 1.0, a.intensity!!, 0.01)
        assertEquals(3, a.measuredSessions)
        assertEquals("but all six count as attended", 6, a.sessionsPerformed)
    }

    // ── refusing to answer ─────────────────────────────────────────────────

    @Test
    fun too_short_a_period_produces_no_rate_at_all() {
        assertNull(Adherence.exercise(rx(), sessions(2), start, start + 3 * Programme.DAY_MS))
    }

    @Test
    fun no_prescription_means_no_denominator_and_so_no_answer() {
        assertNull(Adherence.exercise(emptyList(), sessions(5), start, fourWeeks))
    }

    @Test
    fun a_prescription_without_a_target_duration_still_gives_completion_but_no_dose() {
        val a = Adherence.exercise(rx(dur = null), sessions(6), start, fourWeeks)!!
        assertEquals(0.5, a.completion, 0.01)
        assertNull(a.dose)
    }

    // ── tests / movement assignments ───────────────────────────────────────

    @Test
    fun test_completion_counts_results_against_assignments() {
        val a = listOf(
            AssignedTest(1, start, start + 2 * Programme.DAY_MS),
            AssignedTest(2, start, start + 4 * Programme.DAY_MS),
            AssignedTest(3, start, null),
        )
        val r = Adherence.tests(a)!!
        assertEquals(2, r.completed)
        assertEquals(3, r.assigned)
        assertEquals(1, r.outstanding)
        assertEquals(2.0 / 3, r.completion, 0.01)
        assertEquals(3.0, r.medianLatencyDays!!, 0.01)
    }

    /** Two patients can both be at 100% and be very different. */
    @Test
    fun latency_separates_prompt_completion_from_eventual_completion() {
        val prompt = Adherence.tests(listOf(AssignedTest(1, start, start + Programme.DAY_MS)))!!
        val late = Adherence.tests(listOf(AssignedTest(1, start, start + 42 * Programme.DAY_MS)))!!
        assertEquals(prompt.completion, late.completion, 0.001)
        assertTrue(late.medianLatencyDays!! > prompt.medianLatencyDays!! + 40)
    }

    @Test
    fun nothing_completed_yet_gives_zero_and_a_null_latency_not_a_crash() {
        val r = Adherence.tests(listOf(AssignedTest(1, start, null)))!!
        assertEquals(0.0, r.completion, 0.001)
        assertEquals(1, r.outstanding)
        assertNull(r.medianLatencyDays)
    }

    @Test
    fun no_assignments_produces_no_answer() {
        assertNull(Adherence.tests(emptyList()))
    }

    // ── nothing here labels the patient ────────────────────────────────────

    /** Adherence reports fractions and the counts behind them. Deciding that a
     *  fraction is "poor" is a judgement about a person and needs sign-off. */
    @Test
    fun results_carry_their_counts_so_thin_evidence_is_visible() {
        val a = Adherence.exercise(rx(), sessions(1), start, fourWeeks)!!
        assertEquals(1, a.sessionsPerformed)
        assertEquals(12, a.sessionsPrescribed)
        assertNotNull(a.periodWeeks)
        assertEquals(4.0, a.periodWeeks, 0.01)
    }
}
