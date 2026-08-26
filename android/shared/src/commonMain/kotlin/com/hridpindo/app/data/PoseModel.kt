package com.hridpindo.app.data

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.hypot

/** One BlazePose keypoint, image-normalized: x,y in 0..1; z = relative depth; visibility 0..1. */
data class Keypoint(val x: Float, val y: Float, val z: Float, val visibility: Float)

enum class BodySide { LEFT, RIGHT }

/** BlazePose 33-landmark indices — the subset the CR movement tests use. */
object PoseLm {
    const val NOSE = 0
    const val LEFT_SHOULDER = 11
    const val RIGHT_SHOULDER = 12
    const val LEFT_HIP = 23
    const val RIGHT_HIP = 24
    const val LEFT_KNEE = 25
    const val RIGHT_KNEE = 26
    const val LEFT_ANKLE = 27
    const val RIGHT_ANKLE = 28
    const val COUNT = 33
}

/**
 * A single detected pose: the 33 normalized BlazePose keypoints + the frame timestamp (ms).
 *
 * KEYPOINTS ONLY — there is no pixel data on this object. mobile_only_CR.md §4.6 requires that
 * only joint coordinates/angles are computed or stored, never raw video/images. Angles are 2-D
 * (image-plane x,y), which are the most stable for the sagittal-plane CR movements (sit-to-stand
 * / TUG / gait, filmed from the side); z is retained for future use but not used in the angles.
 * Pure Kotlin → unit-testable without a device. (The movement thresholds that consume these
 * angles still need on-device tuning and clinician sign-off before any clinical meaning.)
 */
class PoseFrame(val points: List<Keypoint>, val timestampMs: Long) {

    /** True when a full 33-landmark pose was returned (vs. an empty "no person in frame"). */
    val hasPose: Boolean get() = points.size >= PoseLm.COUNT

    fun point(i: Int): Keypoint? = points.getOrNull(i)

    /** Knee flexion at [side] = interior angle hip–knee–ankle. ~90° seated, ~175° fully standing. */
    fun kneeAngle(side: BodySide): Double? = when (side) {
        BodySide.LEFT -> jointAngle(PoseLm.LEFT_HIP, PoseLm.LEFT_KNEE, PoseLm.LEFT_ANKLE)
        BodySide.RIGHT -> jointAngle(PoseLm.RIGHT_HIP, PoseLm.RIGHT_KNEE, PoseLm.RIGHT_ANKLE)
    }

    /** Hip flexion at [side] = interior angle shoulder–hip–knee. Smaller when seated/flexed forward. */
    fun hipAngle(side: BodySide): Double? = when (side) {
        BodySide.LEFT -> jointAngle(PoseLm.LEFT_SHOULDER, PoseLm.LEFT_HIP, PoseLm.LEFT_KNEE)
        BodySide.RIGHT -> jointAngle(PoseLm.RIGHT_SHOULDER, PoseLm.RIGHT_HIP, PoseLm.RIGHT_KNEE)
    }

    /** Best-available knee/hip angle — averages both sides when both are confidently visible. */
    fun kneeAngle(): Double? = bestOfSides { kneeAngle(it) }
    fun hipAngle(): Double? = bestOfSides { hipAngle(it) }

    /**
     * Trunk lean from vertical, degrees: 0 = upright, larger = leaning forward/back. Computed
     * from the mid-shoulder → mid-hip vector vs. the image vertical (image y grows downward).
     */
    fun trunkLeanDeg(): Double? {
        val sh = midpoint(PoseLm.LEFT_SHOULDER, PoseLm.RIGHT_SHOULDER) ?: return null
        val hp = midpoint(PoseLm.LEFT_HIP, PoseLm.RIGHT_HIP) ?: return null
        val dx = sh.first - hp.first
        val dy = sh.second - hp.second
        val mag = hypot(dx, dy)
        if (mag == 0f) return null
        val cos = ((-dy) / mag).coerceIn(-1f, 1f) // shoulders above hips ⇒ -dy points "up"
        return acos(cos.toDouble()) * 180.0 / PI
    }

    private fun bestOfSides(f: (BodySide) -> Double?): Double? {
        val l = f(BodySide.LEFT); val r = f(BodySide.RIGHT)
        return when {
            l != null && r != null -> (l + r) / 2.0
            else -> l ?: r
        }
    }

    private fun midpoint(i: Int, j: Int): Pair<Float, Float>? {
        val a = visiblePoint(i) ?: return null
        val b = visiblePoint(j) ?: return null
        return ((a.x + b.x) / 2f) to ((a.y + b.y) / 2f)
    }

    /** The keypoint only if confidently visible, else null — keeps angles honest under occlusion. */
    private fun visiblePoint(i: Int): Keypoint? =
        points.getOrNull(i)?.takeIf { it.visibility >= MIN_VISIBILITY }

    /** Interior angle (degrees) at vertex [bIdx] of the a–b–c triple, in the image plane. */
    private fun jointAngle(aIdx: Int, bIdx: Int, cIdx: Int): Double? {
        val a = visiblePoint(aIdx) ?: return null
        val b = visiblePoint(bIdx) ?: return null
        val c = visiblePoint(cIdx) ?: return null
        val abx = a.x - b.x; val aby = a.y - b.y
        val cbx = c.x - b.x; val cby = c.y - b.y
        val magAb = hypot(abx, aby); val magCb = hypot(cbx, cby)
        if (magAb == 0f || magCb == 0f) return null
        val cos = ((abx * cbx + aby * cby) / (magAb * magCb)).coerceIn(-1f, 1f)
        return acos(cos.toDouble()) * 180.0 / PI
    }

    companion object {
        /** Below this MediaPipe visibility we treat a landmark as occluded and skip it. */
        const val MIN_VISIBILITY = 0.5f
    }
}
