package com.hridpindo.app.data.cr

import kotlin.math.roundToInt

/**
 * The programme layer (CR gap analysis, Tier 1 items 4–5 and Tier 2 items 6, 8).
 *
 * ### Why a course, and not just an ongoing relationship
 * Phase-II cardiac rehabilitation is a **defined course** — conventionally about
 * twelve weeks — with an enrolment, a session target, a progression and a
 * graduation. The system previously modelled an open-ended monitoring
 * relationship, and that has a consequence that is easy to miss: with no course
 * there is no denominator, so "adherence" cannot be computed, "completion"
 * cannot be reported, and nobody can answer whether the programme works. The
 * 2024 AHA/AACVPR statement made programme quality a core component precisely
 * because that question has to be answerable.
 *
 * Everything here is pure arithmetic over dates and counts. No clinical
 * judgement is encoded: the week count, session target and contact interval are
 * **programme policy**, set per patient by the clinician who enrols them, not
 * cut-points this file invents.
 */

enum class ProgrammeStatus { SCREENING, ENROLLED, ACTIVE, COMPLETED, WITHDRAWN, PAUSED }

data class CrProgramme(
    val startedAtMs: Long?,
    val targetWeeks: Int,
    val targetSessions: Int,
    val sessionsCompleted: Int,
    val status: ProgrammeStatus,
    /** How often a clinician is meant to make contact. Policy, set at enrolment. */
    val contactIntervalDays: Int,
    val lastContactAtMs: Long? = null,
)

data class ProgrammeProgress(
    val weeksElapsed: Int,
    val weeksRemaining: Int,
    val sessionsCompleted: Int,
    val targetSessions: Int,
    /** 0..1 against the session target — the adherence denominator that did not
     *  previously exist. */
    val sessionFraction: Double,
    /** 0..1 through the calendar course. */
    val timeFraction: Double,
    /**
     * Sessions the patient would have completed by now to finish on time, minus
     * what they have. Positive = behind. Descriptive, not a judgement.
     */
    val sessionsBehind: Int,
    val eligibleToComplete: Boolean,
)

object Programme {

    const val DAY_MS = 86_400_000L
    const val WEEK_MS = 7 * DAY_MS

    /** Conventional Phase-II defaults. Overridable per patient at enrolment —
     *  they are the usual shape of the course, not a rule about any patient. */
    const val DEFAULT_WEEKS = 12
    const val DEFAULT_SESSIONS = 36
    const val DEFAULT_CONTACT_DAYS = 7

    fun progress(p: CrProgramme, nowMs: Long): ProgrammeProgress {
        val start = p.startedAtMs
        val weeksElapsed = if (start == null) 0 else
            ((nowMs - start).coerceAtLeast(0L) / WEEK_MS).toInt()
        val weeksRemaining = (p.targetWeeks - weeksElapsed).coerceAtLeast(0)
        val timeFraction = if (start == null || p.targetWeeks <= 0) 0.0 else
            ((nowMs - start).toDouble() / (p.targetWeeks * WEEK_MS)).coerceIn(0.0, 1.0)
        val sessionFraction = if (p.targetSessions <= 0) 0.0 else
            (p.sessionsCompleted.toDouble() / p.targetSessions).coerceIn(0.0, 1.0)
        val expectedByNow = (timeFraction * p.targetSessions).roundToInt()
        return ProgrammeProgress(
            weeksElapsed = weeksElapsed,
            weeksRemaining = weeksRemaining,
            sessionsCompleted = p.sessionsCompleted,
            targetSessions = p.targetSessions,
            sessionFraction = sessionFraction,
            timeFraction = timeFraction,
            sessionsBehind = (expectedByNow - p.sessionsCompleted).coerceAtLeast(0),
            // "Eligible to complete" is not "completed": graduation stays a
            // clinician's decision, and this only says the course has been served.
            eligibleToComplete = p.status == ProgrammeStatus.ACTIVE &&
                p.sessionsCompleted >= p.targetSessions,
        )
    }

    /**
     * Whether a clinician contact is due (Tier 2 item 6).
     *
     * A scheduled human is the component every remote-CR programme with outcome
     * data has and this system did not. Contact is what the technology carries,
     * not the other way round — so "who is overdue" has to be a first-class
     * question the doctor's screen can answer.
     *
     * A patient never contacted counts from enrolment, not from never: otherwise
     * a patient enrolled and then forgotten is silently never due.
     */
    fun contactDueAtMs(p: CrProgramme): Long? {
        if (p.status != ProgrammeStatus.ACTIVE && p.status != ProgrammeStatus.ENROLLED) return null
        val from = p.lastContactAtMs ?: p.startedAtMs ?: return null
        return from + p.contactIntervalDays * DAY_MS
    }

    fun contactOverdueDays(p: CrProgramme, nowMs: Long): Int {
        val due = contactDueAtMs(p) ?: return 0
        return ((nowMs - due) / DAY_MS).toInt().coerceAtLeast(0)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Home-based CR eligibility (Tier 1 item 5)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The eligibility gate that did not exist — anyone could be enrolled.
 *
 * The AACVPR/AHA/ACC home-based CR statement scopes remote delivery to *selected
 * clinically stable low-to-moderate-risk patients*, and lists factors beyond
 * cardiac risk that must be weighed. Two of them matter more here than in the
 * source literature:
 *
 * - **Emergency-services access.** Home-based CR assumes that when something
 *   goes wrong someone can reach the patient. Where that assumption is weaker
 *   the eligibility bar must be *higher*, not lower — the opposite of the
 *   intuition that remote care is for people far from hospitals.
 * - **Connectivity**, which determines whether monitoring data arrives at all.
 *
 * This is a **checklist that records a clinician's answers**, not an algorithm
 * that decides. It returns the concerns it found and whether any is blocking;
 * the decision, and the override, belong to the person signing the enrolment.
 */
data class EligibilityAnswers(
    val clinicallyStable: Boolean? = null,
    val riskBand: String? = null,          // 'low' | 'moderate' | 'high'
    val fallRisk: Boolean? = null,
    val cognitiveBarrier: Boolean? = null,
    val uncontrolledHypoxaemia: Boolean? = null,
    val severePulmonaryHypertension: Boolean? = null,
    val emergencyServicesReachable: Boolean? = null,
    val hasSupportAtHome: Boolean? = null,
    val reliableConnectivity: Boolean? = null,
    val canUseTheApp: Boolean? = null,
)

data class EligibilityConcern(val key: String, val text: String, val blocking: Boolean)

data class EligibilityReview(
    val concerns: List<EligibilityConcern>,
    val unanswered: List<String>,
    val complete: Boolean,
) {
    val blocking: List<EligibilityConcern> get() = concerns.filter { it.blocking }
    /** Never "eligible" — only "nothing blocking was recorded". The distinction is
     *  the whole point: a clinician enrols a patient, this does not. */
    val nothingBlocking: Boolean get() = complete && blocking.isEmpty()
}

object HbcrEligibility {

    fun review(a: EligibilityAnswers): EligibilityReview {
        val concerns = mutableListOf<EligibilityConcern>()
        val unanswered = mutableListOf<String>()

        fun check(value: Boolean?, key: String, concernWhen: Boolean, text: String, blocking: Boolean) {
            if (value == null) { unanswered += key; return }
            if (value == concernWhen) concerns += EligibilityConcern(key, text, blocking)
        }

        check(a.clinicallyStable, "clinicallyStable", false,
            "Not recorded as clinically stable. Home-based rehabilitation is scoped to stable patients.", true)
        check(a.emergencyServicesReachable, "emergencyServicesReachable", false,
            "Emergency help cannot reliably reach this patient. This is the assumption home-based " +
                "delivery rests on, and it is weaker here than in the guidance this checklist comes from.", true)
        check(a.uncontrolledHypoxaemia, "uncontrolledHypoxaemia", true,
            "Poorly controlled hypoxaemia recorded.", true)
        check(a.severePulmonaryHypertension, "severePulmonaryHypertension", true,
            "Severe pulmonary hypertension recorded.", true)

        check(a.fallRisk, "fallRisk", true,
            "Fall risk recorded — unsupervised exercise needs a plan for it.", false)
        check(a.cognitiveBarrier, "cognitiveBarrier", true,
            "Cognitive barrier recorded — instructions and consent may need a carer.", false)
        check(a.hasSupportAtHome, "hasSupportAtHome", false,
            "Nobody at home to help if the patient becomes unwell during exercise.", false)
        check(a.reliableConnectivity, "reliableConnectivity", false,
            "Unreliable connectivity — monitoring data may arrive late or not at all.", false)
        check(a.canUseTheApp, "canUseTheApp", false,
            "Difficulty using the app. Digital literacy is a documented cause of drop-out in " +
                "remote programmes, including in settings with far more of it than this one.", false)

        if (a.riskBand == null) unanswered += "riskBand"
        else if (a.riskBand == "high") {
            concerns += EligibilityConcern(
                "riskBand",
                "High cardiac risk. Home-based delivery is scoped to low-to-moderate risk; " +
                    "enrolling anyway is a decision that should be recorded with a reason.",
                blocking = true,
            )
        }

        return EligibilityReview(concerns, unanswered, unanswered.isEmpty())
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Risk-factor targets (Tier 2 item 8)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Measuring a risk factor and *managing* it are different things, and the system
 * did only the first: blood pressure, lipids, glucose and weight were all
 * recorded, none had a target, so none had a control status.
 *
 * **Every target here is supplied per patient by a clinician.** This file holds
 * no default values whatsoever — not even conventional ones — because a target
 * is exactly the kind of clinical cut-point rule #1 covers. With no target set,
 * [status] returns [Control.NO_TARGET] and the value is shown as a plain number.
 */
enum class Control { AT_TARGET, ABOVE_TARGET, BELOW_TARGET, NO_TARGET, NO_VALUE }

data class RiskTarget(
    val key: String,
    /** Inclusive bounds; either may be null for a one-sided target. */
    val targetMax: Double? = null,
    val targetMin: Double? = null,
    val unit: String? = null,
)

object RiskFactors {
    fun status(target: RiskTarget?, value: Double?): Control = when {
        target == null || (target.targetMax == null && target.targetMin == null) -> Control.NO_TARGET
        value == null -> Control.NO_VALUE
        target.targetMax != null && value > target.targetMax -> Control.ABOVE_TARGET
        target.targetMin != null && value < target.targetMin -> Control.BELOW_TARGET
        else -> Control.AT_TARGET
    }

    /** Body-mass index. Arithmetic, not a judgement — the bands that turn a BMI
     *  into a category are a clinical cut-point and are not here. */
    fun bmi(weightKg: Double?, heightCm: Double?): Double? {
        if (weightKg == null || heightCm == null || heightCm <= 0) return null
        val m = heightCm / 100.0
        return weightKg / (m * m)
    }
}
