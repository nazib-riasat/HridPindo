package com.hridpindo.app.data.cr

import com.hridpindo.app.data.ble.MinuteRollup
import kotlin.math.exp

/**
 * Is this minute **ambulatory exercise** — walking, stairs, a timed-up-and-go,
 * gait work — as opposed to rest?
 *
 * ### What it is
 * Logistic regression, six features, fitted on **745 labelled minutes from
 * 80 patients** (PhysioNet wearable-exercise-frailty).
 * Evaluated by leave-one-subject-out cross-validation **grouped by patient**:
 * accuracy **93.3%**, sensitivity **89.0%**,
 * specificity **95.9%**.
 *
 * ### Why binary and not six classes
 * A six-class version reaches 82.1% — but only with twelve accelerometer features
 * taken from 10 s and 30 s windows of raw 25 Hz data, which this application does
 * not store. On the per-minute fields it actually keeps, six classes falls to 75%
 * and would mislabel a stair climb as a walk for one patient in four. The binary
 * asks a question the stored data can answer.
 *
 * It is also the only question left open: stationary cycling is invisible to a
 * sternum-mounted accelerometer (defect C37) and stays patient-initiated, so the
 * classifier is never asked to find it. Cycling minutes land in the negative
 * class, correctly, 81% of the time.
 *
 * ### What it is not
 * **This is not a clinical judgement.** It labels movement, exactly as
 * `WearInsights` does, and every threshold it consumes is relative to the
 * patient's own wear. It never decides whether a session was adequate, safe or
 * prescribed — a detection remains a proposal the patient confirms.
 *
 * ### The activity scale is a CONTRACT with `ActivityCounts.kt`
 * `activity` and `activity_slope` are absolute, so the training data must use the
 * same definition the app produces: the **mean** of |‖a‖ − 1g| over the minute,
 * not the sum. An earlier fit used sums — counts near 30 where the device emits
 * near 0.016, a factor of 1500 — and would have arrived here with two of six
 * inputs far too small, calling every minute inactive. The parity test could not
 * have caught it: it compared Kotlin against Python on identical numbers, and
 * never asked whether those numbers were the ones the app makes. A fixture row
 * taken from a real device wear now does ask.
 *
 * ### The numbers below are generated, not hand-copied
 * Produced by `frailty_analysis/exp1e_ship_binary.py` and pinned by
 * `AmbulatoryClassifierTest` against a 20-row parity fixture computed in Python.
 * Every reimplementation in this project has produced plausible wrong output at
 * least once; the fixture is why this one cannot.
 */
object AmbulatoryClassifier {

    const val MODEL_VERSION = 1

    /** Order is load-bearing: it must match [features]. */
    val FEATURE_NAMES = listOf("activity", "activity_rel", "hr_rel", "hr_slope", "activity_slope", "quality")

    private val MEAN = doubleArrayOf(0.028075436241610737, 1.0168311936290932, 9.764179865771812, 0.8771208053691276, 0.004212751677852349, 0.9909044295302013)
    private val SD = doubleArrayOf(0.021447026685971034, 0.7910087878109373, 8.052051306269059, 5.202686736100557, 0.016662471148580042, 0.06023586007885722)
    private val COEF = doubleArrayOf(0.9597858267522434, 2.9041190427429124, 0.5679964322619007, 0.465203260369465, 0.4133894148006978, 1.2397537465956996)
    private const val INTERCEPT = -0.6431945425806621

    /** Chosen by maximising LOSO accuracy, not tuned on any held-out fold. */
    const val THRESHOLD = 0.52

    data class Result(val probability: Double, val ambulatory: Boolean, val rule: String)

    /**
     * Feature vector for one minute.
     *
     * [medianActivity] and [restingHr] describe the WEAR, not the population —
     * the same self-referencing discipline as every threshold in `WearInsights`.
     * [previous] supplies the two slope terms; null at the first minute, where
     * both are zero rather than undefined.
     */
    fun features(
        m: MinuteRollup,
        previous: MinuteRollup?,
        medianActivity: Double,
        restingHr: Double,
    ): DoubleArray? {
        val act = m.activityCounts ?: return null
        val hr = m.hrMean ?: return null
        val med = if (medianActivity > 0.0) medianActivity else 1e-9
        return doubleArrayOf(
            act,
            act / med,
            hr - restingHr,
            if (previous?.hrMean != null) hr - previous.hrMean else 0.0,
            if (previous?.activityCounts != null) act - previous.activityCounts else 0.0,
            m.quality,
        )
    }

    /** null when the minute lacks movement or rate — never a guess. */
    fun classify(
        m: MinuteRollup,
        previous: MinuteRollup?,
        medianActivity: Double,
        restingHr: Double,
    ): Result? {
        val x = features(m, previous, medianActivity, restingHr) ?: return null
        return classify(x)
    }

    fun classify(x: DoubleArray): Result {
        require(x.size == COEF.size) { "expected ${COEF.size} features, got ${x.size}" }
        var z = INTERCEPT
        for (j in x.indices) z += COEF[j] * ((x[j] - MEAN[j]) / SD[j])
        val p = 1.0 / (1.0 + exp(-z.coerceIn(-30.0, 30.0)))
        return Result(
            probability = p,
            ambulatory = p >= THRESHOLD,
            rule = "movement and rate for this minute, compared with this wear's own " +
                "median activity and lowest rate (model v$MODEL_VERSION, " +
                "${(THRESHOLD * 100).toInt()}% threshold)",
        )
    }

    /**
     * Label a whole bout: the mean per-minute probability across the minutes it
     * covers.
     *
     * Averaging probabilities rather than voting on labels, because a bout is one
     * behaviour and the minutes are repeated observations of it — a 5-minute walk
     * whose minutes score 0.95, 0.92, 0.49, 0.93, 0.96 is a walk, and majority
     * voting would say so too but would throw away that the third minute was
     * marginal. The mean keeps it.
     *
     * Returns null when no minute in the bout carries both movement and rate; the
     * caller then records no class at all, rather than a default one.
     */
    fun classifyBout(
        rollups: List<MinuteRollup>,
        boutStartMs: Long,
        boutEndMs: Long,
        restingHr: Double,
    ): Result? {
        val median = medianActivity(rollups) ?: return null
        val sorted = rollups.sortedBy { it.minuteStartMs }
        var sum = 0.0
        var n = 0
        for ((i, m) in sorted.withIndex()) {
            if (m.minuteStartMs < boutStartMs || m.minuteStartMs >= boutEndMs) continue
            val prev = if (i > 0) sorted[i - 1] else null
            val r = classify(m, prev, median, restingHr) ?: continue
            sum += r.probability
            n++
        }
        if (n == 0) return null
        val p = sum / n
        return Result(
            probability = p,
            ambulatory = p >= THRESHOLD,
            rule = "mean over $n minute(s) of a model comparing movement and rate " +
                "with this wear's own median activity and lowest rate " +
                "(v$MODEL_VERSION, ${(THRESHOLD * 100).toInt()}% threshold)",
        )
    }

    /** The wear's median activity — the denominator of the strongest feature. */
    fun medianActivity(rollups: List<MinuteRollup>): Double? {
        val a = rollups.mapNotNull { it.activityCounts }.sorted()
        if (a.isEmpty()) return null
        return if (a.size % 2 == 1) a[a.size / 2] else (a[a.size / 2 - 1] + a[a.size / 2]) / 2.0
    }
}
