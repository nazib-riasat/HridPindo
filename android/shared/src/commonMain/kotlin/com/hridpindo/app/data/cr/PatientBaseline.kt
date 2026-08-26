package com.hridpindo.app.data.cr

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What is normal **for this patient**, learned from their own history.
 *
 * ### The gap this closes
 * Everything else in this product compares within a single session: a minute is
 * "movement" if it beats the quiet quarter of *that wear*, effort is measured
 * against the resting rate *in the same wear*. That was the right call — it
 * avoided seeding absolute cut-points (rule #1) — but it means every wear starts
 * from nothing. The system could not say *"that session was unusually hard for
 * him"*, which is the clinically interesting sentence and the one a rehab
 * clinician actually reasons in.
 *
 * This holds a rolling per-patient reference so it can.
 *
 * ### Why robust statistics rather than mean and standard deviation
 * A cardiac rehabilitation history is short, irregular and contains genuine
 * outliers — the day someone attempted too much, the wear that ended when the
 * strap slipped. A mean chases those; a **median with MAD spread** does not. With
 * twelve sessions, one bad one should not redefine normal.
 *
 * ### This is a statistical statement, never a clinical one
 * "Unusual for this patient" is a claim about *their distribution*, not about
 * their heart. Nothing here is a cut-point in the rule #1 sense: no value is
 * called high, low, abnormal or dangerous, and the deviation threshold is a
 * statistical convention that travels with every result. A doctor reads
 * "40 minutes, where this patient's usual is 18" and does the clinical thinking
 * themselves.
 *
 * ### Two traps, both handled here
 * 1. **Cold start.** Below [MIN_SESSIONS] there is no distribution, only a few
 *    points. Comparison returns null and the surface must say *"not enough
 *    history yet"* — never compare against one previous walk.
 * 2. **Drift.** A baseline recomputed over a rolling window silently follows a
 *    patient who is slowly deteriorating, and then stops noticing. That is why
 *    the database keeps an append-only history alongside the current snapshot,
 *    and why this is evidence *beside* the clinician's assessment rather than a
 *    replacement for it — the same line [RiskEvidence] holds.
 */

/** One metric's learned centre and spread. [n] is how many sessions informed it. */
data class BaselineMetric(
    val key: String,
    val label: String,
    val unit: String,
    val usual: Double,
    /** Median absolute deviation, already scaled to be comparable with a standard
     *  deviation (×1.4826). Zero when every observation was identical. */
    val spread: Double,
    val n: Int,
)

/** A patient's reference set. Absent metrics simply have no history yet. */
data class PatientBaseline(
    val metrics: Map<String, BaselineMetric> = emptyMap(),
    val windowDays: Int = 90,
    val computedAtMs: Long? = null,
) {
    fun metric(key: String): BaselineMetric? = metrics[key]
    val isUsable: Boolean get() = metrics.values.any { it.n >= Baselines.MIN_SESSIONS }
}

/** Which way a departure points, in the patient's own terms. */
enum class Departure { ABOVE_USUAL, BELOW_USUAL, TYPICAL }

data class Deviation(
    val key: String,
    val label: String,
    val current: Double,
    val usual: Double,
    val unit: String,
    /** Distance from usual in MAD units. Null when spread is zero (every past
     *  session identical), where a ratio would be meaningless or infinite. */
    val madUnits: Double?,
    val departure: Departure,
    val unusual: Boolean,
    val n: Int,
    /** What was compared, in words, for display beside the number. */
    val rule: String,
)

object Baselines {

    /**
     * Sessions required before a baseline is offered at all.
     *
     * Below this the median is not describing a habit, it is describing a handful
     * of days. Five is the smallest number at which one outlier cannot move the
     * median past a neighbouring observation.
     */
    const val MIN_SESSIONS = 5

    /**
     * How far from usual counts as worth mentioning, in MAD units.
     *
     * **A statistical convention, not a clinical threshold.** Three scaled MADs is
     * roughly three standard deviations for well-behaved data, so on a stable
     * history this fires rarely. It says "this is far from what this person
     * usually does" and nothing whatsoever about whether that is good, bad or
     * expected — that judgement is the clinician's and this number never
     * substitutes for it.
     */
    const val UNUSUAL_MAD_UNITS = 3.0

    /** Guards against a zero or near-zero spread turning a trivial difference into
     *  a huge deviation. Expressed as a fraction of the usual value. */
    const val MIN_RELATIVE_SPREAD = 0.05

    // ── building a baseline from history ───────────────────────────────────

    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2.0
    }

    /** Median absolute deviation, scaled ×1.4826 for comparability with an SD. */
    fun mad(values: List<Double>): Double? {
        val med = median(values) ?: return null
        val devs = values.map { abs(it - med) }
        return (median(devs) ?: return null) * 1.4826
    }

    /**
     * Build one metric from a patient's past observations.
     *
     * **The current session must not be in [values].** Including it drags the
     * reference toward the very thing being judged, which flattens exactly the
     * departures this exists to surface.
     */
    fun build(key: String, label: String, unit: String, values: List<Double>): BaselineMetric? {
        if (values.size < MIN_SESSIONS) return null
        val med = median(values) ?: return null
        return BaselineMetric(key, label, unit, med, mad(values) ?: 0.0, values.size)
    }

    // ── comparing one session against it ────────────────────────────────────

    /**
     * Compare a value against the patient's own history.
     *
     * Returns null when there is not enough history — deliberately, so a caller
     * cannot accidentally render "typical" for someone who has no baseline. The
     * absence of a comparison and a finding of "normal" are different facts, the
     * same distinction [RhythmScreening] enforces.
     */
    fun compare(current: Double?, m: BaselineMetric?): Deviation? {
        // NaN is absent, not a value. Without this it reaches `units >= UNUSUAL`
        // (false for NaN) and reports TYPICAL — reassurance from a missing
        // reading, which nothing in this codebase is allowed to produce.
        if (current == null || current.isNaN() || current.isInfinite()) return null
        if (m == null || m.n < MIN_SESSIONS || m.usual.isNaN()) return null
        val floor = abs(m.usual) * MIN_RELATIVE_SPREAD
        val spread = maxOf(m.spread, floor)
        val delta = current - m.usual
        val units = if (spread > 0.0) abs(delta) / spread else null
        val unusual = units != null && units >= UNUSUAL_MAD_UNITS
        val departure = when {
            !unusual -> Departure.TYPICAL
            delta > 0 -> Departure.ABOVE_USUAL
            else -> Departure.BELOW_USUAL
        }
        return Deviation(
            key = m.key,
            label = m.label,
            current = current,
            usual = m.usual,
            unit = m.unit,
            madUnits = units,
            departure = departure,
            unusual = unusual,
            n = m.n,
            rule = "compared with this patient's own median of ${fmt(m.usual)}${sp(m.unit)} " +
                "across ${m.n} previous sessions",
        )
    }

    /** Compare every metric a baseline knows about. Silent on the ones it does not. */
    fun compareAll(current: Map<String, Double?>, baseline: PatientBaseline): List<Deviation> =
        current.mapNotNull { (k, v) -> compare(v, baseline.metric(k)) }

    /**
     * One line for a clinician's list. Names departures only, and always in the
     * patient's own terms — never "high", never "abnormal".
     */
    fun summarise(devs: List<Deviation>): String {
        val moved = devs.filter { it.unusual }
        if (devs.isEmpty()) return "No baseline yet for this patient"
        if (moved.isEmpty()) return "In line with this patient's usual"
        return moved.joinToString("; ") { d ->
            val dir = if (d.departure == Departure.ABOVE_USUAL) "above" else "below"
            "${d.label} ${fmt(d.current)}${sp(d.unit)} ($dir their usual ${fmt(d.usual)}${sp(d.unit)})"
        }
    }

    private fun fmt(v: Double): String =
        if (abs(v - v.roundToInt()) < 0.05) v.roundToInt().toString() else fmt1(v)

    private fun fmt1(v: Double): String {
        val scaled = (v * 10.0).roundToInt()
        return "${scaled / 10}.${abs(scaled % 10)}"
    }

    private fun sp(unit: String): String = if (unit.isBlank()) "" else " $unit"

    // Metric keys, shared with the SQL and the web mirror.
    const val RESTING_HR = "resting_hr"
    const val BOUT_MINUTES = "bout_minutes"
    const val HR_RISE = "hr_rise_bpm"
    const val HRR_1MIN = "hrr_1min"
    const val ACTIVITY = "activity_mean"
    const val SDNN = "sdnn"
}
