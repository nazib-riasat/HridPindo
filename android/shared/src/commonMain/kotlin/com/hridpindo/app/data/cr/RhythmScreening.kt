package com.hridpindo.app.data.cr

import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.fmtFixed
import com.hridpindo.app.data.ble.RrArtefact
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Rhythm screening from beat-to-beat intervals.
 *
 * ### Read this before changing anything here
 * This file names patterns. That is a deliberate decision by the project owner
 * (2026-08-07), taken with the limitation understood and stated: these are
 * **screening predictions from interval statistics, not diagnoses**. The
 * distinction is not a disclaimer bolted on afterwards, it is what the code
 * actually does, and three properties enforce it:
 *
 * 1. **Nothing here looks at the waveform.** Every output is computed from the
 *    intervals between beats. It cannot see ST segments, QRS morphology or
 *    P waves, so it cannot distinguish the many conditions that differ only in
 *    those. A named pattern is a statement about *interval behaviour*, never
 *    about cardiac anatomy or electrophysiology.
 * 2. **It has never been validated on anyone.** No annotated recordings, no
 *    reference standard, no population. The thresholds below are taken from
 *    published descriptions of the interval statistics; the *performance* of
 *    this particular implementation is entirely unknown.
 * 3. **It escalates but never reassures.** [Finding] carries no "normal"
 *    outcome. A clean recording produces an empty list, which means "nothing
 *    matched", never "your heart is fine". A screening tool that can say
 *    reassuring things is the dangerous kind, because a false negative is
 *    silent and a false positive is merely an extra appointment.
 *
 * Every finding therefore carries [Finding.rule] (what was measured), and
 * [Finding.caveat] (why it is not a diagnosis), and both must be displayed
 * wherever the finding is.
 */

/**
 * A named interval pattern with the evidence behind it.
 *
 * [confidence] is **not** a probability of disease. It is how strongly the
 * interval statistics matched the described pattern, and nothing more.
 */
data class Finding(
    val code: String,
    /** Plain-language pattern name, phrased as an observation. */
    val pattern: String,
    /** The condition this interval pattern is *associated with*, if any. Always
     *  rendered as a possibility to check, never as a finding of fact. */
    val suggests: String?,
    val confidence: Double,
    val rule: String,
    val caveat: String,
) {
    companion object {
        const val CAVEAT =
            "This is a screening prediction from the timing between heartbeats, not a " +
                "diagnosis. It cannot see the shape of the ECG and has not been validated. " +
                "Only a clinician can say what it means."
    }
}

/** Interval statistics a rhythm screen reasons over. All descriptive. */
data class RhythmStats(
    val beats: Int,
    val meanRrMs: Double,
    val meanHr: Double,
    /** Root mean square of successive differences, normalised by mean interval.
     *  Scale-free, so a fast and a slow rhythm are comparable. */
    val rmssdRatio: Double,
    /** Fraction of successive pairs differing by more than the relative limit. */
    val irregularFraction: Double,
    /** Shannon entropy of the interval histogram, normalised to 0..1. High
     *  entropy means the intervals take many different values rather than
     *  clustering, which is what "irregularly irregular" means numerically. */
    val normalisedEntropy: Double,
    val longestPauseMs: Double,
)

object RhythmScreening {

    const val SCREENING_VERSION = 1

    // Pattern codes.
    const val IRREGULAR = "irregularly_irregular"
    const val BRADY = "sustained_low_rate"
    const val TACHY = "sustained_high_rate"
    const val PAUSE = "long_pause"

    /**
     * Describe a corrected interval series. Runs on the **corrected** series:
     * on raw intervals this would measure artefacts rather than rhythm, which is
     * the single easiest way to manufacture a false finding.
     */
    fun stats(correctedRrMs: List<Double>): RhythmStats? {
        if (correctedRrMs.size < Tuning.RHYTHM_MIN_BEATS) return null
        val mean = correctedRrMs.average()
        if (mean <= 0) return null

        var sumSq = 0.0
        var irregular = 0
        for (i in 1 until correctedRrMs.size) {
            val d = correctedRrMs[i] - correctedRrMs[i - 1]
            sumSq += d * d
            val prev = correctedRrMs[i - 1]
            if (prev > 0 && abs(d) / prev > Tuning.RR_RELATIVE_LIMIT) irregular++
        }
        val pairs = correctedRrMs.size - 1
        val rmssd = kotlin.math.sqrt(sumSq / pairs)

        // Shannon entropy over fixed-width bins, normalised by the maximum
        // entropy for the number of occupied bins so series of different lengths
        // are comparable.
        val bin = Tuning.RHYTHM_ENTROPY_BIN_MS
        val hist = HashMap<Int, Int>()
        correctedRrMs.forEach { hist[(it / bin).toInt()] = (hist[(it / bin).toInt()] ?: 0) + 1 }
        val n = correctedRrMs.size.toDouble()
        var h = 0.0
        hist.values.forEach { c -> val p = c / n; h -= p * ln(p) }
        val maxH = if (hist.size > 1) ln(hist.size.toDouble()) else 1.0
        val normH = (h / maxH).coerceIn(0.0, 1.0)

        return RhythmStats(
            beats = correctedRrMs.size,
            meanRrMs = mean,
            meanHr = 60000.0 / mean,
            rmssdRatio = rmssd / mean,
            irregularFraction = irregular.toDouble() / pairs,
            normalisedEntropy = normH,
            longestPauseMs = correctedRrMs.maxOrNull() ?: 0.0,
        )
    }

    /**
     * Screen a corrected interval series and return whatever patterns matched.
     *
     * **An empty list means nothing matched.** It does not mean the recording is
     * normal, and no caller may present it that way.
     */
    fun screen(correctedRrMs: List<Double>): List<Finding> {
        val s = stats(correctedRrMs) ?: return emptyList()
        val out = mutableListOf<Finding>()

        // ── irregularly irregular ──
        // Two independent statistics must both agree: a high proportion of
        // beat-to-beat changes, AND intervals spread across many values rather
        // than alternating between a few. Requiring both is what separates this
        // from ordinary respiratory variation, which raises the first but not
        // the second.
        if (s.irregularFraction >= Tuning.RHYTHM_IRREGULAR_FRACTION &&
            s.normalisedEntropy >= Tuning.RHYTHM_ENTROPY_MIN
        ) {
            val strength = ((s.irregularFraction - Tuning.RHYTHM_IRREGULAR_FRACTION) /
                (1.0 - Tuning.RHYTHM_IRREGULAR_FRACTION)).coerceIn(0.0, 1.0)
            out += Finding(
                code = IRREGULAR,
                pattern = "Intervals between beats varied irregularly, without a repeating pattern",
                suggests = "atrial fibrillation",
                confidence = strength,
                rule = "${(s.irregularFraction * 100).roundToInt()}% of successive intervals differed by more " +
                    "than ${(Tuning.RR_RELATIVE_LIMIT * 100).roundToInt()}%, with interval spread " +
                    "(normalised entropy) ${fmtFixed(s.normalisedEntropy, 2)} over ${s.beats} beats",
                caveat = Finding.CAVEAT,
            )
        }

        // ── rate extremes ──
        // Rate is the one thing intervals measure directly and unambiguously.
        if (s.meanHr <= Tuning.RHYTHM_LOW_RATE_BPM) {
            out += Finding(
                BRADY,
                "Average rate was low across this recording",
                "bradycardia",
                1.0,
                "mean rate ${s.meanHr.roundToInt()} bpm over ${s.beats} beats",
                Finding.CAVEAT,
            )
        }
        if (s.meanHr >= Tuning.RHYTHM_HIGH_RATE_BPM) {
            out += Finding(
                TACHY,
                "Average rate was high across this recording",
                "tachycardia",
                1.0,
                "mean rate ${s.meanHr.roundToInt()} bpm over ${s.beats} beats",
                Finding.CAVEAT,
            )
        }

        // ── pauses ──
        if (s.longestPauseMs >= Tuning.RHYTHM_PAUSE_MS) {
            out += Finding(
                PAUSE,
                "A long gap between beats was recorded",
                null,   // too many causes to name one honestly
                1.0,
                "longest interval ${fmtFixed(s.longestPauseMs / 1000.0, 1)} s",
                Finding.CAVEAT,
            )
        }
        return out
    }

    /** Convenience: clean the raw series first, because screening raw intervals
     *  measures artefacts. */
    fun screenRaw(rawRrMs: List<Double>): List<Finding> =
        screen(RrArtefact.clean(rawRrMs).rrMs)
}
