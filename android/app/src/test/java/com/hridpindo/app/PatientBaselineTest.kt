package com.hridpindo.app

import com.hridpindo.app.data.cr.Baselines
import com.hridpindo.app.data.cr.Departure
import com.hridpindo.app.data.cr.PatientBaseline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Per-patient baselines.
 *
 * The load-bearing tests are the ones about what this must NOT do: speak before
 * it has history, let one bad session redefine normal, or describe a departure
 * in clinical words.
 */
class PatientBaselineTest {

    private fun baseline(key: String, values: List<Double>, unit: String = "bpm") =
        PatientBaseline(mapOf(key to Baselines.build(key, "Test metric", unit, values)!!))

    // ── cold start ─────────────────────────────────────────────────────────

    /** THE property. Four sessions is not a habit, and comparing against it would
     *  manufacture confidence the data cannot support. */
    @Test
    fun below_the_minimum_there_is_no_baseline_and_no_comparison() {
        assertNull(Baselines.build("x", "X", "bpm", listOf(60.0, 62.0, 61.0, 63.0)))
        assertNull(Baselines.compare(90.0, null))
    }

    @Test
    fun a_baseline_is_offered_exactly_at_the_minimum() {
        val m = Baselines.build("x", "X", "bpm", List(Baselines.MIN_SESSIONS) { 60.0 + it })
        assertNotNull(m)
        assertEquals(Baselines.MIN_SESSIONS, m!!.n)
    }

    @Test
    fun an_unusable_baseline_reports_itself_as_such() {
        assertTrue(!PatientBaseline().isUsable)
        assertTrue(baseline("resting_hr", List(8) { 60.0 }).isUsable)
    }

    // ── robustness ─────────────────────────────────────────────────────────

    /** The reason for median-and-MAD rather than mean-and-SD: one disastrous
     *  session must not move what counts as normal. */
    @Test
    fun a_single_outlier_does_not_redefine_normal() {
        val steady = listOf(18.0, 19.0, 17.0, 18.0, 20.0, 18.0, 19.0)
        val withOutlier = steady + 300.0
        val a = Baselines.build("bout_minutes", "Duration", "min", steady)!!
        val b = Baselines.build("bout_minutes", "Duration", "min", withOutlier)!!
        assertTrue("median moved by more than a minute", kotlin.math.abs(a.usual - b.usual) <= 1.0)
        // a mean would have moved by ~35 minutes
        assertTrue(withOutlier.average() - steady.average() > 30.0)
    }

    @Test
    fun median_and_mad_are_computed_as_documented() {
        assertEquals(3.0, Baselines.median(listOf(1.0, 3.0, 5.0))!!, 1e-9)
        assertEquals(3.5, Baselines.median(listOf(1.0, 3.0, 4.0, 5.0))!!, 1e-9)
        // deviations from median 3 are [2,0,2] -> median 2 -> ×1.4826
        assertEquals(2.0 * 1.4826, Baselines.mad(listOf(1.0, 3.0, 5.0))!!, 1e-6)
    }

    // ── comparison ─────────────────────────────────────────────────────────

    @Test
    fun a_session_like_the_others_reads_as_typical() {
        val b = baseline("bout_minutes", listOf(18.0, 19.0, 17.0, 18.0, 20.0, 18.0), "min")
        val d = Baselines.compare(19.0, b.metric("bout_minutes"))!!
        assertEquals(Departure.TYPICAL, d.departure)
        assertTrue(!d.unusual)
    }

    @Test
    fun a_far_departure_is_flagged_with_its_direction() {
        val b = baseline("bout_minutes", listOf(18.0, 19.0, 17.0, 18.0, 20.0, 18.0), "min")
        val hi = Baselines.compare(48.0, b.metric("bout_minutes"))!!
        assertEquals(Departure.ABOVE_USUAL, hi.departure)
        assertTrue(hi.unusual)
        val lo = Baselines.compare(2.0, b.metric("bout_minutes"))!!
        assertEquals(Departure.BELOW_USUAL, lo.departure)
    }

    /** An identical history gives zero spread; without a floor, a one-unit
     *  difference would divide by zero and read as infinitely unusual. */
    @Test
    fun an_identical_history_does_not_make_every_difference_infinite() {
        val b = baseline("resting_hr", List(8) { 60.0 })
        val d = Baselines.compare(61.0, b.metric("resting_hr"))!!
        assertNotNull(d.madUnits)
        assertTrue("one bpm off a flat history must not be 'unusual'", !d.unusual)
    }

    /** NaN is not null, so without an explicit guard it reaches `units >= 3`
     *  (false for NaN) and reports TYPICAL — reassurance from a missing reading. */
    @Test
    fun a_nan_or_infinite_reading_is_absent_never_typical() {
        val m = baseline("resting_hr", List(8) { 60.0 }).metric("resting_hr")
        assertNull(Baselines.compare(Double.NaN, m))
        assertNull(Baselines.compare(Double.POSITIVE_INFINITY, m))
        assertEquals(
            "No baseline yet for this patient",
            Baselines.summarise(Baselines.compareAll(mapOf("resting_hr" to Double.NaN),
                baseline("resting_hr", List(8) { 60.0 }))),
        )
    }

    @Test
    fun every_deviation_carries_the_comparison_it_made() {
        val b = baseline("resting_hr", listOf(58.0, 60.0, 62.0, 59.0, 61.0, 60.0))
        val d = Baselines.compare(85.0, b.metric("resting_hr"))!!
        assertTrue(d.rule.contains("this patient's own median"))
        assertTrue(d.rule.contains("6 previous sessions"))
        assertEquals(6, d.n)
    }

    @Test
    fun metrics_without_history_are_silently_skipped_not_guessed() {
        val b = baseline("resting_hr", List(8) { 60.0 })
        val out = Baselines.compareAll(mapOf("resting_hr" to 61.0, "hrr_1min" to 12.0), b)
        assertEquals(1, out.size)
        assertEquals("resting_hr", out.first().key)
    }

    // ── language ───────────────────────────────────────────────────────────

    /** This describes a distribution, not a heart. Clinical vocabulary here would
     *  be software delivering a judgement, which is what rule #1 forbids. */
    @Test
    fun the_summary_never_uses_clinical_language() {
        val b = baseline("resting_hr", listOf(58.0, 60.0, 62.0, 59.0, 61.0, 60.0))
        val text = Baselines.summarise(Baselines.compareAll(mapOf("resting_hr" to 95.0), b)).lowercase()
        listOf("abnormal", "high risk", "dangerous", "elevated", "poor", "bad", "severe", "concerning")
            .forEach { assertTrue("summary must not say '$it': $text", !text.contains(it)) }
        assertTrue(text.contains("usual"))
    }

    @Test
    fun with_no_baseline_the_summary_says_so_rather_than_saying_normal() {
        val s = Baselines.summarise(emptyList()).lowercase()
        assertTrue(s.contains("no baseline"))
        assertTrue(!s.contains("normal") && !s.contains("typical"))
    }

    @Test
    fun a_history_of_ordinary_sessions_summarises_as_in_line_not_as_healthy() {
        val b = baseline("resting_hr", listOf(58.0, 60.0, 62.0, 59.0, 61.0, 60.0))
        val s = Baselines.summarise(Baselines.compareAll(mapOf("resting_hr" to 60.0), b))
        assertEquals("In line with this patient's usual", s)
    }
}
