package com.hridpindo.app

import com.hridpindo.app.data.cr.Band
import com.hridpindo.app.data.cr.Control
import com.hridpindo.app.data.cr.CrProgramme
import com.hridpindo.app.data.cr.EligibilityAnswers
import com.hridpindo.app.data.cr.HbcrEligibility
import com.hridpindo.app.data.cr.Instruments
import com.hridpindo.app.data.cr.Programme
import com.hridpindo.app.data.cr.ProgrammeStatus
import com.hridpindo.app.data.cr.RiskFactors
import com.hridpindo.app.data.cr.RiskTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The programme layer (CR gap analysis Tier 1 + 2).
 *
 * Most of these tests pin **refusals**: a score with no interpretation because
 * no clinician has defined one, a partial questionnaire that is not silently
 * treated as a healthy one, and a checklist that reports concerns without ever
 * declaring anyone eligible. Those are the behaviours that keep this layer on
 * the right side of rule #1, and they are the ones most likely to be "fixed"
 * later by someone who reads them as gaps.
 */
class CrProgrammeTest {

    // ── instruments ────────────────────────────────────────────────────────

    @Test
    fun phq2_is_the_first_two_phq_items_and_phq8_the_first_eight() {
        assertEquals(2, Instruments.phq2.items.size)
        assertEquals(8, Instruments.phq8.items.size)
        assertEquals(9, Instruments.phq9.items.size)
        assertEquals(7, Instruments.gad7.items.size)
        // One source list, so the wording cannot drift between variants.
        assertEquals(Instruments.phq2.items[0].key, Instruments.phq9.items[0].key)
        assertEquals(Instruments.phq8.items[7].key, Instruments.phq9.items[7].key)
    }

    @Test
    fun scores_are_the_sum_of_the_answers() {
        val r = Instruments.score(Instruments.gad7, mapOf(
            "gad1" to 3, "gad2" to 2, "gad3" to 1, "gad4" to 0,
            "gad5" to 0, "gad6" to 1, "gad7" to 2,
        ))
        assertEquals(9, r.totalScore)
        assertEquals(21, r.maxScore)
        assertTrue(r.complete)
    }

    /** THE rule-#1 property for this file: a score with no configured bands
     *  carries no interpretation at all. */
    @Test
    fun a_score_has_no_band_until_a_clinician_configures_one() {
        val answers = Instruments.phq8.items.associate { it.key to 2 }
        val unconfigured = Instruments.score(Instruments.phq8, answers)
        assertEquals(16, unconfigured.totalScore)
        assertNull("no bands configured — the number stands alone", unconfigured.band)

        val configured = Instruments.score(
            Instruments.phq8, answers,
            bands = listOf(Band(0, 9, "lower"), Band(10, 24, "higher")),
        )
        assertEquals("higher", configured.band)
    }

    /** A blank scored as zero reads as a HEALTHIER patient than one who answered
     *  nothing — the wrong direction to be wrong in. */
    @Test
    fun an_unfinished_questionnaire_is_not_scored_as_if_the_blanks_were_zero() {
        val r = Instruments.score(Instruments.phq8, mapOf("phq1" to 3, "phq2" to 3))
        assertTrue(!r.complete)
        assertEquals(6, r.totalScore)
        // And it is not interpreted, even with bands configured.
        val withBands = Instruments.score(
            Instruments.phq8, mapOf("phq1" to 3, "phq2" to 3),
            bands = listOf(Band(0, 100, "anything")),
        )
        assertNull(withBands.band)
    }

    @Test
    fun out_of_range_answers_are_clamped_rather_than_trusted() {
        val r = Instruments.score(Instruments.phq2, mapOf("phq1" to 99, "phq2" to -5))
        assertEquals(3, r.totalScore)
    }

    /** A stray answer for an item this instrument does not contain must not add
     *  to the score — and must not count towards completeness either, or a
     *  PHQ-2 could "complete" itself with a PHQ-9 answer. */
    @Test
    fun answers_to_items_that_are_not_in_the_instrument_are_ignored() {
        val r = Instruments.score(Instruments.phq2, mapOf("phq1" to 1, "phq9" to 3))
        assertEquals("phq9 is not a PHQ-2 item", 1, r.totalScore)
        assertTrue("phq2 was never answered", !r.complete)

        val both = Instruments.score(Instruments.phq2, mapOf("phq1" to 1, "phq2" to 2, "phq9" to 3))
        assertEquals(3, both.totalScore)
        assertTrue(both.complete)
    }

    // ── the self-harm item ─────────────────────────────────────────────────

    /** PHQ-8 is the default full screen BECAUSE it omits the self-harm item:
     *  asking whether someone wants to die, in a system with no crisis pathway,
     *  is worse than not asking. */
    @Test
    fun the_default_full_screen_does_not_ask_about_self_harm() {
        assertNull(Instruments.phq8.safetyItemKey)
        assertEquals("phq9", Instruments.phq9.safetyItemKey)
    }

    /** A low total with a positive self-harm item is exactly the case a total
     *  score hides, so the flag travels separately from the score. */
    @Test
    fun a_positive_self_harm_item_flags_even_when_the_total_is_low() {
        val r = Instruments.score(
            Instruments.phq9,
            Instruments.phq9.items.associate { it.key to 0 } + ("phq9" to 1),
        )
        assertEquals(1, r.totalScore)
        assertTrue("must flag regardless of how low the total is", r.safetyFlag)
    }

    @Test
    fun no_self_harm_flag_when_the_item_is_zero() {
        val r = Instruments.score(Instruments.phq9, Instruments.phq9.items.associate { it.key to 3 } + ("phq9" to 0))
        assertTrue(!r.safetyFlag)
    }

    // ── escalation ─────────────────────────────────────────────────────────

    @Test
    fun nothing_escalates_until_an_escalation_threshold_is_configured() {
        val positive = Instruments.score(Instruments.phq2, mapOf("phq1" to 3, "phq2" to 3))
        assertNull(Instruments.nextAfterPhq2(positive, escalateAtOrAbove = null, phq9Enabled = false))
    }

    @Test
    fun escalates_to_phq8_by_default_and_phq9_only_when_enabled() {
        val positive = Instruments.score(Instruments.phq2, mapOf("phq1" to 3, "phq2" to 3))
        assertEquals(Instruments.PHQ8, Instruments.nextAfterPhq2(positive, 3, phq9Enabled = false)?.code)
        assertEquals(Instruments.PHQ9, Instruments.nextAfterPhq2(positive, 3, phq9Enabled = true)?.code)
    }

    @Test
    fun does_not_escalate_below_the_configured_threshold_or_when_incomplete() {
        val low = Instruments.score(Instruments.phq2, mapOf("phq1" to 1, "phq2" to 0))
        assertNull(Instruments.nextAfterPhq2(low, 3, phq9Enabled = false))
        val partial = Instruments.score(Instruments.phq2, mapOf("phq1" to 3))
        assertNull(Instruments.nextAfterPhq2(partial, 3, phq9Enabled = false))
    }

    // ── programme progress ─────────────────────────────────────────────────

    private fun prog(
        startWeeksAgo: Int = 6,
        sessions: Int = 18,
        status: ProgrammeStatus = ProgrammeStatus.ACTIVE,
        lastContactDaysAgo: Int? = null,
    ) = CrProgramme(
        startedAtMs = NOW - startWeeksAgo * Programme.WEEK_MS,
        targetWeeks = Programme.DEFAULT_WEEKS,
        targetSessions = Programme.DEFAULT_SESSIONS,
        sessionsCompleted = sessions,
        status = status,
        contactIntervalDays = Programme.DEFAULT_CONTACT_DAYS,
        lastContactAtMs = lastContactDaysAgo?.let { NOW - it * Programme.DAY_MS },
    )

    @Test
    fun a_patient_exactly_on_track_is_not_behind() {
        val p = Programme.progress(prog(), NOW)
        assertEquals(6, p.weeksElapsed)
        assertEquals(6, p.weeksRemaining)
        assertEquals(0.5, p.sessionFraction, 0.01)
        assertEquals(0, p.sessionsBehind)
    }

    @Test
    fun being_behind_is_counted_but_never_judged() {
        val p = Programme.progress(prog(sessions = 6), NOW)
        assertEquals(12, p.sessionsBehind)   // expected 18, has 6
    }

    @Test
    fun ahead_of_schedule_is_zero_behind_not_a_negative_number() {
        val p = Programme.progress(prog(sessions = 30), NOW)
        assertEquals(0, p.sessionsBehind)
    }

    /** Serving the course is not the same as graduating from it — graduation
     *  stays a clinician's decision. */
    @Test
    fun completing_the_sessions_makes_a_patient_eligible_to_complete_not_completed() {
        val p = Programme.progress(prog(sessions = 36), NOW)
        assertTrue(p.eligibleToComplete)
        assertEquals(ProgrammeStatus.ACTIVE, prog(sessions = 36).status)
    }

    @Test
    fun a_programme_that_has_not_started_reports_zero_rather_than_failing() {
        val p = Programme.progress(
            CrProgramme(null, 12, 36, 0, ProgrammeStatus.SCREENING, 7), NOW,
        )
        assertEquals(0, p.weeksElapsed)
        assertEquals(0.0, p.timeFraction, 0.001)
    }

    // ── clinician contact ──────────────────────────────────────────────────

    /** The failure this guards: a patient enrolled and then forgotten would
     *  otherwise never become "due", because they have no last contact. */
    @Test
    fun a_patient_never_contacted_counts_from_enrolment_not_from_never() {
        val p = prog(startWeeksAgo = 3, lastContactDaysAgo = null)
        assertNotNull(Programme.contactDueAtMs(p))
        assertEquals(14, Programme.contactOverdueDays(p, NOW))  // due after 7 days, 21 elapsed
    }

    @Test
    fun recent_contact_is_not_overdue() {
        assertEquals(0, Programme.contactOverdueDays(prog(lastContactDaysAgo = 2), NOW))
    }

    @Test
    fun contact_is_not_chased_for_a_completed_or_withdrawn_programme() {
        assertNull(Programme.contactDueAtMs(prog(status = ProgrammeStatus.COMPLETED)))
        assertNull(Programme.contactDueAtMs(prog(status = ProgrammeStatus.WITHDRAWN)))
    }

    // ── eligibility ────────────────────────────────────────────────────────

    private fun allClear() = EligibilityAnswers(
        clinicallyStable = true, riskBand = "low", fallRisk = false, cognitiveBarrier = false,
        uncontrolledHypoxaemia = false, severePulmonaryHypertension = false,
        emergencyServicesReachable = true, hasSupportAtHome = true,
        reliableConnectivity = true, canUseTheApp = true,
    )

    @Test
    fun a_clear_checklist_reports_nothing_blocking() {
        val r = HbcrEligibility.review(allClear())
        assertTrue(r.complete)
        assertTrue(r.concerns.isEmpty())
        assertTrue(r.nothingBlocking)
    }

    /** The one that matters most in this deployment. */
    @Test
    fun unreachable_emergency_help_is_blocking() {
        val r = HbcrEligibility.review(allClear().copy(emergencyServicesReachable = false))
        assertTrue(r.blocking.any { it.key == "emergencyServicesReachable" })
        assertTrue(!r.nothingBlocking)
    }

    @Test
    fun high_cardiac_risk_is_blocking_but_stated_as_a_decision_to_record() {
        val r = HbcrEligibility.review(allClear().copy(riskBand = "high"))
        val c = r.blocking.first { it.key == "riskBand" }
        assertTrue(c.text.contains("recorded with a reason"))
    }

    @Test
    fun soft_concerns_are_reported_without_blocking() {
        val r = HbcrEligibility.review(allClear().copy(fallRisk = true, canUseTheApp = false))
        assertEquals(2, r.concerns.size)
        assertTrue(r.blocking.isEmpty())
        assertTrue(r.nothingBlocking)
    }

    @Test
    fun an_unfinished_checklist_can_never_report_nothing_blocking() {
        val r = HbcrEligibility.review(allClear().copy(clinicallyStable = null))
        assertTrue(!r.complete)
        assertTrue(r.unanswered.contains("clinicallyStable"))
        assertTrue(!r.nothingBlocking)
    }

    // ── risk-factor targets ────────────────────────────────────────────────

    @Test
    fun a_value_with_no_target_has_no_control_status() {
        assertEquals(Control.NO_TARGET, RiskFactors.status(null, 145.0))
        assertEquals(Control.NO_TARGET, RiskFactors.status(RiskTarget("sbp"), 145.0))
    }

    @Test
    fun control_is_judged_only_against_a_clinician_supplied_target() {
        val t = RiskTarget("sbp", targetMax = 130.0)
        assertEquals(Control.ABOVE_TARGET, RiskFactors.status(t, 145.0))
        assertEquals(Control.AT_TARGET, RiskFactors.status(t, 128.0))
        assertEquals(Control.NO_VALUE, RiskFactors.status(t, null))
    }

    @Test
    fun two_sided_targets_report_below_as_well_as_above() {
        val t = RiskTarget("hr", targetMin = 50.0, targetMax = 90.0)
        assertEquals(Control.BELOW_TARGET, RiskFactors.status(t, 44.0))
        assertEquals(Control.AT_TARGET, RiskFactors.status(t, 70.0))
        assertEquals(Control.ABOVE_TARGET, RiskFactors.status(t, 95.0))
    }

    @Test
    fun bmi_is_arithmetic_and_carries_no_category() {
        assertEquals(22.86, RiskFactors.bmi(70.0, 175.0)!!, 0.01)
        assertNull(RiskFactors.bmi(70.0, null))
        assertNull(RiskFactors.bmi(70.0, 0.0))
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
