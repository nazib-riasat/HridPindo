package com.hridpindo.app.data

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * On-device IMU movement DSP (pure Kotlin). Two online detectors used by the movement
 * tests; both are wellness-grade and the thresholds NEED on-device tuning (placement-
 * dependent), and are intended to be fused with MediaPipe pose for robust counting.
 * See mobile_only_CR.md §3.8 (turns) and §3.9 (sit-to-stand).
 */

/**
 * Turn detection via gyro-yaw integration (Δψ = ∫ω dt). Flags a turn when the accumulated
 * yaw crosses ~180°, then resets. Uses the z-axis (assumes the phone is roughly upright in
 * a pocket/hand); a rotation-vector heading would be more orientation-robust — a later refinement.
 */
class TurnDetector(private val thresholdRad: Double = Tuning.TURN_THRESHOLD_RAD) {
    private var yaw = 0.0
    private var lastT = 0L
    var turns = 0
        private set

    fun onGyro(tNanos: Long, gz: Double) {
        if (lastT != 0L) {
            val dt = (tNanos - lastT) / 1e9
            if (dt in 0.0..0.2) {
                yaw += gz * dt
                if (abs(yaw) >= thresholdRad) {
                    turns++
                    yaw = 0.0
                }
            }
        }
        lastT = tNanos
    }

    fun reset() { yaw = 0.0; lastT = 0L; turns = 0 }
}

/**
 * Sit-to-stand counter for the phone held to the chest. Each cycle produces TWO vertical motion
 * bursts (the stand and the sit), so it detects every burst via adaptive-threshold magnitude
 * peaks and reports stands as ceil(motions/2): the count ticks on each stand and a 5×STS ends on
 * the 5th stand (motion 9). A slow-baseline high-pass makes it work whether [onAccel] is linear
 * or raw acceleration. Wellness-grade; the refractory/threshold NEED on-device tuning, and the
 * halving assumes every motion is caught cleanly (the phone's strong, even bursts make this hold).
 */
class StsDetector(
    private val refractoryNs: Long = Tuning.STS_REFRACTORY_NS,
    private val floorAccel: Double = Tuning.STS_FLOOR_ACCEL,
) {
    private var primed = false
    private var baseM = 0.0        // slow mean of |accel| ≈ gravity (raw) or ≈0 (linear accel)
    private var amp = floorAccel
    private var p1 = 0.0; private var p1t = 0L; private var p2 = 0.0
    private var lastMotionT = 0L

    /** Raw motion bursts detected (stands + sits). */
    var motions = 0
        private set

    /** Stands = ceil(motions/2) — ticks on each stand; a 5×STS finishes at the 5th stand. */
    val reps: Int get() = (motions + 1) / 2

    fun onAccel(tNanos: Long, ax: Double, ay: Double, az: Double) {
        val raw = sqrt(ax * ax + ay * ay + az * az)
        if (!primed) { baseM = raw; primed = true }
        baseM += 0.02 * (raw - baseM)
        val m = abs(raw - baseM)                  // dynamic magnitude (gravity removed)
        amp = max(m, amp * 0.995)
        val thr = max(0.30 * amp, floorAccel)
        // p1 (the previous sample) is a local maximum above threshold, past the refractory window.
        if (p2 < p1 && p1 >= m && p1 > thr && (p1t - lastMotionT) > refractoryNs) {
            motions++; lastMotionT = p1t
        }
        p2 = p1; p1 = m; p1t = tNanos
    }

    fun reset() {
        primed = false; baseM = 0.0; amp = floorAccel
        p1 = 0.0; p2 = 0.0; p1t = 0L; lastMotionT = 0L; motions = 0
    }
}
