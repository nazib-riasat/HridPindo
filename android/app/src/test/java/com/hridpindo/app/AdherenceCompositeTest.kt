package com.hridpindo.app

import com.hridpindo.app.data.cr.Adherence
import com.hridpindo.app.data.cr.PerformedSession
import com.hridpindo.app.data.cr.PrescribedExercise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The composite adherence score, and the movement component that makes it
 * meaningful for this population.
 *
 * **Why movement had to exist.** `intensity` is time inside a prescribed
 * heart-rate zone, and that zone comes from a predicted maximum. §4.7.4 measured
 * that prediction overshooting by **+62.7 bpm**, with only 1 patient in 79
 * reaching 85% of it. So the zone is unreachable for most of the target
 * population and `intensity` reads near-zero for someone exercising exactly as
 * prescribed. Movement uses the patient's own active baseline and no predicted
 * rate at all.
 */
class AdherenceCompositeTest {

    private val day = 24L * 60 * 60 * 1000
    private val start = 1_700_000_000_000L
    private val end = start + 28 * day

    private fun prescribed(perWeek: Int = 3, minutes: Int? = 30) =
        listOf(PrescribedExercise(id = 1, frequencyPerWeek = perWeek, targetDurationMin = minutes))

    /** This patient's own resting activity, as their wears would establish it. */
    private val restingActivity = 0.02

    private fun session(dayOffset: Int, minutes: Int = 30, inZone: Int? = null,
                        seconds: Int? = null, activity: Double? = null) =
        PerformedSession(
            startedAtMs = start + dayOffset * day, durationMin = minutes,
            inZoneSec = inZone, sessionSeconds = seconds, meanActivity = activity,
        )

    /** A patient doing everything, with a strap, scores near the top. */
    @Test
    fun full_engagement_scores_high() {
        val done = (0 until 12).map { session(it * 2, 30, inZone = 1500, seconds = 1800, activity = 0.12) }
        val a = Adherence.exercise(prescribed(), done, start, end, restingActivity)!!
        assertTrue("overall was ${a.overall}", a.overall > 0.8)
        assertEquals("all four components measurable", 4, a.overallComponents)
    }

    /** Doing nothing scores zero, and says so on one measurable component. */
    @Test
    fun no_sessions_scores_zero() {
        val a = Adherence.exercise(prescribed(), emptyList(), start, end, restingActivity)!!
        assertEquals(0.0, a.overall, 1e-9)
        assertEquals(
            "completion AND dose are both measurable at zero — a prescription existed " +
                "and none of it was done, which is a measurement, not an absence",
            2, a.overallComponents,
        )
        assertNull(a.verified)
        assertNull(a.intensity)
    }

    /**
     * The population case. A patient attends everything and moves properly, but
     * their heart rate never enters a zone built from an overestimated maximum.
     * Movement must carry them; they are adherent and the score must say so.
     */
    @Test
    fun a_chronotropically_limited_patient_is_not_scored_as_non_adherent() {
        val done = (0 until 12).map {
            session(it * 2, 30, inZone = 60, seconds = 1800, activity = 0.12)   // 3% in zone
        }
        val a = Adherence.exercise(prescribed(), done, start, end, restingActivity)!!
        assertTrue("intensity should be near zero, was ${a.intensity}", a.intensity!! < 0.1)
        assertTrue("movement should be high, was ${a.verified}", a.verified!! > 0.9)
        assertTrue(
            "a patient attending every session and moving properly must not score " +
                "as barely adherent just because a predicted zone was unreachable — was ${a.overall}",
            a.overall > 0.6,
        )
    }

    /** No strap: scored on what exists, never penalised for hardware not owned. */
    @Test
    fun a_patient_without_a_strap_is_scored_on_what_they_have() {
        val done = (0 until 12).map { session(it * 2, 30) }
        val a = Adherence.exercise(prescribed(), done, start, end, restingActivity)!!
        assertNull(a.intensity)
        assertNull(a.verified)
        assertEquals("completion and dose only", 2, a.overallComponents)
        assertTrue("attendance alone should still score well, was ${a.overall}", a.overall > 0.8)
    }

    /** A baseline needs enough sessions to be one. */
    @Test
    fun movement_needs_a_minimum_number_of_sessions() {
        val done = listOf(session(0, 30, activity = 0.12), session(2, 30, activity = 0.11))
        val a = Adherence.exercise(prescribed(), done, start, end, restingActivity)!!
        assertNull("two sessions cannot establish a baseline", a.verified)
    }

    /**
     * Sessions barely above rest do not count as verified.
     *
     * This is the case an earlier design got wrong: scoring against the median of
     * the patient's own sessions made uniformly negligible activity score 1.0,
     * because it measured consistency rather than effort. Scored against REST,
     * negligible sessions fail.
     */
    @Test
    fun sessions_barely_above_rest_are_not_verified() {
        val steady = (0 until 9).map { session(it * 3, 30, activity = 0.12) }
        val fading = (0 until 9).map { session(it * 3, 30, activity = if (it < 3) 0.12 else 0.021) }
        val a = Adherence.exercise(prescribed(), steady, start, end, restingActivity)!!
        val b = Adherence.exercise(prescribed(), fading, start, end, restingActivity)!!
        assertTrue("steady ${a.verified} should exceed fading ${b.verified}",
            a.verified!! > b.verified!!)
    }

    /** No band, no verdict — the file reports a fraction and nothing more. */
    @Test
    fun the_result_carries_its_counts_so_thin_evidence_is_visible() {
        val done = (0 until 3).map { session(it * 2, 30, activity = 0.12) }
        val a = Adherence.exercise(prescribed(), done, start, end, restingActivity)!!
        assertEquals(3, a.sessionsPerformed)
        assertEquals(3, a.verifiedSessions)
        assertTrue("a reader must be able to see how few sessions this rests on",
            a.sessionsPrescribed > a.sessionsPerformed)
    }
}
