package com.hridpindo.app

import com.hridpindo.app.data.BodySide
import com.hridpindo.app.data.Keypoint
import com.hridpindo.app.data.PoseFrame
import com.hridpindo.app.data.PoseLm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Known-geometry tests for the pose joint-angle math (the STS rep counter's
 * input). Keypoints are normalized image coordinates; expected angles are
 * exact from the constructed triangles.
 */
class PoseFrameTest {

    private fun frame(overrides: Map<Int, Keypoint>): PoseFrame {
        val pts = MutableList(PoseLm.COUNT) { Keypoint(0.5f, 0.5f, 0f, 1f) }
        overrides.forEach { (i, k) -> pts[i] = k }
        return PoseFrame(pts, timestampMs = 0L)
    }

    private fun kp(x: Float, y: Float, vis: Float = 1f) = Keypoint(x, y, 0f, vis)

    @Test
    fun straightLeg_is180Degrees() {
        val f = frame(
            mapOf(
                PoseLm.LEFT_HIP to kp(0.5f, 0.3f),
                PoseLm.LEFT_KNEE to kp(0.5f, 0.55f),
                PoseLm.LEFT_ANKLE to kp(0.5f, 0.8f),
            ),
        )
        assertEquals(180.0, f.kneeAngle(BodySide.LEFT)!!, 0.5)
    }

    @Test
    fun rightAngleKnee_is90Degrees() {
        val f = frame(
            mapOf(
                PoseLm.RIGHT_HIP to kp(0.3f, 0.3f),
                PoseLm.RIGHT_KNEE to kp(0.3f, 0.6f),
                PoseLm.RIGHT_ANKLE to kp(0.6f, 0.6f),
            ),
        )
        assertEquals(90.0, f.kneeAngle(BodySide.RIGHT)!!, 0.5)
    }

    @Test
    fun bothSidesVisible_averages() {
        val f = frame(
            mapOf(
                PoseLm.LEFT_HIP to kp(0.5f, 0.3f),
                PoseLm.LEFT_KNEE to kp(0.5f, 0.55f),
                PoseLm.LEFT_ANKLE to kp(0.5f, 0.8f),     // 180°
                PoseLm.RIGHT_HIP to kp(0.3f, 0.3f),
                PoseLm.RIGHT_KNEE to kp(0.3f, 0.6f),
                PoseLm.RIGHT_ANKLE to kp(0.6f, 0.6f),    // 90°
            ),
        )
        assertEquals(135.0, f.kneeAngle()!!, 0.5)
    }

    @Test
    fun occludedLandmark_isSkipped() {
        val f = frame(
            mapOf(
                PoseLm.LEFT_HIP to kp(0.5f, 0.3f),
                PoseLm.LEFT_KNEE to kp(0.5f, 0.55f),
                PoseLm.LEFT_ANKLE to kp(0.5f, 0.8f, vis = 0.2f), // below MIN_VISIBILITY
            ),
        )
        assertNull(f.kneeAngle(BodySide.LEFT))
    }

    @Test
    fun trunkLean_uprightIsZero() {
        val f = frame(
            mapOf(
                PoseLm.LEFT_SHOULDER to kp(0.4f, 0.3f),
                PoseLm.RIGHT_SHOULDER to kp(0.6f, 0.3f),
                PoseLm.LEFT_HIP to kp(0.4f, 0.7f),
                PoseLm.RIGHT_HIP to kp(0.6f, 0.7f),
            ),
        )
        assertEquals(0.0, f.trunkLeanDeg()!!, 0.5)
    }

    @Test
    fun trunkLean_45Degrees() {
        // Shoulder midpoint offset horizontally by the same amount it sits above the hips.
        val f = frame(
            mapOf(
                PoseLm.LEFT_SHOULDER to kp(0.8f, 0.3f),
                PoseLm.RIGHT_SHOULDER to kp(1.0f, 0.3f),
                PoseLm.LEFT_HIP to kp(0.4f, 0.7f),
                PoseLm.RIGHT_HIP to kp(0.6f, 0.7f),
            ),
        )
        assertEquals(45.0, f.trunkLeanDeg()!!, 0.5)
    }

    @Test
    fun hasPose_reflectsLandmarkCount() {
        assertTrue(frame(emptyMap()).hasPose)
        assertFalse(PoseFrame(emptyList(), 0L).hasPose)
    }
}
