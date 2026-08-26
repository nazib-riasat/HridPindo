package com.hridpindo.app

import com.hridpindo.app.data.ble.ActivityCounts
import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.HrTick
import com.hridpindo.app.data.ble.WearInsights
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Defect **C51** — the detection path built its own rollups and lost the counts.
 *
 * C35 fixed `activityCounts` being null by attaching counts inside
 * `ContinuousSummary.build`. But `HrSyncWorker` builds a **second, independent**
 * rollup list for the segment detector and `detected_sessions`, via the raw
 * `HrRollup.perMinute`, and that one bypassed the attach.
 *
 * It was invisible to every test and to the summary data, because
 * `hr_minute_rollups` (written by the summary path) had counts while
 * `detected_sessions` (written by the detection path) did not. Found only by
 * reading the `rule` text of production rows: every one said *"…for 2 minutes or
 * more; movement not available"*, and `hrr_bpm` was NULL on all of them —
 * `recovery()` cannot return without a quiet level.
 *
 * The property under test is the observable one: **the published rule must say
 * movement was used.** A rule is the detector's own account of what it applied,
 * so asserting on it catches the bypass wherever it happens.
 */
class DetectionUsesMovementTest {

    private val t0 = 1_700_000_000_000L / HrRollup.MINUTE_MS * HrRollup.MINUTE_MS

    /** Ticks for `n` minutes at `hr`, one beat a second. */
    private fun ticks(fromMin: Int, n: Int, hr: Int) =
        (fromMin until fromMin + n).flatMap { m ->
            (0 until 60).map {
                HrTick(t0 + m * HrRollup.MINUTE_MS + it * 1000L, hr, listOf(60000.0 / hr))
            }
        }

    private fun wear() = ticks(0, 12, 62) + ticks(12, 5, 104) + ticks(17, 12, 70)

    private fun counts(): Map<Long, Double> =
        (0 until 29).associate { m ->
            (t0 + m * HrRollup.MINUTE_MS) to if (m in 12..16) 0.130 else 0.008
        }

    /** The bypass: raw rollups carry no counts, so detection runs rate-only. */
    @Test
    fun raw_rollups_alone_produce_a_movement_not_available_rule() {
        val raw = HrRollup.perMinute(wear())
        assertTrue("raw perMinute must never set counts — it is the producer C35 was about",
            raw.all { it.activityCounts == null })
        val bout = WearInsights.bouts(raw).firstOrNull()
        assertNotNull(bout)
        assertTrue("this is the defective output seen in production: ${bout!!.rule}",
            bout.rule.contains("movement not available"))
        assertNull("and recovery cannot return without a quiet level",
            WearInsights.recovery(raw, bout))
    }

    /** With the attach the detection path does what it claims. */
    @Test
    fun attached_rollups_use_movement_and_can_recover() {
        val attached = ActivityCounts.attach(HrRollup.perMinute(wear()), counts())
        assertTrue(attached.any { it.activityCounts != null })

        val bout = WearInsights.bouts(attached).firstOrNull()
        assertNotNull(bout)
        assertFalse("the rule must not claim movement was unavailable — it was: ${bout!!.rule}",
            bout.rule.contains("movement not available"))
        assertTrue("the rule must say movement was used: ${bout.rule}",
            bout.rule.contains("movement"))

        val hrr = WearInsights.recovery(attached, bout)
        assertNotNull("with counts present a clean recovery must be measurable", hrr)
        assertTrue(hrr!!.dropBpm > 0)
    }
}
