package com.hridpindo.app

import com.hridpindo.app.data.BodySide
import com.hridpindo.app.data.Keypoint
import com.hridpindo.app.data.PoseFrame
import com.hridpindo.app.data.PoseLm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The geometry the sit-to-stand test reports.
 *
 * Untested until 2026-08-08. It matters because these angles are the *clinical
 * output* of the movement tests: the rep counter watches the knee angle, and a
 * systematic error here changes a patient's recorded functional capacity while
 * looking entirely plausible on screen.
 *
 * Note what is NOT being tested: MediaPipe's landmark detection, which is a
 * pretrained neural network and not ours. This tests only the arithmetic we
 * wrote on top of its output.
 */
class PoseModelTest {

    private fun frame(vararg pts: Pair<Int, Triple<Float, Float, Float>>): PoseFrame {
        val list = MutableList(PoseLm.COUNT) { Keypoint(0f, 0f, 0f, 0f) }   // vis 0 = not visible
        pts.forEach { (i, p) -> list[i] = Keypoint(p.first, p.second, 0f, p.third) }
        return PoseFrame(list, 0L)
    }

    // Image coordinates: x right, y DOWN.
    private fun leg(hip: Pair<Float, Float>, knee: Pair<Float, Float>, ankle: Pair<Float, Float>) =
        frame(
            PoseLm.LEFT_HIP to Triple(hip.first, hip.second, 1f),
            PoseLm.LEFT_KNEE to Triple(knee.first, knee.second, 1f),
            PoseLm.LEFT_ANKLE to Triple(ankle.first, ankle.second, 1f),
        )

    // ── knee angle ─────────────────────────────────────────────────────────

    /** A straight leg is 180°, and the code's own docs say standing reads ~175°.
     *  If this drifted, every sit-to-stand rep boundary would move. */
    @Test
    fun a_straight_leg_is_one_hundred_and_eighty_degrees() {
        val f = leg(hip = 0.5f to 0.4f, knee = 0.5f to 0.6f, ankle = 0.5f to 0.8f)
        assertEquals(180.0, f.kneeAngle(BodySide.LEFT)!!, 0.5)
    }

    /** Seated: thigh horizontal, shin vertical. The docs say ~90°. */
    @Test
    fun a_right_angled_knee_is_ninety_degrees() {
        val f = leg(hip = 0.3f to 0.6f, knee = 0.5f to 0.6f, ankle = 0.5f to 0.8f)
        assertEquals(90.0, f.kneeAngle(BodySide.LEFT)!!, 0.5)
    }

    @Test
    fun the_angle_is_interior_and_never_exceeds_a_half_turn() {
        val f = leg(hip = 0.5f to 0.7f, knee = 0.5f to 0.6f, ankle = 0.5f to 0.7f)
        val a = f.kneeAngle(BodySide.LEFT)!!
        assertTrue("got $a", a in 0.0..180.0)
    }

    // ── missing data must produce nothing, never zero ──────────────────────

    /** A joint the model could not see must yield null. Returning 0° would read
     *  as a fully flexed knee — a measurement, from an absence. */
    @Test
    fun an_invisible_landmark_yields_null_rather_than_a_number() {
        val f = frame(
            PoseLm.LEFT_HIP to Triple(0.5f, 0.4f, 1f),
            PoseLm.LEFT_KNEE to Triple(0.5f, 0.6f, 0f),      // not visible
            PoseLm.LEFT_ANKLE to Triple(0.5f, 0.8f, 1f),
        )
        assertNull(f.kneeAngle(BodySide.LEFT))
    }

    @Test
    fun coincident_points_yield_null_rather_than_dividing_by_zero() {
        val f = leg(hip = 0.5f to 0.6f, knee = 0.5f to 0.6f, ankle = 0.5f to 0.8f)
        assertNull(f.kneeAngle(BodySide.LEFT))
    }

    @Test
    fun an_empty_frame_reports_that_it_has_no_pose() {
        assertTrue(!PoseFrame(emptyList(), 0L).hasPose)
        assertTrue(PoseFrame(List(PoseLm.COUNT) { Keypoint(0f, 0f, 0f, 1f) }, 0L).hasPose)
    }

    // ── side selection ─────────────────────────────────────────────────────

    /** Averaging both sides is only correct when both are confidently visible;
     *  with one side hidden the answer must be the visible side, not a blend
     *  with a garbage value. */
    @Test
    fun one_visible_side_is_used_alone_rather_than_averaged_with_nothing() {
        val f = frame(
            PoseLm.LEFT_HIP to Triple(0.3f, 0.6f, 1f),
            PoseLm.LEFT_KNEE to Triple(0.5f, 0.6f, 1f),
            PoseLm.LEFT_ANKLE to Triple(0.5f, 0.8f, 1f),
            PoseLm.RIGHT_KNEE to Triple(0.9f, 0.9f, 0f),
        )
        assertEquals(90.0, f.kneeAngle()!!, 0.5)
    }

    // ── trunk lean ─────────────────────────────────────────────────────────

    @Test
    fun an_upright_trunk_leans_zero_degrees() {
        val f = frame(
            PoseLm.LEFT_SHOULDER to Triple(0.4f, 0.3f, 1f),
            PoseLm.RIGHT_SHOULDER to Triple(0.6f, 0.3f, 1f),
            PoseLm.LEFT_HIP to Triple(0.4f, 0.7f, 1f),
            PoseLm.RIGHT_HIP to Triple(0.6f, 0.7f, 1f),
        )
        assertEquals(0.0, f.trunkLeanDeg()!!, 1.0)
    }

    @Test
    fun leaning_forward_reports_a_positive_angle() {
        val f = frame(
            PoseLm.LEFT_SHOULDER to Triple(0.5f, 0.5f, 1f),
            PoseLm.RIGHT_SHOULDER to Triple(0.7f, 0.5f, 1f),
            PoseLm.LEFT_HIP to Triple(0.4f, 0.7f, 1f),
            PoseLm.RIGHT_HIP to Triple(0.6f, 0.7f, 1f),
        )
        val lean = f.trunkLeanDeg()!!
        assertNotNull(lean)
        assertTrue("expected a measurable lean, got $lean", lean > 10.0)
    }

    @Test
    fun trunk_lean_without_both_shoulders_and_hips_is_null() {
        val f = frame(PoseLm.LEFT_SHOULDER to Triple(0.4f, 0.3f, 1f))
        assertNull(f.trunkLeanDeg())
    }
}
