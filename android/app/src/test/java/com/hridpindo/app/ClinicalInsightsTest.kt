package com.hridpindo.app

import com.hridpindo.app.data.cr.Direction
import com.hridpindo.app.data.cr.ExerciseInsights
import com.hridpindo.app.data.cr.Finding
import com.hridpindo.app.data.cr.RhythmScreening
import com.hridpindo.app.data.cr.RiskEvidence
import com.hridpindo.app.data.cr.RiskThresholds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Exercise interpretation, rhythm screening and risk evidence.
 *
 * The load-bearing tests here are the ones about what these must NOT say: that
 * an empty rhythm screen never means "normal", that a risk signal carries no
 * level, and that no threshold applies until someone configures it.
 */
class ClinicalInsightsTest {

    // ── chronotropic response ──────────────────────────────────────────────

    @Test
    fun max_predicted_rate_uses_tanaka_not_the_old_220_minus_age() {
        // 208 − 0.7×60 = 166, where 220−age would say 160. The gap matters most
        // in exactly the age group this product serves.
        assertEquals(166, ExerciseInsights.maxPredictedHr(60))
        assertEquals(194, ExerciseInsights.maxPredictedHr(20))
    }

    @Test
    fun chronotropic_index_is_reserve_used_over_reserve_available() {
        val c = ExerciseInsights.chronotropic(peakHr = 130, restingHr = 70, age = 60)!!
        // (130−70) / (166−70) = 60/96
        assertEquals(0.625, c.index, 0.001)
        assertEquals(166, c.maxPredictedHr)
    }

    /** A beta-blocker depresses this measure, so its absence from the record is
     *  itself information the reader needs. */
    @Test
    fun beta_blocker_status_travels_with_the_result_either_way() {
        assertTrue(ExerciseInsights.chronotropic(130, 70, 60, betaBlocker = true)!!
            .rule.contains("beta-blocker, which lowers this"))
        assertTrue(ExerciseInsights.chronotropic(130, 70, 60, betaBlocker = null)!!
            .rule.contains("not recorded"))
    }

    @Test
    fun refuses_inconsistent_inputs_rather_than_returning_arithmetic_on_nonsense() {
        assertNull("resting above predicted max", ExerciseInsights.chronotropic(200, 180, 80))
        assertNull("peak below resting", ExerciseInsights.chronotropic(60, 70, 60))
        assertNull("age missing", ExerciseInsights.chronotropic(130, 70, null))
    }

    // ── zone attainment + trends ───────────────────────────────────────────

    @Test
    fun zone_attainment_is_time_in_zone_over_session_length() {
        val z = ExerciseInsights.zoneAttainment(900, 1800, 95, 115)!!
        assertEquals(0.5, z.fractionInZone, 0.001)
        assertTrue(z.rule.contains("95") && z.rule.contains("115"))
    }

    @Test
    fun a_trend_needs_enough_sessions_to_be_worth_showing() {
        assertNull(ExerciseInsights.hrrTrend(listOf(12, 14)))
        assertNotNull(ExerciseInsights.hrrTrend(listOf(12, 14, 18)))
    }

    /** Direction of "better" differs by measure, and getting it backwards would
     *  invert the clinical meaning. */
    @Test
    fun rising_recovery_improves_while_rising_resting_rate_does_not() {
        assertTrue(ExerciseInsights.hrrTrend(listOf(10, 14, 20))!!.improving)
        assertTrue(!ExerciseInsights.restingHrTrend(listOf(58.0, 65.0, 72.0))!!.improving)
        assertTrue(ExerciseInsights.restingHrTrend(listOf(72.0, 65.0, 58.0))!!.improving)
    }

    // ── rhythm screening ───────────────────────────────────────────────────

    /** A steady rhythm with normal respiratory variation must not be flagged.
     *  This is the false-positive case that would destroy trust fastest. */
    @Test
    fun a_regular_rhythm_produces_no_findings() {
        val rng = Random(1)
        val rr = (0 until 300).map { 850.0 + 25 * kotlin.math.sin(it / 6.0) + rng.nextDouble(-8.0, 8.0) }
        assertTrue(RhythmScreening.screen(rr).none { it.code == RhythmScreening.IRREGULAR })
    }

    /** Irregularly irregular: intervals scattered widely with no repeating
     *  pattern, which is what the phrase means numerically. */
    @Test
    fun an_irregularly_irregular_series_is_flagged_and_names_what_it_suggests() {
        val rng = Random(7)
        val rr = (0 until 300).map { rng.nextDouble(480.0, 1250.0) }
        val f = RhythmScreening.screen(rr).firstOrNull { it.code == RhythmScreening.IRREGULAR }
        assertNotNull(f)
        assertEquals("atrial fibrillation", f!!.suggests)
        assertTrue(f.confidence > 0.0)
    }

    @Test
    fun rate_extremes_and_pauses_are_reported_from_the_intervals() {
        val slow = List(200) { 1400.0 }      // ~43 bpm
        assertTrue(RhythmScreening.screen(slow).any { it.code == RhythmScreening.BRADY })
        val fast = List(200) { 450.0 }       // ~133 bpm
        assertTrue(RhythmScreening.screen(fast).any { it.code == RhythmScreening.TACHY })
        val withPause = List(200) { 850.0 }.toMutableList().also { it[100] = 3000.0 }
        assertTrue(RhythmScreening.screen(withPause).any { it.code == RhythmScreening.PAUSE })
    }

    @Test
    fun too_few_beats_produces_nothing_rather_than_a_guess() {
        assertTrue(RhythmScreening.screen(List(10) { 850.0 }).isEmpty())
        assertNull(RhythmScreening.stats(List(10) { 850.0 }))
    }

    /** THE property of this file. An empty result means "nothing matched", and
     *  no code path may turn that into a reassurance. */
    @Test
    fun there_is_no_normal_finding_to_reassure_anyone_with() {
        val steady = List(300) { 850.0 }
        val findings = RhythmScreening.screen(steady)
        assertTrue("a clean series yields an empty list", findings.isEmpty())
        // and no Finding anywhere in the code carries a reassuring pattern name
        val reassuring = listOf("normal", "healthy", "no problem", "fine", "clear")
        val all = RhythmScreening.screen(List(200) { 1400.0 }) +
            RhythmScreening.screen((0 until 300).map { Random(3).nextDouble(480.0, 1250.0) })
        for (f in all) for (w in reassuring) {
            assertTrue("no finding may reassure: ${f.pattern}", !f.pattern.lowercase().contains(w))
        }
    }

    /** Every finding must state its evidence and its limits, because both are
     *  displayed with it. */
    @Test
    fun every_finding_carries_its_rule_and_its_caveat() {
        val f = RhythmScreening.screen(List(200) { 1400.0 })
        assertTrue(f.isNotEmpty())
        f.forEach {
            assertTrue(it.rule.isNotBlank())
            assertEquals(Finding.CAVEAT, it.caveat)
            assertTrue(it.caveat.contains("not a diagnosis"))
        }
    }

    @Test
    fun screening_the_raw_series_corrects_artefacts_first() {
        // A dropped beat doubles one interval; screening raw would read that as
        // a pause and a rhythm change that never happened.
        val raw = List(200) { 850.0 }.toMutableList().also { it[50] = 1700.0 }
        assertTrue(RhythmScreening.screenRaw(raw).none { it.code == RhythmScreening.IRREGULAR })
    }

    // ── risk evidence ──────────────────────────────────────────────────────

    @Test
    fun a_signal_reports_movement_without_any_threshold_configured() {
        val e = RiskEvidence.build(restingHr = listOf(58.0, 63.0, 71.0))
        val s = e.signals.single { it.key == "resting_hr" }
        assertEquals(Direction.WORSENING, s.direction)
        assertTrue("no threshold configured", !s.crossesConfiguredThreshold)
        assertTrue(e.warrantsReview)
    }

    /** Rule #1 in this file: the published boundary is named for the reader but
     *  never applied unless a clinician has entered it. */
    @Test
    fun published_cut_points_are_named_but_not_applied_until_configured() {
        val unconfigured = RiskEvidence.build(hrr = listOf(22.0, 14.0, 10.0))
        val s = unconfigured.signals.single { it.key == "hrr_1min" }
        assertTrue(s.literatureNote.contains("12 bpm"))
        assertTrue("named, not applied", !s.crossesConfiguredThreshold)

        val configured = RiskEvidence.build(
            hrr = listOf(22.0, 14.0, 10.0),
            thresholds = RiskThresholds(hrrAtOrBelow = 12),
        )
        assertTrue(configured.signals.single { it.key == "hrr_1min" }.crossesConfiguredThreshold)
    }

    @Test
    fun small_changes_read_as_stable_rather_than_as_movement() {
        val e = RiskEvidence.build(restingHr = listOf(60.0, 62.0))
        assertEquals(Direction.STABLE, e.signals.single().direction)
        assertTrue(!e.warrantsReview)
    }

    @Test
    fun a_single_measurement_has_no_direction_to_report() {
        val e = RiskEvidence.build(restingHr = listOf(64.0))
        val s = e.signals.single()
        assertEquals(Direction.UNKNOWN, s.direction)
        assertNull(s.baseline)
    }

    @Test
    fun no_data_produces_no_signals_and_no_review_prompt() {
        val e = RiskEvidence.build()
        assertTrue(e.signals.isEmpty())
        assertTrue(!e.warrantsReview)
    }

    /** The summary describes movement. It must never contain a risk level. */
    @Test
    fun the_summary_states_change_never_a_risk_level() {
        val e = RiskEvidence.build(restingHr = listOf(58.0, 71.0), hrr = listOf(22.0, 12.0))
        val text = RiskEvidence.summarise(e).lowercase()
        listOf("high risk", "moderate risk", "low risk", "severe", "critical", "abnormal")
            .forEach { assertTrue("summary must not say '$it': $text", !text.contains(it)) }
        assertTrue(text.contains("resting heart rate"))
    }
}
