package com.hridpindo.app.data.ble

import kotlin.math.abs
import kotlin.math.sqrt

/** One tri-axial accelerometer sample with a wall-clock time. Units: milli-g. */
data class TimedAcc(val tMs: Long, val x: Int, val y: Int, val z: Int)

/**
 * Per-minute activity counts from the chest accelerometer (defect **C35**).
 *
 * ### Why this file exists
 * [MinuteRollup.activityCounts] was documented as staying null "until stage 3.2
 * fills them", and **nothing ever filled it**. The accelerometer was started
 * ([Tuning.ACC_RATE_HZ]), streamed, and archived as raw chunks, but no code
 * turned it into the per-minute number [WearInsights] needs. Measured
 * consequences over 98 real wears (TRAINING_PLAN §3.0):
 *
 * - `WearInsights.quietLevel()` returned null in **every** wear, so bout
 *   detection silently ran on heart rate alone — the "requires both signals"
 *   property that the file's own documentation calls the thing that "keeps this
 *   an activity detector rather than a cardiac one" never actually applied.
 * - `WearInsights.recovery()` opens with `quietLevel(sorted) ?: return null`, so
 *   **automatic heart-rate recovery could never fire**: 0 recoveries across 98
 *   wears, against 15 once counts are present.
 *
 * The unit tests stayed green throughout because every fixture supplies
 * `activityCounts` by hand, exercising a path production could not reach. That
 * is the lesson worth keeping: the tests were right about the design and said
 * nothing about the wiring.
 *
 * ### The count
 * Mean absolute deviation of the acceleration magnitude from gravity, over the
 * samples falling in each wall-clock minute:
 *
 *     count(minute) = mean over samples of | sqrt(x^2+y^2+z^2) - 1g |
 *
 * **Mean, not sum**, so a partial minute — session start, session end, or a
 * stretch where frames were dropped — is not mistaken for a quiet one. This is
 * the only deliberate difference from the definition used in the offline
 * analysis (`frailty_analysis/exp1_rollups.py`, which summed over complete
 * minutes); for a full minute the two differ by a constant factor, and
 * [WearInsights] thresholds on the **quantile** of this count, which no monotone
 * rescaling can change.
 *
 * There is no absolute threshold anywhere in this file, for the same reason
 * [WearInsights] has none: an activity count has no standard unit, so a constant
 * here would be meaningless across devices.
 */
object ActivityCounts {

    /** Below this many samples a minute cannot describe movement, so it stays null. */
    const val MIN_SAMPLES_PER_MINUTE = 25

    private const val MILLI_G_PER_G = 1000.0

    /**
     * Bucket [samples] into wall-clock minutes and reduce each to one count.
     *
     * Keyed by minute-start epoch millis, matching [MinuteRollup.minuteStartMs]
     * so the two can be joined without a second time convention.
     */
    fun perMinute(samples: List<TimedAcc>): Map<Long, Double> {
        if (samples.isEmpty()) return emptyMap()
        val sum = HashMap<Long, Double>()
        val n = HashMap<Long, Int>()
        for (s in samples) {
            val key = s.tMs / HrRollup.MINUTE_MS * HrRollup.MINUTE_MS
            val g = sqrt(
                (s.x.toDouble() * s.x + s.y.toDouble() * s.y + s.z.toDouble() * s.z)
            ) / MILLI_G_PER_G
            sum[key] = (sum[key] ?: 0.0) + abs(g - 1.0)
            n[key] = (n[key] ?: 0) + 1
        }
        val out = HashMap<Long, Double>()
        for ((k, c) in n) {
            if (c >= MIN_SAMPLES_PER_MINUTE) out[k] = sum.getValue(k) / c
        }
        return out
    }

    /**
     * Streaming accumulator for the capture path.
     *
     * An 18-hour wear at [Tuning.ACC_RATE_HZ] is 1.6 million samples, so the
     * capture side must never hold them: [add] folds each frame into a running
     * per-minute sum and keeps one entry per minute (1 080 for an 18-hour wear).
     * This is the same reasoning as the row-per-sample prohibition in
     * BLOCK3 §2 — the aggregate is the thing worth keeping.
     */
    class Accumulator {
        private val sum = HashMap<Long, Double>()
        private val n = HashMap<Long, Int>()

        /** Fold one decoded frame. [firstSampleMs] is the time of `samples[0]`. */
        fun add(samples: List<PmdProtocol.AccSample>, firstSampleMs: Long, rateHz: Int) {
            if (samples.isEmpty() || rateHz <= 0) return
            val periodMs = 1000.0 / rateHz
            for ((i, s) in samples.withIndex()) {
                val t = firstSampleMs + (i * periodMs).toLong()
                val key = t / HrRollup.MINUTE_MS * HrRollup.MINUTE_MS
                val g = sqrt(
                    (s.x.toDouble() * s.x + s.y.toDouble() * s.y + s.z.toDouble() * s.z)
                ) / MILLI_G_PER_G
                sum[key] = (sum[key] ?: 0.0) + abs(g - 1.0)
                n[key] = (n[key] ?: 0) + 1
            }
        }

        /** Per-minute counts so far. Minutes with too few samples are omitted. */
        fun snapshot(): Map<Long, Double> {
            val out = HashMap<Long, Double>()
            for ((k, c) in n) {
                if (c >= MIN_SAMPLES_PER_MINUTE) out[k] = sum.getValue(k) / c
            }
            return out
        }

        fun clear() {
            sum.clear(); n.clear()
        }
    }

    /**
     * Attach counts to rollups by minute.
     *
     * A rollup with no accelerometer minute keeps `null` rather than 0.0 — the
     * distinction is load-bearing, because `quietLevel` reads null as "movement
     * unavailable" and 0.0 as "measured, and perfectly still". Writing 0.0 here
     * would turn a missing signal into a confident claim of stillness, which is
     * the failure this whole file exists to correct.
     */
    fun attach(
        rollups: List<MinuteRollup>,
        countsByMinute: Map<Long, Double>,
    ): List<MinuteRollup> =
        if (countsByMinute.isEmpty()) rollups
        else rollups.map { it.copy(activityCounts = countsByMinute[it.minuteStartMs]) }
}
