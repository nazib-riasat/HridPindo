package com.hridpindo.app.data

import kotlin.math.abs
import kotlin.math.max

/**
 * Streaming camera-PPG beat detector for the study capture's live features
 * (RESEARCH_PROTOCOL.md §5 `ppg_*`): short moving-mean detrend → decaying-max
 * envelope threshold → local-max peak with a physiological refractory → IBI →
 * live BPM (median of recent IBIs, stability-gated). Pure Kotlin, unit-tested
 * with a synthetic pulse. Wellness-grade; the offline DSP/ML pipeline is the
 * real analysis — this only annotates the 1 Hz grid.
 */
class LiveBeatDetector {
    private val lock = HpLock()
    private val meanWin = ArrayDeque<Double>()
    private var prevT = 0L
    private var prevD = 0.0
    private var prev2D = 0.0
    private var envelope = 0.0
    private var lastBeatMs = 0L
    private val ibis = ArrayDeque<Double>()

    /** Total beats detected so far. */
    var beats = 0
        private set

    /** Feed one camera frame's mean red value. Returns true when this sample completed a beat.
     *  Locked: fed on the camera-analysis thread while the UI thread reads [bpm]. */
    fun feed(tMs: Long, red: Double): Boolean = lock.withLock {
        meanWin.addLast(red)
        if (meanWin.size > MEAN_WINDOW) meanWin.removeFirst()
        val d = red - meanWin.average()
        envelope = max(envelope * ENVELOPE_DECAY, abs(d))

        // prev sample is a beat if it's a local max above threshold, past refractory.
        var beat = false
        if (prevT != 0L && prev2D < prevD && d < prevD && prevD > THRESHOLD_FRAC * envelope && envelope > MIN_ENVELOPE) {
            if (lastBeatMs == 0L || prevT - lastBeatMs >= REFRACTORY_MS) {
                if (lastBeatMs != 0L) {
                    ibis.addLast((prevT - lastBeatMs).toDouble())
                    if (ibis.size > IBI_KEEP) ibis.removeFirst()
                }
                lastBeatMs = prevT
                beats++
                beat = true
            }
        }
        prev2D = prevD
        prevD = d
        prevT = tMs
        beat
    }

    /** Live BPM — null until ≥3 stable IBIs. */
    val bpm: Int?
        get() = lock.withLock {
            if (ibis.size < 3) return@withLock null
            val sorted = ibis.sorted()
            val median = sorted[sorted.size / 2]
            val mean = ibis.average()
            val sd = kotlin.math.sqrt(ibis.sumOf { (it - mean) * (it - mean) } / ibis.size)
            if (mean <= 0 || sd / mean > MAX_IBI_CV) return@withLock null
            val v = (60_000.0 / median).toInt()
            if (v in 25..230) v else null
        }

    private companion object {
        const val MEAN_WINDOW = 20          // ~0.66 s at 30 fps
        const val ENVELOPE_DECAY = 0.985
        const val THRESHOLD_FRAC = 0.45
        const val MIN_ENVELOPE = 0.15       // dead-flat signal (no finger) → no beats
        const val REFRACTORY_MS = 330L      // ≥ physiological max ~180 bpm
        const val IBI_KEEP = 8
        const val MAX_IBI_CV = 0.35
    }
}
