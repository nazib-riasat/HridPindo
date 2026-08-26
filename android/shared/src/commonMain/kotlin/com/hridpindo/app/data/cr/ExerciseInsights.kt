package com.hridpindo.app.data.cr

import com.hridpindo.app.data.Tuning
import kotlin.math.roundToInt

/**
 * Interpreting what the strap saw during exercise, rather than only forwarding it.
 *
 * Until now a session produced numbers a clinician had to read raw. These are
 * the standard derived measures a cardiac rehabilitation programme actually
 * reasons with, all computed from data already captured, all from published
 * definitions rather than invented ones.
 *
 * ### The line
 * Every function here computes a **number and its rule**. None assigns a band,
 * a verdict or a risk level. Where the literature has a well-known cut-point it
 * is named in the documentation so a clinician can recognise it, but it is
 * **not applied** — that is configuration, pending sign-off (rule #1).
 */

/**
 * Chronotropic response: how much of the available heart-rate range the patient
 * actually used.
 *
 * `chronotropicIndex = (peakHR − restingHR) / (maxPredictedHR − restingHR)`
 *
 * A low value means the rate failed to rise as expected for the effort, which is
 * the measurable half of what clinicians call chronotropic incompetence. The
 * widely quoted boundary is **0.80**, and beta-blockers depress it — which is
 * why [betaBlocker] travels with the result rather than being silently ignored.
 */
data class ChronotropicResponse(
    val index: Double,
    val peakHr: Int,
    val restingHr: Int,
    val maxPredictedHr: Int,
    val betaBlocker: Boolean?,
    val rule: String,
)

/** How much of a session was spent inside the prescribed zone. */
data class ZoneAttainment(
    val fractionInZone: Double,
    val secondsInZone: Int,
    val secondsTotal: Int,
    val zoneLowBpm: Int,
    val zoneHighBpm: Int,
    val rule: String,
)

/** Direction of travel across sessions. Descriptive only. */
data class Trend(
    val first: Double,
    val last: Double,
    val changeAbsolute: Double,
    val n: Int,
    val rule: String,
) {
    val improving: Boolean get() = changeAbsolute > 0
}

object ExerciseInsights {

    /**
     * Age-predicted maximum heart rate, Tanaka (2001): `208 − 0.7 × age`.
     *
     * Tanaka rather than the older `220 − age`, which systematically
     * underestimates in older adults — exactly the population here, so the
     * difference is not academic. This is an **estimate of a population mean**
     * and carries real individual scatter; it is used only as the denominator of
     * a ratio, never as a target.
     */
    fun maxPredictedHr(age: Int): Int = (208.0 - 0.7 * age).roundToInt()

    fun chronotropic(
        peakHr: Int?,
        restingHr: Int?,
        age: Int?,
        betaBlocker: Boolean? = null,
    ): ChronotropicResponse? {
        if (peakHr == null || restingHr == null || age == null) return null
        val max = maxPredictedHr(age)
        val reserve = max - restingHr
        // A non-positive reserve means the inputs are inconsistent (a resting
        // rate at or above the predicted maximum). Returning a ratio here would
        // be arithmetic operating on nonsense.
        if (reserve <= 0) return null
        if (peakHr < restingHr) return null
        return ChronotropicResponse(
            index = (peakHr - restingHr).toDouble() / reserve,
            peakHr = peakHr,
            restingHr = restingHr,
            maxPredictedHr = max,
            betaBlocker = betaBlocker,
            rule = "(peak $peakHr − resting $restingHr) ÷ (age-predicted max $max − resting $restingHr), " +
                "maximum from Tanaka 2001 (208 − 0.7 × age)" +
                when (betaBlocker) {
                    true -> "; patient recorded as taking a beta-blocker, which lowers this"
                    false -> ""
                    null -> "; beta-blocker status not recorded"
                },
        )
    }

    fun zoneAttainment(
        secondsInZone: Int?,
        secondsTotal: Int?,
        zoneLowBpm: Int?,
        zoneHighBpm: Int?,
    ): ZoneAttainment? {
        if (secondsInZone == null || secondsTotal == null || secondsTotal <= 0) return null
        if (zoneLowBpm == null || zoneHighBpm == null) return null
        return ZoneAttainment(
            fractionInZone = (secondsInZone.toDouble() / secondsTotal).coerceIn(0.0, 1.0),
            secondsInZone = secondsInZone,
            secondsTotal = secondsTotal,
            zoneLowBpm = zoneLowBpm,
            zoneHighBpm = zoneHighBpm,
            rule = "seconds with heart rate between $zoneLowBpm and $zoneHighBpm bpm " +
                "(the prescribed zone) ÷ session length",
        )
    }

    /**
     * Change in a measure across sessions, oldest first.
     *
     * Deliberately first-versus-last rather than a fitted slope: with the handful
     * of sessions a rehabilitation programme produces, a regression line implies
     * a precision the data does not support, and a clinician can check two
     * numbers by eye.
     *
     * [higherIsBetter] exists because the direction of "good" differs by measure:
     * a rising heart-rate recovery is improvement, a rising resting rate is not.
     */
    fun trend(values: List<Double>, label: String, higherIsBetter: Boolean = true): Trend? {
        if (values.size < Tuning.TREND_MIN_SESSIONS) return null
        val first = values.first()
        val last = values.last()
        val delta = if (higherIsBetter) last - first else first - last
        return Trend(
            first = first,
            last = last,
            changeAbsolute = delta,
            n = values.size,
            rule = "$label: first of ${values.size} sessions compared with the most recent",
        )
    }

    /**
     * Heart-rate recovery across sessions. Improvement in HRR is one of the
     * clearest signals that rehabilitation is working, and it is the measure the
     * programme most directly moves.
     */
    fun hrrTrend(hrrBySessionOldestFirst: List<Int>): Trend? =
        trend(hrrBySessionOldestFirst.map { it.toDouble() }, "1-minute heart-rate recovery", higherIsBetter = true)

    /** Resting heart rate across wears. Falling is the improvement direction. */
    fun restingHrTrend(restingByWearOldestFirst: List<Double>): Trend? =
        trend(restingByWearOldestFirst, "resting heart rate", higherIsBetter = false)
}
