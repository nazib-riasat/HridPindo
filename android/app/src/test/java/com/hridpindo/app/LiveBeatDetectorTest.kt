package com.hridpindo.app

import com.hridpindo.app.data.LiveBeatDetector
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveBeatDetectorTest {

    /** 30 s of a clean 75-bpm (1.25 Hz) pulse sampled at 30 fps must read ≈75 bpm. */
    @Test
    fun detects_75bpm_synthetic_pulse() {
        val det = LiveBeatDetector()
        val fps = 30.0
        val f = 1.25 // Hz = 75 bpm
        val n = (30 * fps).toInt()
        for (i in 0 until n) {
            val t = i / fps
            val red = 120.0 + 3.0 * sin(2 * PI * f * t)
            det.feed((t * 1000).toLong(), red)
        }
        assertNotNull(det.bpm)
        assertTrue("bpm=${det.bpm}", det.bpm!! in 70..80)
        // ~37 cycles in 30 s; allow edge losses.
        assertTrue("beats=${det.beats}", det.beats in 30..40)
    }

    /** A flat signal (no finger) must produce no beats and no bpm. */
    @Test
    fun flat_signal_yields_nothing() {
        val det = LiveBeatDetector()
        for (i in 0 until 900) det.feed(i * 33L, 120.0)
        assertEquals(0, det.beats)
        assertEquals(null, det.bpm)
    }

    /** Refractory: a 240-bpm artifact train can't be counted beat-for-beat. */
    @Test
    fun refractory_blocks_impossible_rates() {
        val det = LiveBeatDetector()
        val fps = 30.0
        val f = 4.0 // Hz = 240 bpm — beyond the 330 ms refractory
        for (i in 0 until 900) {
            val t = i / fps
            det.feed((t * 1000).toLong(), 120.0 + 3.0 * sin(2 * PI * f * t))
        }
        // 30 s of 240 bpm would be 120 beats; refractory must cut it hard.
        assertTrue("beats=${det.beats}", det.beats < 100)
    }
}
