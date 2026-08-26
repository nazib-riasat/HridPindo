package com.hridpindo.app

import com.hridpindo.app.data.PpgProcessor
import com.hridpindo.app.data.PpgSample
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic-signal tests for the camera-PPG pipeline: a clean 1.25 Hz sine
 * (= 75 bpm) sampled at 30 fps must come back as ~75 bpm from BOTH the
 * peak-detection path and the periodogram cross-check. (The periodogram scans
 * in 0.02 Hz steps, so 1.25 Hz lands on 1.24/1.26 → allow ±2 bpm.)
 */
class PpgProcessorTest {

    private fun sineCapture(bpm: Double, seconds: Int, fps: Double = 30.0): List<PpgSample> {
        val freq = bpm / 60.0
        val n = (seconds * fps).toInt()
        val dtNanos = (1e9 / fps).toLong()
        return List(n) { i ->
            val t = i / fps
            PpgSample(i * dtNanos, 120.0 + 8.0 * sin(2.0 * PI * freq * t))
        }
    }

    @Test
    fun sine75bpm_recovers75() {
        val r = PpgProcessor.analyze(sineCapture(75.0, seconds = 30))
        assertNotNull(r)
        assertTrue("hrBpm was ${r!!.hrBpm}", r.hrBpm in 73..77)
        assertTrue("fftHrBpm was ${r.fftHrBpm}", r.fftHrBpm in 73..77)
        assertTrue("quality was ${r.quality}", r.quality > 0.3)
        assertTrue(r.ibiMs.isNotEmpty())
    }

    @Test
    fun sine60bpm_recovers60() {
        val r = PpgProcessor.analyze(sineCapture(60.0, seconds = 30))
        assertNotNull(r)
        assertTrue("hrBpm was ${r!!.hrBpm}", r.hrBpm in 58..62)
        assertTrue("fftHrBpm was ${r.fftHrBpm}", r.fftHrBpm in 58..62)
    }

    @Test
    fun tooFewSamples_returnsNull() {
        assertNull(PpgProcessor.analyze(sineCapture(75.0, seconds = 1)))
    }

    @Test
    fun flatSignal_returnsNull() {
        val flat = List(900) { i -> PpgSample(i * 33_333_333L, 120.0) }
        // No pulsatile component → no usable peaks → null result.
        assertNull(PpgProcessor.analyze(flat))
    }
}
