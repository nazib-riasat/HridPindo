package com.hridpindo.app

import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.ble.WearInsights
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Defect **C47** — automatic heart-rate recovery was unreachable in the one
 * situation it exists for.
 *
 * `recovery()` required the minute after a bout to sit inside the wear's own
 * quietest quarter. On a purpose-run wear (10 min seated rest → 5 min walk →
 * 12 min seated recovery) that bar was **0.0106 g**, set by the deliberately
 * still opening, while sitting *after* the walk measured **0.020–0.028 g**.
 * Sitting after exercise is busier than sitting before it — breathing harder,
 * shifting — so post-exercise rest could never qualify. **Zero recoveries from a
 * textbook recovery period.**
 *
 * Complete stillness is not achievable for a real patient (project owner,
 * 2026-08-11), so "stopped" is now judged relative to the effort: movement must
 * have fallen below [Tuning.RECOVERY_MAX_ACTIVITY_FRACTION] of the bout's own
 * mean activity.
 *
 * The numbers below are the measured ones from that wear.
 */
class RecoveryLeniencyTest {

    private val t0 = 1_700_000_000_000L / HrRollup.MINUTE_MS * HrRollup.MINUTE_MS

    private fun minute(i: Int, hr: Double, act: Double) = MinuteRollup(
        minuteStartMs = t0 + i * HrRollup.MINUTE_MS,
        hrMin = (hr - 2).toInt(), hrMean = hr, hrMax = (hr + 2).toInt(),
        beatCount = 60, rmssdMs = 30.0, artefactPct = 0.0, quality = 1.0,
        activityCounts = act,
    )

    /** The real wear: very still rest, a walk, then realistically-busy sitting. */
    private fun wear(recoveryActivity: Double) =
        (0 until 11).map { minute(it, 91.0, 0.008) } +          // seated rest, very still
            (11 until 16).map { minute(it, 104.0, 0.130) } +    // walking
            (16 until 30).map { minute(it, 79.0, recoveryActivity) }

    @Test
    fun realistic_post_exercise_sitting_now_yields_a_recovery() {
        val w = wear(recoveryActivity = 0.025)                  // measured 0.020-0.028
        val bout = WearInsights.bouts(w).firstOrNull()
        assertNotNull("the walk should be detected", bout)
        val r = WearInsights.recovery(w, bout!!)
        assertNotNull(
            "0.025 g is 19% of the 0.130 g effort — that is stopping, even though it " +
                "is above the wear's quietest quarter",
            r,
        )
        assertTrue("recovery must be a fall in rate", r!!.dropBpm > 0)
    }

    /** The guard must still refuse when the patient never actually stopped. */
    @Test
    fun still_refuses_when_effort_continued() {
        val w = wear(recoveryActivity = 0.120)                  // 92% of the bout
        val bout = WearInsights.bouts(w).firstOrNull()
        assertNotNull(bout)
        assertNull(
            "movement barely fell — a 'recovery' measured across continued effort " +
                "is a wrong number, not a low one",
            WearInsights.recovery(w, bout!!),
        )
    }

    /** The boundary is the effort's own level, not an absolute figure. */
    @Test
    fun the_ceiling_is_a_fraction_of_the_bouts_own_activity() {
        val bout = WearInsights.bouts(wear(0.025)).first()
        val ceiling = bout.meanActivity!! * Tuning.RECOVERY_MAX_ACTIVITY_FRACTION
        assertTrue("0.025 must sit under the ceiling", 0.025 <= ceiling)
        assertTrue("0.120 must sit above it", 0.120 > ceiling)
    }

    /** The rule text has to describe what was actually applied. */
    @Test
    fun the_published_rule_states_the_relative_test() {
        val w = wear(0.025)
        val r = WearInsights.recovery(w, WearInsights.bouts(w).first())!!
        assertTrue(
            "rule was: ${r.rule}",
            r.rule.contains("effort") && !r.rule.contains("quiet level"),
        )
    }
}
