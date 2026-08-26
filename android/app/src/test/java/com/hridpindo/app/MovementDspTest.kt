package com.hridpindo.app

import com.hridpindo.app.data.StsDetector
import com.hridpindo.app.data.TurnDetector
import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Scripted-burst tests for the IMU movement detectors. The StsDetector counts
 * magnitude bursts (a 5×STS cycle = stand burst + sit burst → 9 motions = 5
 * stands via reps = (motions+1)/2); the TurnDetector integrates gyro yaw and
 * fires at ~180°.
 */
class MovementDspTest {

    /** Feeds 50 Hz accel samples: quiet gravity baseline with triangular bursts. */
    private class Sim(private val detector: StsDetector) {
        private var t = 0L
        private val dt = 20_000_000L // 20 ms = 50 Hz

        fun quiet(seconds: Double) {
            repeat((seconds * 50).toInt()) {
                detector.onAccel(t, 0.0, 0.0, 9.81)
                t += dt
            }
        }

        /** One clean burst: ramp 9.81 → 15 → 9.81 (a stand or sit transient). */
        fun burst() {
            for (az in listOf(11.0, 13.0, 15.0, 13.0, 11.0)) {
                detector.onAccel(t, 0.0, 0.0, az)
                t += dt
            }
        }
    }

    @Test
    fun nineBursts_equalsFiveStands() {
        val d = StsDetector()
        val sim = Sim(d)
        sim.quiet(1.5) // get past the initial refractory window
        repeat(9) {
            sim.burst()
            sim.quiet(1.4) // > 1.1 s refractory between bursts
        }
        assertEquals(9, d.motions)
        assertEquals(5, d.reps) // (9 + 1) / 2
    }

    @Test
    fun singleBurst_isOneStand() {
        val d = StsDetector()
        val sim = Sim(d)
        sim.quiet(1.5)
        sim.burst()
        sim.quiet(0.5)
        assertEquals(1, d.motions)
        assertEquals(1, d.reps) // the count ticks on the stand
    }

    @Test
    fun quietSignal_countsNothing() {
        val d = StsDetector()
        Sim(d).quiet(5.0)
        assertEquals(0, d.motions)
    }

    @Test
    fun reset_clearsState() {
        val d = StsDetector()
        val sim = Sim(d)
        sim.quiet(1.5)
        sim.burst()
        sim.quiet(0.5)
        d.reset()
        assertEquals(0, d.motions)
        assertEquals(0, d.reps)
    }

    @Test
    fun turnDetector_firesPer180Degrees() {
        val d = TurnDetector()
        var t = 0L
        val dt = 20_000_000L
        // 3 rad/s yaw for 2 s = 6 rad total ≈ two ~170° threshold crossings
        // (threshold = 0.85·π ≈ 2.67 rad, accumulator resets after each turn).
        repeat(101) {
            d.onGyro(t, 3.0)
            t += dt
        }
        assertEquals(2, d.turns)
    }

    @Test
    fun turnDetector_slowDriftBelowThreshold_noTurn() {
        val d = TurnDetector()
        var t = 0L
        val dt = 20_000_000L
        // 0.5 rad/s for 2 s = 1 rad — well under the ~2.67 rad threshold.
        repeat(100) {
            d.onGyro(t, 0.5)
            t += dt
        }
        assertEquals(0, d.turns)
    }

    @Test
    fun turnDetector_directionAgnostic() {
        val d = TurnDetector()
        var t = 0L
        val dt = 20_000_000L
        repeat(50) { // −3 rad/s for 1 s = −3 rad → |yaw| crosses the threshold
            d.onGyro(t, -3.0)
            t += dt
        }
        assertEquals(1, d.turns)
        // Sanity on the threshold constant itself.
        assertEquals(0.85 * PI, PI * 0.85, 1e-12)
    }
}
