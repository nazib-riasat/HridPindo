package com.hridpindo.app.data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Camera-PPG signal processing (pure Kotlin, on-device): red-channel time series →
 * zero-phase 0.5–4 Hz bandpass (biquad filtfilt) → adaptive peak detection with a
 * refractory period → IBI → HR, cross-checked against a band-limited periodogram
 * (the FFT analog). Resting only, **wellness-grade**. See HridPindo_Updated_Plan.md
 * §3.5.3 and mobile_only_CR.md Part 2.
 *
 * NOTE: a sharper/validated filter and Pan-Tompkins-style detection can replace this
 * later; this is a correct-by-construction first pass that MUST be validated on-device
 * vs a manual pulse (plan §3.5.5 / Stage-0 threshold: resting-HR MAE ≤ 3 bpm).
 */
object PpgProcessor {

    fun analyze(samples: List<PpgSample>): PpgResult? {
        if (samples.size < 64) return null
        val dts = samples.zipWithNext { a, b -> (b.tNanos - a.tNanos) / 1e9 }.filter { it > 0.0 }
        if (dts.size < 16) return null
        val dt = median(dts)
        if (dt <= 0.0) return null
        val fs = 1.0 / dt
        if (fs < 10.0) return null

        // Detrend BEFORE filtering: the raw red mean sits at a large DC level
        // (~100–200), and a zero-state high-pass hit with that step produces a
        // startup transient that dwarfs the ~few-unit pulse wave and poisons the
        // adaptive peak threshold (0.3 × global max). Subtracting the mean first
        // keeps the filter transient on the same scale as the signal.
        // (Caught by PpgProcessorTest's synthetic 75 bpm sine.)
        val mean = samples.sumOf { it.red } / samples.size
        val x = DoubleArray(samples.size) { samples[it].red - mean }
        val filtered = bandpass(x, fs, 0.5, 4.0)

        val refractory = (0.33 * fs).toInt().coerceAtLeast(1)
        val peaks = detectPeaks(filtered, refractory)
        if (peaks.size < 4) return null

        val ibiMs = ArrayList<Double>()
        for (i in 1 until peaks.size) {
            val ibi = (peaks[i] - peaks[i - 1]) * dt
            if (ibi in 0.3..1.5) ibiMs.add(ibi * 1000.0)
        }
        if (ibiMs.size < 3) return null

        val hrPeak = 60.0 / median(ibiMs.map { it / 1000.0 })
        val fftHr = dominantHr(filtered, fs)

        val cv = if (mean(ibiMs) > 0.0) stddev(ibiMs) / mean(ibiMs) else 1.0
        val agree = abs(hrPeak - fftHr) <= 6.0
        var quality = 1.0 - cv.coerceIn(0.0, 1.0)
        quality = if (agree) (quality + 1.0) / 2.0 else quality * 0.6

        return PpgResult(
            hrBpm = hrPeak.roundToInt(),
            fps = fs,
            ibiMs = ibiMs,
            rmssdMs = Clinical.rmssd(ibiMs),
            fftHrBpm = fftHr.roundToInt(),
            quality = quality.coerceIn(0.0, 1.0),
        )
    }

    private fun bandpass(x: DoubleArray, fs: Double, lo: Double, hi: Double): DoubleArray {
        val hp = Biquad.highpass(lo, fs)
        val lp = Biquad.lowpass(hi, fs)
        return filtfilt(lp, filtfilt(hp, x))
    }

    private fun detectPeaks(x: DoubleArray, minDist: Int): List<Int> {
        val maxv = x.maxOrNull() ?: return emptyList()
        if (maxv <= 0.0) return emptyList()
        val thr = 0.3 * maxv
        val peaks = ArrayList<Int>()
        var i = 1
        while (i < x.size - 1) {
            if (x[i] > thr && x[i] >= x[i - 1] && x[i] > x[i + 1]) {
                val last = peaks.lastOrNull()
                if (last != null && i - last < minDist) {
                    if (x[i] > x[last]) peaks[peaks.size - 1] = i
                } else {
                    peaks.add(i)
                }
            }
            i++
        }
        return peaks
    }

    /** Dominant frequency in the cardiac band via a direct band-limited periodogram → bpm. */
    private fun dominantHr(x: DoubleArray, fs: Double): Double {
        val n = x.size
        var bestF = 0.0
        var bestP = -1.0
        var f = 0.7
        while (f <= 4.0) {
            var re = 0.0
            var im = 0.0
            val w = 2.0 * PI * f / fs
            for (k in 0 until n) {
                re += x[k] * cos(w * k)
                im -= x[k] * sin(w * k)
            }
            val p = re * re + im * im
            if (p > bestP) { bestP = p; bestF = f }
            f += 0.02
        }
        return bestF * 60.0
    }

    // ── small stats helpers ──
    private fun median(v: List<Double>): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2.0
    }

    private fun mean(v: List<Double>): Double = if (v.isEmpty()) 0.0 else v.average()

    private fun stddev(v: List<Double>): Double {
        if (v.size < 2) return 0.0
        val m = v.average()
        return sqrt(v.sumOf { (it - m) * (it - m) } / (v.size - 1))
    }
}

/** Direct-form-I biquad with RBJ-cookbook Butterworth (Q = 1/√2) low/high-pass designers. */
private class Biquad(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    fun process(x: DoubleArray): DoubleArray {
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        val out = DoubleArray(x.size)
        for (i in x.indices) {
            val xn = x[i]
            val yn = b0 * xn + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = xn; y2 = y1; y1 = yn
            out[i] = yn
        }
        return out
    }

    companion object {
        private const val Q = 0.70710678

        fun lowpass(fc: Double, fs: Double): Biquad {
            val w0 = 2.0 * PI * fc / fs
            val cw = cos(w0)
            val alpha = sin(w0) / (2 * Q)
            val b0 = (1 - cw) / 2; val b1 = 1 - cw; val b2 = (1 - cw) / 2
            val a0 = 1 + alpha; val a1 = -2 * cw; val a2 = 1 - alpha
            return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        fun highpass(fc: Double, fs: Double): Biquad {
            val w0 = 2.0 * PI * fc / fs
            val cw = cos(w0)
            val alpha = sin(w0) / (2 * Q)
            val b0 = (1 + cw) / 2; val b1 = -(1 + cw); val b2 = (1 + cw) / 2
            val a0 = 1 + alpha; val a1 = -2 * cw; val a2 = 1 - alpha
            return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }
    }
}

/** Zero-phase filtering: forward, reverse, forward, reverse. */
private fun filtfilt(bq: Biquad, x: DoubleArray): DoubleArray {
    val forward = bq.process(x)
    val back = bq.process(forward.reversedArray())
    return back.reversedArray()
}
