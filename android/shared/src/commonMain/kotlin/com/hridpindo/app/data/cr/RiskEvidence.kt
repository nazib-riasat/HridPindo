package com.hridpindo.app.data.cr

import kotlin.math.roundToInt

/**
 * Letting the strap influence risk, without letting software decide it.
 *
 * The AACVPR classification the doctor fills in is a **snapshot**, taken once,
 * from recalled information, and no device data reaches it. Meanwhile the strap
 * produces four measures that are independently prognostic and continuously
 * observed. This turns those into evidence a clinician can weigh.
 *
 * ### How this stays inside rule #1
 * Each signal has a published cut-point, named here so a clinician recognises
 * it. **None is applied unless it has been supplied as configuration.** With no
 * configured threshold a signal reports its value, its trend and nothing else,
 * exactly like a screening score with no approved bands.
 *
 * And the output is deliberately not a risk level. [Evidence] answers one
 * question — *has anything moved since the assessment was made?* — which is the
 * question a snapshot cannot answer. Combining it into a number would be
 * re-deciding the classification, which is the doctor's.
 */

/** Which way a change points, in clinical terms. */
enum class Direction { WORSENING, IMPROVING, STABLE, UNKNOWN }

data class Signal(
    val key: String,
    val label: String,
    val current: Double?,
    val baseline: Double?,
    val unit: String,
    val direction: Direction,
    /** Set only when a threshold has been configured AND the value crosses it. */
    val crossesConfiguredThreshold: Boolean,
    /** The published boundary, for the reader's information. Naming it is not
     *  applying it. */
    val literatureNote: String,
    val rule: String,
    val samples: Int,
)

data class Evidence(
    val signals: List<Signal>,
    val sinceMs: Long?,
    /** True when at least one signal moved in the worsening direction. Prompts a
     *  review; it is not a risk level and must never be rendered as one. */
    val warrantsReview: Boolean,
)

/**
 * Configured cut-points. **Empty by default.** Populated from
 * `risk_factor_targets` / `instrument_bands` only after a clinician signs.
 */
data class RiskThresholds(
    val hrrAtOrBelow: Int? = null,
    val restingHrAtOrAbove: Int? = null,
    val sdnnAtOrBelow: Double? = null,
)

object RiskEvidence {

    /** Minimum change worth showing, so day-to-day noise is not reported as movement. */
    const val MIN_RESTING_HR_DELTA = 5.0
    const val MIN_HRR_DELTA = 3.0
    const val MIN_SDNN_DELTA = 5.0

    private fun dir(delta: Double, minDelta: Double, higherIsWorse: Boolean): Direction = when {
        kotlin.math.abs(delta) < minDelta -> Direction.STABLE
        (delta > 0) == higherIsWorse -> Direction.WORSENING
        else -> Direction.IMPROVING
    }

    /**
     * @param restingHr    oldest-first resting heart rates, one per wear
     * @param hrr          oldest-first 1-minute recoveries, one per detected bout
     * @param sdnn         oldest-first SDNN values
     * @param activityMean oldest-first mean daily activity
     */
    fun build(
        restingHr: List<Double> = emptyList(),
        hrr: List<Double> = emptyList(),
        sdnn: List<Double> = emptyList(),
        activityMean: List<Double> = emptyList(),
        thresholds: RiskThresholds = RiskThresholds(),
        sinceMs: Long? = null,
    ): Evidence {
        val out = mutableListOf<Signal>()

        fun add(
            key: String, label: String, values: List<Double>, unit: String,
            higherIsWorse: Boolean, minDelta: Double, literature: String,
            crosses: (Double) -> Boolean,
        ) {
            if (values.isEmpty()) return
            val cur = values.last()
            val base = values.first()
            out += Signal(
                key = key,
                label = label,
                current = cur,
                baseline = if (values.size > 1) base else null,
                unit = unit,
                direction = if (values.size > 1) dir(cur - base, minDelta, higherIsWorse) else Direction.UNKNOWN,
                crossesConfiguredThreshold = crosses(cur),
                literatureNote = literature,
                rule = "most recent of ${values.size} measurement(s)" +
                    if (values.size > 1) ", compared with the first" else "",
                samples = values.size,
            )
        }

        add(
            "resting_hr", "Resting heart rate", restingHr, "bpm",
            higherIsWorse = true, minDelta = MIN_RESTING_HR_DELTA,
            literature = "Population studies associate a resting rate above 90 bpm with " +
                "roughly threefold mortality versus below 60. Not applied here unless configured.",
        ) { v -> thresholds.restingHrAtOrAbove?.let { v >= it } ?: false }

        add(
            "hrr_1min", "Heart-rate recovery (1 min)", hrr, "bpm",
            higherIsWorse = false, minDelta = MIN_HRR_DELTA,
            literature = "A recovery of 12 bpm or less after symptom-limited exercise is a " +
                "well-documented mortality predictor in coronary disease. Not applied here unless configured.",
        ) { v -> thresholds.hrrAtOrBelow?.let { v <= it } ?: false }

        add(
            "sdnn", "Heart-rate variability (SDNN)", sdnn, "ms",
            higherIsWorse = false, minDelta = MIN_SDNN_DELTA,
            literature = "Reduced variability after a cardiac event is an established " +
                "prognostic marker. Not applied here unless configured.",
        ) { v -> thresholds.sdnnAtOrBelow?.let { v <= it } ?: false }

        add(
            "activity", "Daily activity", activityMean, "",
            higherIsWorse = false, minDelta = 0.0,
            literature = "Falling activity is a behavioural signal, not a clinical threshold.",
        ) { false }

        return Evidence(
            signals = out,
            sinceMs = sinceMs,
            warrantsReview = out.any { it.direction == Direction.WORSENING || it.crossesConfiguredThreshold },
        )
    }

    /** One-line summary for a clinician's list view. States movement, never a level. */
    fun summarise(e: Evidence): String {
        val moved = e.signals.filter { it.direction == Direction.WORSENING }
        if (moved.isEmpty()) return "No measured change since the assessment"
        return moved.joinToString("; ") { s ->
            val d = if (s.baseline != null) (s.current!! - s.baseline).roundToInt() else 0
            "${s.label} ${if (d > 0) "+$d" else "$d"} ${s.unit}".trim()
        }
    }
}
