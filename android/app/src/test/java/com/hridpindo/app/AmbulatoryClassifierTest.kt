package com.hridpindo.app

import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.cr.AmbulatoryClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Parity test for the shipped activity classifier.
 *
 * The model was fitted in Python (`frailty_analysis/exp1e_ship_binary.py`) and
 * re-implemented here. **Every reimplementation in this project has produced
 * plausible wrong output at least once** — three R-peak detectors, a WFDB parser,
 * a units conversion, an R-R corrector. So the Kotlin is not trusted because it
 * looks right; it is checked against 20 rows whose probabilities were computed by
 * the fitting code itself, to 1e-9.
 *
 * If this test fails after someone edits the coefficients by hand, the coefficients
 * are wrong, not the test. Regenerate both together with `exp1e_ship_binary.py`.
 */
class AmbulatoryClassifierTest {

    private fun fixture(): List<Pair<DoubleArray, Pair<Double, Int>>> {
        val stream = javaClass.classLoader!!.getResourceAsStream("parity_fixture.csv")
        requireNotNull(stream) { "parity_fixture.csv missing from test resources" }
        val lines = stream.bufferedReader().readLines().filter { it.isNotBlank() }
        return lines.drop(1).map { line ->
            val p = line.split(",")
            val x = DoubleArray(6) { p[it].toDouble() }
            x to (p[6].toDouble() to p[7].toInt())
        }
    }

    @Test
    fun kotlin_matches_the_python_fit_to_nine_decimals() {
        val rows = fixture()
        assertEquals("fixture should carry 20 cohort rows + 2 from a real device", 22, rows.size)
        var worst = 0.0
        for ((x, expected) in rows) {
            val r = AmbulatoryClassifier.classify(x)
            worst = maxOf(worst, abs(r.probability - expected.first))
            assertEquals("label disagrees for ${x.toList()}", expected.second,
                if (r.ambulatory) 1 else 0)
        }
        assertTrue("worst probability divergence was $worst — the port is not faithful",
            worst < 1e-9)
    }

    /** A minute with no movement figure must yield null, never a guess. */
    /**
     * The scale contract. Two features are absolute, so the model's training scale
     * must match what `ActivityCounts.kt` emits. An earlier fit trained on SUMS
     * (~30) while the device produces MEANS (~0.016) — 1500x apart — and the
     * parity test above could not see it, because it compares Kotlin to Python on
     * identical inputs. These two rows come from a real wear, so they can.
     */
    @Test
    fun the_model_works_on_values_a_real_device_produced() {
        val rows = fixture()
        assertTrue("fixture must include real device rows", rows.size > 20)
        val device = rows.takeLast(2)
        val walking = device[0]
        val resting = device[1]
        assertEquals("a real walking minute must read as ambulatory", 1, walking.second.second)
        assertEquals("a real resting minute must not", 0, resting.second.second)
        assertTrue("device walking probability should be high, was ${walking.second.first}",
            walking.second.first > 0.6)
    }

    @Test
    fun a_minute_without_movement_is_not_classified() {
        val m = MinuteRollup(
            minuteStartMs = 0L, hrMin = 70, hrMean = 80.0, hrMax = 90, beatCount = 60,
            rmssdMs = 30.0, artefactPct = 0.0, quality = 1.0, activityCounts = null,
        )
        assertNull(AmbulatoryClassifier.classify(m, null, 0.02, 70.0))
    }

    /** And one without a rate, likewise. */
    @Test
    fun a_minute_without_a_rate_is_not_classified() {
        val m = MinuteRollup(
            minuteStartMs = 0L, hrMin = null, hrMean = null, hrMax = null, beatCount = 0,
            rmssdMs = null, artefactPct = 0.0, quality = 0.0, activityCounts = 0.05,
        )
        assertNull(AmbulatoryClassifier.classify(m, null, 0.02, 70.0))
    }

    /** Slopes are zero at the first minute, not undefined. */
    @Test
    fun the_first_minute_has_zero_slopes() {
        val m = MinuteRollup(
            minuteStartMs = 0L, hrMin = 70, hrMean = 80.0, hrMax = 90, beatCount = 60,
            rmssdMs = 30.0, artefactPct = 0.0, quality = 1.0, activityCounts = 0.05,
        )
        val f = AmbulatoryClassifier.features(m, null, 0.02, 70.0)!!
        assertEquals(0.0, f[3], 1e-12)   // hr_slope
        assertEquals(0.0, f[4], 1e-12)   // activity_slope
    }

    /** Walking must score above sitting — the direction the model exists to capture. */
    @Test
    fun walking_scores_higher_than_sitting() {
        fun minute(act: Double, hr: Double) = MinuteRollup(
            minuteStartMs = 0L, hrMin = (hr - 2).toInt(), hrMean = hr, hrMax = (hr + 2).toInt(),
            beatCount = 60, rmssdMs = 30.0, artefactPct = 0.0, quality = 1.0,
            activityCounts = act,
        )
        val sitting = AmbulatoryClassifier.classify(minute(0.008, 72.0), null, 0.02, 70.0)!!
        val walking = AmbulatoryClassifier.classify(minute(0.130, 100.0), null, 0.02, 70.0)!!
        assertTrue("sitting ${sitting.probability} should score below walking ${walking.probability}",
            walking.probability > sitting.probability)
        assertTrue("a 0.13 g minute at +30 bpm should read as ambulatory", walking.ambulatory)
    }

    /** The published rule must describe what was applied, as everything else does. */
    @Test
    fun the_result_carries_its_rule() {
        val r = AmbulatoryClassifier.classify(doubleArrayOf(0.13, 6.5, 30.0, 5.0, 0.1, 1.0))
        assertTrue(r.rule.contains("this wear's own"))
        assertTrue(r.rule.contains("model v${AmbulatoryClassifier.MODEL_VERSION}"))
    }

    @Test
    fun median_activity_ignores_minutes_without_movement() {
        val rows = listOf(0.01, null, 0.03, 0.02, null).mapIndexed { i, a ->
            MinuteRollup(
                minuteStartMs = i * HrRollup.MINUTE_MS, hrMin = 70, hrMean = 75.0, hrMax = 80,
                beatCount = 60, rmssdMs = 30.0, artefactPct = 0.0, quality = 1.0,
                activityCounts = a,
            )
        }
        assertEquals(0.02, AmbulatoryClassifier.medianActivity(rows)!!, 1e-12)
        assertNull(AmbulatoryClassifier.medianActivity(rows.map { it.copy(activityCounts = null) }))
    }

    // ── bout-level labelling ────────────────────────────────────────────────

    private fun wear(): List<MinuteRollup> =
        (0 until 12).map { minuteOf(it, 0.008, 62.0) } +
            (12 until 17).map { minuteOf(it, 0.130, 104.0) } +
            (17 until 29).map { minuteOf(it, 0.022, 72.0) }

    private fun minuteOf(i: Int, act: Double, hr: Double) = MinuteRollup(
        minuteStartMs = i * HrRollup.MINUTE_MS,
        hrMin = (hr - 2).toInt(), hrMean = hr, hrMax = (hr + 2).toInt(),
        beatCount = 60, rmssdMs = 30.0, artefactPct = 0.0, quality = 1.0,
        activityCounts = act,
    )

    @Test
    fun a_walking_bout_is_labelled_ambulatory() {
        val w = wear()
        val r = AmbulatoryClassifier.classifyBout(
            w, 12 * HrRollup.MINUTE_MS, 17 * HrRollup.MINUTE_MS, 62.0,
        )
        assertNotNull(r)
        assertTrue("walking bout scored ${r!!.probability}", r.ambulatory)
        assertTrue(r.rule.contains("mean over 5 minute"))
    }

    @Test
    fun a_seated_stretch_is_not_labelled_ambulatory() {
        val w = wear()
        val r = AmbulatoryClassifier.classifyBout(
            w, 0L, 12 * HrRollup.MINUTE_MS, 62.0,
        )
        assertNotNull(r)
        assertTrue("seated stretch scored ${r!!.probability}", !r.ambulatory)
    }

    /** No movement anywhere in the bout means no class — never a default one. */
    @Test
    fun a_bout_without_movement_yields_no_class() {
        val w = wear().map { it.copy(activityCounts = null) }
        assertNull(AmbulatoryClassifier.classifyBout(
            w, 12 * HrRollup.MINUTE_MS, 17 * HrRollup.MINUTE_MS, 62.0))
    }
}
