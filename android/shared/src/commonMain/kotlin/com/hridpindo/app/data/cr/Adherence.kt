package com.hridpindo.app.data.cr

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Adherence: what was prescribed, against what was actually done.
 *
 * ### Why this did not exist before
 * The system counted things a patient did but had nothing to divide by. A
 * "session count" with no prescription behind it is a numerator without a
 * denominator, which is why the doctor's screen could only ever show a list of
 * raw medication logs and the AI summary could only describe adherence in prose.
 * `cr_enrollments` and `rehab_exercises` now supply the denominator.
 *
 * ### Why three numbers rather than one
 * A single percentage hides the thing a clinician most needs to know: **which
 * part failed**. A patient attending every session at half the prescribed
 * intensity and one attending half the sessions properly can score identically
 * and need opposite interventions. So completion, dose and intensity are
 * reported separately and never averaged together.
 *
 * ### What this file will not do
 * It computes fractions. It does not label anyone as adherent or non-adherent:
 * that is a judgement about a patient and needs a clinician's sign-off exactly
 * like every other cut-point (rule #1). Every result carries the counts it came
 * from so the reader can see how thin the evidence is.
 */

/** One prescribed exercise line: how often, and for how long each time. */
data class PrescribedExercise(
    val id: Int,
    val frequencyPerWeek: Int,
    val targetDurationMin: Int?,
)

/** One session the patient actually performed and a human accepted as real. */
data class PerformedSession(
    val startedAtMs: Long,
    val durationMin: Int?,
    /** Seconds inside the prescribed heart-rate zone; null when no strap backed it. */
    val inZoneSec: Int? = null,
    /**
     * Mean accelerometer activity across the session, from `detected_sessions`.
     * Null when the session was logged by hand with no strap behind it.
     *
     * This exists because heart rate alone cannot score effort in this
     * population: §4.7.4 measured predicted maximum heart rate overshooting by
     * **+62.7 bpm**, and only 1 patient in 79 reached 85% of their predicted
     * maximum. A prescribed zone derived from that formula is unreachable for
     * most of them, so `inZoneSec` reads near-zero for a patient exercising
     * exactly as told. Movement does not depend on any predicted rate.
     */
    val meanActivity: Double? = null,
    /** Null when the session was logged by hand rather than measured. */
    val sessionSeconds: Int? = null,
)

/** A functional or movement test assigned to the patient's programme. */
data class AssignedTest(
    val id: Int,
    val assignedAtMs: Long,
    /** When a result was recorded; null while the test is still outstanding. */
    val completedAtMs: Long? = null,
)

data class ExerciseAdherence(
    /** Sessions done ÷ sessions prescribed for the period. */
    val completion: Double,
    val sessionsPerformed: Int,
    val sessionsPrescribed: Int,
    /** Time achieved ÷ time prescribed, each session capped at its own target. */
    val dose: Double?,
    val minutesPerformed: Int,
    val minutesPrescribed: Int,
    /**
     * Time in the prescribed zone ÷ measured time. **Null means not measurable**,
     * never zero: a hand-logged session carries no intensity evidence, and
     * scoring it zero would penalise a patient for not owning a strap.
     */
    val intensity: Double?,
    val measuredSessions: Int,
    val periodWeeks: Double,
    /**
     * Fraction of logged sessions the accelerometer actually backs: the patient
     * moved clearly more than they do at rest. Null when too few sessions carry
     * movement data, or when no resting reference exists for this patient.
     *
     * This is the component that does not depend on the patient's honesty, and
     * it is deliberately a verification rate rather than an effort score — "is
     * this real", not "how hard". Self-referencing, like every threshold in this
     * system that has survived contact with real patients (§4.7.2, §4.7.4).
     */
    val verified: Double?,
    val verifiedSessions: Int,
    /**
     * One number, 0..1, over whichever components were measurable.
     *
     * **The components are not averaged to hide them** — they remain on the
     * record above, and any surface showing this figure shows them too. The
     * composite exists because a doctor triaging thirty patients needs one column
     * to sort by, and because "is this patient engaging at all" is a different
     * question from "which part failed".
     *
     * **It carries no verdict.** There is no band, no threshold, no "good" or
     * "poor". A number is reported; a clinician supplies the meaning. Weighting
     * is configurable precisely because deciding that completion matters more
     * than intensity is a medical judgement this file may not make (rule #1).
     */
    val overall: Double,
    val overallComponents: Int,
)

data class TestAdherence(
    val completion: Double,
    val completed: Int,
    val assigned: Int,
    /** Assigned, no result yet. The actionable state. */
    val outstanding: Int,
    /** Median days from assignment to result, over completed tests only.
     *  A test done six weeks late is not the same as one done on time, and a
     *  completion percentage alone cannot tell them apart. */
    val medianLatencyDays: Double?,
)

object Adherence {

    /** Below this many days a rate is too noisy to be worth showing. */
    const val MIN_PERIOD_DAYS = 7

    /** Fewer movement-backed sessions than this and the rate is noise. */
    const val MIN_MOVEMENT_SESSIONS = 3

    /**
     * How far above their own resting activity a session must sit to count as
     * device-verified. Relative to the patient, never absolute — an absolute
     * activity count has no meaning across devices, which is the same reason
     * `WearInsights` thresholds on a quantile.
     *
     * 2x is deliberately generous: the question is whether the patient moved at
     * all, not whether they moved enough. "Enough" is a clinical judgement and
     * this file does not make those.
     */
    const val VERIFIED_ACTIVITY_RATIO = 2.0

    // ── composite weights ───────────────────────────────────────────────────
    //
    // Equal by default, and that default is a placeholder, not a finding. How
    // much attendance matters against effort is a clinical judgement and belongs
    // to the medical director (rule #1); these constants exist so the decision has
    // somewhere to land, and so no weighting is silently baked into the arithmetic.
    //
    // Reported alongside the score: `overallComponents` says how many of the four
    // were measurable, because a composite over two components is a weaker claim
    // than one over four and the reader is entitled to see which they are looking at.
    const val WEIGHT_COMPLETION = 1.0
    const val WEIGHT_DOSE = 1.0
    const val WEIGHT_VERIFIED = 1.0
    const val WEIGHT_INTENSITY = 1.0

    fun exercise(
        prescribed: List<PrescribedExercise>,
        performed: List<PerformedSession>,
        periodStartMs: Long,
        periodEndMs: Long,
        /** This patient's own resting activity level, from their wears. Null when
         *  they have never worn a strap quietly enough to establish one. */
        restingActivity: Double? = null,
    ): ExerciseAdherence? {
        val days = (periodEndMs - periodStartMs).toDouble() / Programme.DAY_MS
        if (days < MIN_PERIOD_DAYS || prescribed.isEmpty()) return null
        val weeks = days / 7.0

        val inPeriod = performed.filter { it.startedAtMs in periodStartMs..periodEndMs }

        // ── completion ──
        val prescribedSessions = (prescribed.sumOf { it.frequencyPerWeek } * weeks).roundToInt()
        val completion = if (prescribedSessions <= 0) 0.0
        else (inPeriod.size.toDouble() / prescribedSessions).coerceIn(0.0, 1.0)

        // ── dose ──
        // Each session is capped at its own target before summing. Without the
        // cap one two-hour session masks three that never happened, and the
        // number ends up rewarding exactly the behaviour rehabilitation exists
        // to prevent.
        val targetPerSession = prescribed.mapNotNull { it.targetDurationMin }
            .takeIf { it.isNotEmpty() }?.average()
        val minutesPrescribed = targetPerSession?.let { (it * prescribedSessions).roundToInt() } ?: 0
        val minutesPerformed = if (targetPerSession == null) {
            inPeriod.sumOf { it.durationMin ?: 0 }
        } else {
            inPeriod.sumOf { min(it.durationMin ?: 0, targetPerSession.roundToInt()) }
        }
        val dose = if (minutesPrescribed > 0)
            (minutesPerformed.toDouble() / minutesPrescribed).coerceIn(0.0, 1.0) else null

        // ── intensity ──
        val measured = inPeriod.filter { it.inZoneSec != null && (it.sessionSeconds ?: 0) > 0 }
        val intensity = if (measured.isEmpty()) null else {
            val inZone = measured.sumOf { it.inZoneSec ?: 0 }.toDouble()
            val total = measured.sumOf { it.sessionSeconds ?: 0 }.toDouble()
            if (total <= 0) null else (inZone / total).coerceIn(0.0, 1.0)
        }

        // ── verification: how much of this is backed by the device? ──
        //
        // NOT "how hard did they work" — "is this real". A session is verified
        // when the accelerometer says the patient moved clearly more than they do
        // at rest. That is the question self-reporting cannot answer, and the one
        // a doctor needs before reading any of the other numbers.
        //
        // An earlier version scored session activity against the MEDIAN of the
        // patient's own sessions. It measured consistency, not effort: a patient
        // whose sessions were uniformly negligible scored 1.0, identical to one
        // working properly. Comparing against their own REST fixes that, and keeps
        // the self-referencing form that is the only kind that has survived
        // contact with real patients here (§4.7.2, §4.7.4).
        val verifiable = inPeriod.filter { (it.meanActivity ?: 0.0) > 0.0 }
        val verified = if (restingActivity == null || restingActivity <= 0.0 ||
            verifiable.size < MIN_MOVEMENT_SESSIONS
        ) null else {
            val floor = restingActivity * VERIFIED_ACTIVITY_RATIO
            val backed = verifiable.count { (it.meanActivity ?: 0.0) >= floor }
            (backed.toDouble() / inPeriod.size).coerceIn(0.0, 1.0)
        }

        // ── composite ──
        // Measurable components only. A patient without a strap is scored on what
        // they have, not penalised to zero for hardware they do not own — the same
        // reason `intensity` reports null rather than 0.
        val parts = listOfNotNull(
            completion to WEIGHT_COMPLETION,
            dose?.let { it to WEIGHT_DOSE },
            verified?.let { it to WEIGHT_VERIFIED },
            intensity?.let { it to WEIGHT_INTENSITY },
        )
        val wsum = parts.sumOf { it.second }
        val overall = if (wsum <= 0.0) 0.0
        else (parts.sumOf { it.first * it.second } / wsum).coerceIn(0.0, 1.0)

        return ExerciseAdherence(
            completion = completion,
            sessionsPerformed = inPeriod.size,
            sessionsPrescribed = prescribedSessions,
            dose = dose,
            minutesPerformed = minutesPerformed,
            minutesPrescribed = minutesPrescribed,
            intensity = intensity,
            measuredSessions = measured.size,
            periodWeeks = weeks,
            verified = verified,
            verifiedSessions = verifiable.size,
            overall = overall,
            overallComponents = parts.size,
        )
    }

    /**
     * Functional and movement tests. A different shape from exercise: tests are
     * discrete assignments, not weekly frequencies, so the useful pair is
     * "how many were done" and "how long did they take to happen".
     */
    fun tests(assigned: List<AssignedTest>): TestAdherence? {
        if (assigned.isEmpty()) return null
        val done = assigned.filter { it.completedAtMs != null }
        val latencies = done
            .map { (it.completedAtMs!! - it.assignedAtMs).toDouble() / Programme.DAY_MS }
            .filter { it >= 0 }
            .sorted()
        val median = when {
            latencies.isEmpty() -> null
            latencies.size % 2 == 1 -> latencies[latencies.size / 2]
            else -> (latencies[latencies.size / 2 - 1] + latencies[latencies.size / 2]) / 2.0
        }
        return TestAdherence(
            completion = done.size.toDouble() / assigned.size,
            completed = done.size,
            assigned = assigned.size,
            outstanding = assigned.size - done.size,
            medianLatencyDays = median,
        )
    }
}
