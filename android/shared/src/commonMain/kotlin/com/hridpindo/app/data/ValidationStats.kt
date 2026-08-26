package com.hridpindo.app.data

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Method-comparison statistics for the Phase-1.5 validation harness (plan §3.5.5,
 * mobile_only_CR.md Part 5). Pure Kotlin, no Android deps — unit-tested in
 * ValidationStatsTest. One [PairSample] = one phone measurement with its paired
 * gold-standard reference (same row in test_results; gold_value NOT NULL).
 *
 * Reported per (test_type, method, unit) group:
 *  - Bias (mean of phone − gold) and the Bland-Altman 95% limits of agreement
 *    (bias ± 1.96·SD of the differences) — Bland & Altman, Lancet 1986.
 *  - ICC(2,1): two-way random-effects, absolute-agreement, single-measurement
 *    (Shrout & Fleiss; the model Koo & Li 2016 prescribe for phone-vs-reference).
 *  - MAE / RMSE / MAPE (MAPE skips pairs whose gold value is 0).
 *
 * nSubjects is reported alongside nPairs because repeated pairs from one person
 * are NOT independent — the analysis plan should prefer many subjects over many
 * repeats (pseudo-replication caveat; see the study protocol).
 *
 * The fit-for-tracking-change verdict compares the LoA band against the MCID —
 * the MCID values themselves are configurable app-side ([ValidationDefaults]),
 * never baked in (clinical-thresholds rule #1).
 */
data class PairSample(val phone: Double, val gold: Double, val subjectId: Int)

data class AgreementStats(
    val nPairs: Int,
    val nSubjects: Int,
    val bias: Double,        // mean(phone − gold)
    val sdDiff: Double,      // SD of the differences (n−1)
    val loaLow: Double,      // bias − 1.96·SD
    val loaHigh: Double,     // bias + 1.96·SD
    val mae: Double,
    val rmse: Double,
    val mape: Double?,       // %, null when no gold value is non-zero
    val icc: Double?,        // ICC(2,1); null when undefined (no variance)
    val meanPhone: Double,
    val meanGold: Double,
)

object ValidationStats {

    const val MIN_PAIRS = 3

    /** null when there are fewer than [MIN_PAIRS] pairs (stats would be meaningless). */
    fun compute(pairs: List<PairSample>): AgreementStats? {
        if (pairs.size < MIN_PAIRS) return null
        val n = pairs.size
        val diffs = pairs.map { it.phone - it.gold }
        val bias = diffs.average()
        val sdDiff = sqrt(diffs.sumOf { (it - bias) * (it - bias) } / (n - 1))
        val mae = diffs.sumOf { abs(it) } / n
        val rmse = sqrt(diffs.sumOf { it * it } / n)
        val mapeTerms = pairs.filter { it.gold != 0.0 }.map { abs(it.phone - it.gold) / abs(it.gold) }
        val mape = if (mapeTerms.isEmpty()) null else 100.0 * mapeTerms.average()
        return AgreementStats(
            nPairs = n,
            nSubjects = pairs.map { it.subjectId }.distinct().size,
            bias = bias,
            sdDiff = sdDiff,
            loaLow = bias - 1.96 * sdDiff,
            loaHigh = bias + 1.96 * sdDiff,
            mae = mae,
            rmse = rmse,
            mape = mape,
            icc = icc21(pairs),
            meanPhone = pairs.map { it.phone }.average(),
            meanGold = pairs.map { it.gold }.average(),
        )
    }

    /**
     * ICC(2,1) — two-way random effects, absolute agreement, single measurement —
     * for the n×2 matrix (rows = pairs/subject-occasions, columns = phone | gold):
     *   ICC = (MSR − MSE) / (MSR + (k−1)·MSE + (k/n)·(MSC − MSE)),  k = 2.
     * Returns null when the denominator is ~0 (all values identical → undefined).
     */
    fun icc21(pairs: List<PairSample>): Double? {
        val n = pairs.size
        if (n < 2) return null
        val k = 2
        val all = pairs.flatMap { listOf(it.phone, it.gold) }
        val grand = all.average()
        val rowMeans = pairs.map { (it.phone + it.gold) / 2.0 }
        val colMeans = listOf(pairs.map { it.phone }.average(), pairs.map { it.gold }.average())

        val ssRows = k * rowMeans.sumOf { (it - grand) * (it - grand) }
        val ssCols = n * colMeans.sumOf { (it - grand) * (it - grand) }
        val ssTotal = all.sumOf { (it - grand) * (it - grand) }
        val ssError = ssTotal - ssRows - ssCols

        val msr = ssRows / (n - 1)
        val msc = ssCols / (k - 1)
        val mse = ssError / ((n - 1) * (k - 1))

        val denom = msr + (k - 1) * mse + (k.toDouble() / n) * (msc - mse)
        if (abs(denom) < 1e-12) return null
        return (msr - mse) / denom
    }

    /**
     * The plan's decision rule (§3.5.5): "fit for tracking change" iff the whole
     * 95% LoA band sits within ±MCID. null when no MCID is configured.
     */
    fun fitForTrackingChange(stats: AgreementStats, mcid: Double?): Boolean? {
        if (mcid == null || mcid <= 0.0) return null
        return maxOf(abs(stats.loaLow), abs(stats.loaHigh)) < mcid
    }
}

/**
 * Canonical test keys + per-test gold-entry semantics + PROPOSED MCID defaults.
 *
 * ⚠️ The MCIDs are clinical cut-points: these cited values are proposed defaults
 * only, editable in the validation screen and pending medical-director sign-off
 * (standing rule #1). They are never used for patient-facing judgments — only to
 * benchmark measurement error in the study-mode validation screen.
 */
object ValidationDefaults {
    const val TEST_RESTING_HR = "resting_hr"
    const val TEST_6MWT = "6mwt"
    const val TEST_2MWT = "2mwt"
    const val TEST_STS5 = "sts5"
    const val TEST_TUG = "tug"
    const val TEST_GAIT = "gait"

    const val METHOD_CAMERA_PPG = "camera_ppg"
    const val METHOD_STEPS = "steps"
    const val METHOD_POSE = "pose"
    const val METHOD_MOTION = "motion"
    const val METHOD_MANUAL = "manual"

    const val GOLD_MANUAL_PULSE = "manual_pulse"
    const val GOLD_TAPED_COURSE = "taped_course"
    const val GOLD_STOPWATCH = "stopwatch"

    /** Proposed default MCID per test key (null = none cited; no verdict shown). */
    val defaultMcid: Map<String, Double> = mapOf(
        TEST_6MWT to 25.0,   // m  — Gremeaux 2011 (cardiac/ACS), Arch Phys Med Rehabil
        TEST_GAIT to 0.10,   // m/s — Perera 2006, J Am Geriatr Soc
        TEST_STS5 to 2.3,    // s  — 5×STS MCID (mobile_only_CR.md Part 5)
        TEST_TUG to 3.0,     // s  — upper bound of the cited ~2–3 s MDC range
        // resting_hr / 2mwt: no MCID cited — stats shown without a verdict.
    )

    /** Short citation shown next to the editable MCID field. */
    val mcidCitation: Map<String, String> = mapOf(
        TEST_6MWT to "Gremeaux 2011 (cardiac, 25 m)",
        TEST_GAIT to "Perera 2006 (0.10 m/s)",
        TEST_STS5 to "5×STS ≈ 2.3 s",
        TEST_TUG to "TUG MDC ~2–3 s",
    )
}
