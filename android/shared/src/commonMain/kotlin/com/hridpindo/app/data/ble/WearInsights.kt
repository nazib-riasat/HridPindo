package com.hridpindo.app.data.ble

import com.hridpindo.app.data.Tuning
import kotlin.math.roundToInt

/**
 * What a wear tells us **without anyone pressing a button** (Block 3.11).
 *
 * ### Why this exists
 * The friction that kills adherence is not the strap — it is the ritual around
 * it: open the app, find the screen, connect, press start, press stop, press
 * "begin recovery", sit still for a minute. A patient who has to do that will do
 * it for a week. The strap is already on the chest and already streaming, so
 * everything in that ritual except *wearing it* is ceremony we imposed.
 *
 * ### The line this file will not cross
 * Detecting **activity** is a behavioural inference from movement and rate. It
 * is not a statement about the patient's heart, and nothing here judges a rhythm
 * (BLOCK3 §6). Two rules keep it that way:
 *
 * 1. **Every threshold is relative to the patient's own wear** — activity is
 *    compared against that person's own quiet minutes, and heart rate against
 *    the resting rate measured in the same recording. There is no absolute "above
 *    X bpm means exercise" anywhere in this file, because an absolute boundary is
 *    a clinical cut-point and this project does not set those without a
 *    clinician's signature (rule #1). It is the same argument that made
 *    [SegmentDetector] rank rather than threshold.
 * 2. **Every result carries the rule that produced it.** A detected bout that
 *    cannot say why it was detected is an assertion; one that can is an
 *    observation. Surfaces show the rule beside the number, and a test asserts
 *    the rule text contains no interpretive word.
 *
 * ### And what it still refuses to do
 * A 6-minute walk test is a *protocol* — a measured course, standard
 * instructions, standard encouragement — not a shape in the data. Detecting that
 * someone walked for six minutes and calling it a 6MWT would be inventing a
 * clinical result, so nothing here does that. Protocolised tests stay deliberate;
 * see `RUN_CHECKLIST` §20.
 */

/** A stretch of the wear the patient was moving and their rate was up. */
data class ActivityBout(
    val startMs: Long,
    val endMs: Long,
    val minutes: Int,
    val meanHr: Double?,
    val peakHr: Int?,
    /** Mean of the wear-relative activity score across the bout; null with no accelerometer. */
    val meanActivity: Double?,
    /** Why this stretch was picked out. Travels with the bout to every surface. */
    val rule: String,
) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Heart-rate recovery — the fall in rate in the minute after effort stops.
 *
 * The arithmetic is the standard one (rate at the end of effort minus rate
 * [Tuning.HRR_WINDOW_SEC] later) and is unchanged from the manual flow in
 * `HrLiveScreen`; the only new thing is that a bout ending decides *when* to
 * measure it, instead of the patient pressing a button. Returned only when the
 * recovery window is actually usable — see [WearInsights.recovery].
 */
data class HeartRateRecovery(
    val peakHr: Int,
    val hrAfterWindow: Int,
    val windowSec: Int,
    val rule: String,
) {
    val dropBpm: Int get() = peakHr - hrAfterWindow
}

/**
 * Resting heart rate derived from the wear.
 *
 * Better than the 60-second seated measurement it replaces, not merely more
 * convenient: an all-day or overnight wear contains genuinely quiet minutes,
 * whereas a patient who has just walked to the clinic and sat down for a minute
 * has not reached rest. [stillnessUsed] records whether the accelerometer was
 * able to confirm the minutes were quiet, because a resting rate chosen on rate
 * alone is a weaker claim and should not be presented as the same thing.
 */
data class RestingHrEstimate(
    val bpm: Double,
    val windowMin: Int,
    val stillnessUsed: Boolean,
    val rule: String,
)

object WearInsights {

    /** Bumped when a detection rule changes, so a re-run is a new generation
     *  rather than a silent overwrite — same contract as `HRV_ANALYSIS_VERSION`.
     *
     *  **2 (2026-08-10):** two changes land together and both alter what this
     *  detector reports, so bouts from version 1 are not comparable with these.
     *  (a) C35 — `activityCounts` is populated at last, so detection uses movement
     *  *and* rate instead of rate alone, and `recovery()` can return a value.
     *  (b) C36 — the three bout constants retuned against 98 real wears. */
    const val INSIGHTS_VERSION = 2

    // ── stillness, measured against the wear's own distribution ─────────────

    /**
     * Activity thresholds are taken from this wear's own quantiles rather than
     * from fixed counts. Accelerometer "activity counts" have no standard unit —
     * they depend on rate, range and the integration window — so a constant here
     * would be meaningless across devices and would silently change meaning if
     * [Tuning.ACC_RATE_HZ] were ever retuned. A quantile cannot drift that way.
     */
    private fun quantile(sorted: List<Double>, q: Double): Double? {
        if (sorted.isEmpty()) return null
        val idx = ((sorted.size - 1) * q).roundToInt().coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }

    /**
     * The wear's own quiet level: the [Tuning.STILL_QUANTILE] of its activity
     * counts. Null when there are too few accelerometer minutes to describe a
     * distribution at all — that is "movement unavailable", and callers fall back
     * to rate alone and say so, rather than inventing a threshold from three
     * points.
     *
     * A minute counts as **moving** when its activity is *strictly above* this
     * level. Strictly, and against the quiet quarter rather than the median, for
     * a reason worth recording: a wear where the patient never moved has a flat
     * activity distribution, and "above the median" is trivially true of a flat
     * distribution — so a median test would read a patient sitting still with a
     * raised rate as exercising, which is exactly the confusion this detector
     * exists to avoid. Against the quiet level, a flat wear correctly yields no
     * movement at all.
     */
    private fun quietLevel(
        rollups: List<MinuteRollup>,
        stillQuantile: Double = Tuning.STILL_QUANTILE,
    ): Double? {
        val acts = rollups.mapNotNull { it.activityCounts }.sorted()
        if (acts.size < Tuning.BOUT_MIN_ACTIVITY_MINUTES) return null
        return quantile(acts, stillQuantile)
    }

    private fun isMoving(m: MinuteRollup, quiet: Double): Boolean {
        val act = m.activityCounts ?: return false
        return act > quiet
    }

    // ── resting heart rate ─────────────────────────────────────────────────

    /**
     * Lowest sustained rate over [windowMin] *contiguous* minutes, preferring
     * minutes the accelerometer confirms were quiet.
     *
     * Contiguity matters and is inherited from [HrRollup.lowestSustainedHr]: a
     * gap in the recording must not be bridged, or a dropout reads as a very low
     * resting rate — the most dangerous possible direction for this number to be
     * wrong in, since it feeds the Karvonen target zone.
     */
    fun restingHr(
        rollups: List<MinuteRollup>,
        windowMin: Int = Tuning.RESTING_HR_WINDOW_MIN,
    ): RestingHrEstimate? {
        if (rollups.isEmpty()) return null
        val stillCut = quietLevel(rollups)

        val usable = rollups.filter { it.quality >= Tuning.SEGMENT_MIN_QUALITY && it.hrMean != null }
        val still = if (stillCut == null) usable else {
            usable.filter { it.activityCounts != null && it.activityCounts <= stillCut }
        }

        // Prefer confirmed-quiet minutes; fall back to all usable minutes if the
        // quiet ones never line up into a contiguous window (a restless wear).
        val fromStill = HrRollup.lowestSustainedHr(still, windowMin)
        val stillnessUsed = stillCut != null && fromStill != null
        val bpm = fromStill ?: HrRollup.lowestSustainedHr(usable, windowMin) ?: return null

        return RestingHrEstimate(
            bpm = bpm,
            windowMin = windowMin,
            stillnessUsed = stillnessUsed,
            rule = if (stillnessUsed) {
                "lowest mean rate over $windowMin contiguous minutes with movement in " +
                    "this wear's quietest quarter"
            } else {
                "lowest mean rate over $windowMin contiguous minutes; movement not " +
                    "available, so quiet minutes could not be confirmed"
            },
        )
    }

    // ── activity bouts ─────────────────────────────────────────────────────

    /**
     * Contiguous stretches where the patient was moving and their rate was up.
     *
     * Requires **both** signals when the accelerometer is present. Rate alone
     * cannot separate exercise from a fright, a fever or a flight of stairs, and
     * movement alone cannot separate exercise from a bus ride. Requiring both is
     * what keeps this an activity detector rather than a cardiac one.
     *
     * Hysteresis ([Tuning.BOUT_GAP_MINUTES]) stops one quiet minute — a pause at
     * a kerb, a dropped notification — from splitting a single walk into three
     * sessions in the doctor's adherence view.
     */
    /**
     * The four detection constants are parameters defaulting to [Tuning], so a
     * sweep can measure them (TRAINING_PLAN §3.2b) without a fork of this file
     * that could drift from what ships. Every existing caller is unaffected.
     */
    fun bouts(
        rollups: List<MinuteRollup>,
        restingHr: Double? = restingHr(rollups)?.bpm,
        minMinutes: Int = Tuning.BOUT_MIN_MINUTES,
        hrRiseBpm: Double = Tuning.BOUT_HR_RISE_BPM,
        gapMinutes: Int = Tuning.BOUT_GAP_MINUTES,
        stillQuantile: Double = Tuning.STILL_QUANTILE,
    ): List<ActivityBout> {
        if (rollups.isEmpty() || restingHr == null) return emptyList()
        val sorted = rollups.sortedBy { it.minuteStartMs }
        val quiet = quietLevel(sorted, stillQuantile)
        val hrCut = restingHr + hrRiseBpm

        fun qualifies(m: MinuteRollup): Boolean {
            if (m.quality < Tuning.SEGMENT_MIN_QUALITY) return false
            val hr = m.hrMean ?: return false
            if (hr < hrCut) return false
            // With movement available, demand it too. Without it, rate alone has
            // to carry the decision — recorded in the rule text so a reader knows
            // this bout rests on weaker evidence than one backed by both.
            return if (quiet != null) isMoving(m, quiet) else true
        }

        val rule = if (quiet != null) {
            "rate at least ${hrRiseBpm.roundToInt()} bpm above this wear's own " +
                "resting rate (${restingHr.roundToInt()} bpm) with movement above this wear's " +
                "quietest quarter, for $minMinutes minutes or more"
        } else {
            "rate at least ${hrRiseBpm.roundToInt()} bpm above this wear's own " +
                "resting rate (${restingHr.roundToInt()} bpm) for $minMinutes " +
                "minutes or more; movement not available"
        }

        val out = mutableListOf<ActivityBout>()
        var run = mutableListOf<MinuteRollup>()
        var gap = 0

        fun close() {
            // Trim trailing minutes absorbed by the hysteresis — but a bout ends
            // when the EFFORT ends, not when the heart rate dips below a line
            // (C48).
            //
            // A bout begins on rate AND movement together, and it used to end on
            // rate alone: any trailing minute failing `qualifies` was trimmed,
            // even while the accelerometer said the patient was plainly still
            // going. Measured on a real wear: heart rate read 96.2 and 96.8
            // against a 97.4 threshold — short by 1.2 bpm — during two minutes of
            // unmistakable walking (activity 0.136 and 0.148 against a 0.130 bout
            // mean). The bout ended two minutes early, so the recovery window
            // landed mid-walk and `recovery()` could never fire.
            //
            // A trailing minute therefore continues the effort while movement is
            // still at [Tuning.RECOVERY_MAX_ACTIVITY_FRACTION] of the bout's own
            // level. That is deliberately the SAME constant `recovery()` uses to
            // decide the patient has stopped, which makes the two agree by
            // construction: the bout ends exactly where recovery becomes
            // admissible, and there is no window that is neither.
            val coreActivity = run.filter { qualifies(it) }
                .mapNotNull { it.activityCounts }
                .let { if (it.isEmpty()) null else it.average() }

            fun continuesEffort(m: MinuteRollup): Boolean {
                if (qualifies(m)) return true
                val a = m.activityCounts ?: return false
                val core = coreActivity ?: return false
                return a >= core * Tuning.RECOVERY_MAX_ACTIVITY_FRACTION
            }

            while (run.isNotEmpty() && !continuesEffort(run.last())) run.removeAt(run.size - 1)
            if (run.size >= minMinutes) {
                val hrs = run.mapNotNull { it.hrMean }
                val acts = run.mapNotNull { it.activityCounts }
                out += ActivityBout(
                    startMs = run.first().minuteStartMs,
                    endMs = run.last().minuteStartMs + HrRollup.MINUTE_MS,
                    minutes = run.size,
                    meanHr = if (hrs.isEmpty()) null else hrs.average(),
                    peakHr = run.mapNotNull { it.hrMax }.maxOrNull(),
                    meanActivity = if (acts.isEmpty()) null else acts.average(),
                    rule = rule,
                )
            }
            run = mutableListOf()
            gap = 0
        }

        for (m in sorted) {
            val contiguous = run.isEmpty() ||
                m.minuteStartMs - run.last().minuteStartMs == HrRollup.MINUTE_MS
            // A break in the recording ends the bout outright — bridging it would
            // invent minutes the strap never saw.
            if (!contiguous) close()
            if (qualifies(m)) {
                run.add(m); gap = 0
            } else if (run.isNotEmpty()) {
                gap++
                if (gap > gapMinutes) close() else run.add(m)
            }
        }
        close()
        return out
    }

    // ── heart-rate recovery ────────────────────────────────────────────────

    /**
     * The fall in rate in the minute after [bout] ends.
     *
     * Returns null — never a number — when the window cannot support one:
     * missing minutes, poor coverage, or the patient never actually stopped. A
     * recovery figure computed across continued effort is not a low recovery, it
     * is a wrong one, and this measurement is prognostic enough that publishing a
     * wrong value is worse than publishing none.
     */
    fun recovery(
        rollups: List<MinuteRollup>,
        bout: ActivityBout,
        windowSec: Int = Tuning.HRR_WINDOW_SEC,
    ): HeartRateRecovery? {
        val peak = bout.peakHr ?: return null
        val windowMin = (windowSec + 59) / 60
        val sorted = rollups.sortedBy { it.minuteStartMs }

        val after = sorted.filter { it.minuteStartMs >= bout.endMs }
            .take(windowMin)
        if (after.size < windowMin) return null
        // Contiguous, and continuous with the bout: a gap means we do not know
        // what happened in between.
        if (after.first().minuteStartMs != bout.endMs) return null
        if (after.zipWithNext().any { it.second.minuteStartMs - it.first.minuteStartMs != HrRollup.MINUTE_MS }) return null
        if (after.any { it.quality < Tuning.SEGMENT_MIN_QUALITY }) return null

        // The patient must actually have stopped. Without movement data we cannot
        // confirm that, and rather than guess we decline to publish a recovery.
        //
        // "Stopped" is judged RELATIVE TO THE EFFORT, not against the wear's
        // quietest quarter (C47). The old absolute test required the recovery
        // minute to sit inside the quietest 25% of the whole wear — a bar that a
        // deliberately still rest period sets far below anything reachable while
        // recovering, since sitting after exercise is measurably busier than
        // sitting before it. It made recovery unreachable in the one scenario it
        // exists for: measured on a real wear, 0 recoveries from a textbook
        // 12-minute seated recovery.
        val quiet = quietLevel(sorted) ?: return null
        val boutActivity = bout.meanActivity
        val stopped = if (boutActivity != null && boutActivity > 0.0) {
            val ceiling = boutActivity * Tuning.RECOVERY_MAX_ACTIVITY_FRACTION
            after.all { (it.activityCounts ?: return null) <= ceiling }
        } else {
            // A bout with no movement figure (rate-only) has nothing to be
            // relative to, so fall back to the absolute test rather than accept
            // a recovery we cannot support.
            after.none { isMoving(it, quiet) }
        }
        if (!stopped) return null

        val end = after.last().hrMean?.roundToInt() ?: return null
        // A rate that rose after effort stopped is not a recovery measurement.
        if (end >= peak) return null

        return HeartRateRecovery(
            peakHr = peak,
            hrAfterWindow = end,
            windowSec = windowSec,
            rule = "highest rate in the detected bout minus the mean rate $windowSec s after it " +
                "ended, with movement fallen to under " +
                "${(Tuning.RECOVERY_MAX_ACTIVITY_FRACTION * 100).roundToInt()}% of the effort's own level",
        )
    }
}
