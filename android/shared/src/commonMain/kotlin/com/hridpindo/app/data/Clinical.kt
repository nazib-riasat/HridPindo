package com.hridpindo.app.data

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Standard, validated cardiac formulas — **math only, safe to ship**.
 *
 * IMPORTANT: clinical CUT-POINTS / MCIDs (e.g. HRR1 ≤ 12 bpm "abnormal", TUG ≥ 13.5 s
 * fall-risk, 6MWT MCID 25 m, gait-speed MCID 0.10 m/s, STS norms) are deliberately NOT
 * encoded here. Those are clinical thresholds that require medical-director sign-off and
 * must ship configurable — see the standing clinical-thresholds rule and
 * HridPindo_Updated_Plan.md §3.5.4. This object only computes; it never judges.
 */
object Clinical {
    /** Tanaka 2001 maximal HR (preferred over Fox 220−age). */
    fun tanakaHrMax(age: Int): Int = (208.0 - 0.7 * age).roundToInt()

    /** Karvonen target HR at a given %HRR intensity (0..1). */
    fun karvonenTarget(restingHr: Int, hrMax: Int, intensity: Double): Int =
        (restingHr + intensity * (hrMax - restingHr)).roundToInt()

    /** RMSSD (ms) from successive IBI differences. Resting/wellness trend only. */
    fun rmssd(ibiMs: List<Double>): Double? {
        if (ibiMs.size < 2) return null
        val diffs = ibiMs.zipWithNext { a, b -> b - a }
        return sqrt(diffs.sumOf { it * it } / diffs.size)
    }

    /** SDNN (ms) = standard deviation of the NN/IBI intervals. */
    fun sdnn(ibiMs: List<Double>): Double? {
        if (ibiMs.size < 2) return null
        val m = ibiMs.average()
        return sqrt(ibiMs.sumOf { (it - m) * (it - m) } / (ibiMs.size - 1))
    }

    /** Chronotropic index (a value; the <0.8 "incompetence" cut-point is gated, not here). */
    fun chronotropicIndex(hrPeak: Int, restingHr: Int, hrMax: Int): Double? {
        val denom = (hrMax - restingHr).toDouble()
        if (denom <= 0.0) return null
        return (hrPeak - restingHr) / denom
    }
}
