package com.hridpindo.app

import com.hridpindo.app.data.AgreementStats
import com.hridpindo.app.data.PairSample
import com.hridpindo.app.data.ValidationStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the validation-harness statistics against hand-computed references
 * (the ICC example below was worked out manually with the Shrout-Fleiss
 * two-way ANOVA decomposition — see the comment — so the implementation is
 * checked against an independent calculation, not against itself).
 */
class ValidationStatsTest {

    private fun pairs(vararg pg: Pair<Double, Double>, subjectId: Int = 1) =
        pg.mapIndexed { i, (p, g) -> PairSample(p, g, subjectId + i) }

    // ── Bland-Altman / error metrics ───────────────────────────────────────

    @Test
    fun perfectAgreement_zeroErrorAndIccOne() {
        val s = ValidationStats.compute(
            pairs(60.0 to 60.0, 80.0 to 80.0, 100.0 to 100.0, 120.0 to 120.0),
        )!!
        assertEquals(0.0, s.bias, 1e-9)
        assertEquals(0.0, s.sdDiff, 1e-9)
        assertEquals(0.0, s.loaLow, 1e-9)
        assertEquals(0.0, s.loaHigh, 1e-9)
        assertEquals(0.0, s.mae, 1e-9)
        assertEquals(0.0, s.rmse, 1e-9)
        assertEquals(0.0, s.mape!!, 1e-9)
        assertEquals(1.0, s.icc!!, 1e-9)
    }

    @Test
    fun constantOffset_biasEqualsOffset_iccPenalised() {
        // Phone always reads +5: perfect correlation but imperfect ABSOLUTE agreement.
        // Hand-computed ANOVA: MSR = 4000/3, MSC = 50, MSE = 0 →
        // ICC = (4000/3) / (4000/3 + 0.5·50) = 1333.3̅/1358.3̅ = 0.981595…
        val s = ValidationStats.compute(
            pairs(65.0 to 60.0, 85.0 to 80.0, 105.0 to 100.0, 125.0 to 120.0),
        )!!
        assertEquals(5.0, s.bias, 1e-9)
        assertEquals(0.0, s.sdDiff, 1e-9)
        assertEquals(5.0, s.loaLow, 1e-9)
        assertEquals(5.0, s.loaHigh, 1e-9)
        assertEquals(5.0, s.mae, 1e-9)
        assertEquals(5.0, s.rmse, 1e-9)
        assertTrue(s.icc!! < 1.0)
        assertEquals(0.98160, s.icc!!, 1e-4)
    }

    @Test
    fun handComputedExample_allStatsMatch() {
        // Pairs (phone, gold): (10,12) (14,13) (18,17) (22,20).
        // Hand-computed:
        //   diffs = −2, +1, +1, +2 → bias 0.5; SD(n−1) = √3 = 1.7320508
        //   LoA = 0.5 ± 1.96·√3 → (−2.89482, 3.89482)
        //   MAE = 1.5; RMSE = √2.5 = 1.5811388
        //   MAPE = mean(2/12, 1/13, 1/17, 2/20)·100 = 10.06033 %
        //   ANOVA: grand = 15.75; SSrows = 116.5 → MSR = 38.8333; SScols = 0.5 →
        //   MSC = 0.5; SStotal = 121.5 → SSE = 4.5 → MSE = 1.5
        //   ICC(2,1) = (38.8333−1.5)/(38.8333+1.5+0.5·(0.5−1.5)) = 37.3333/39.8333
        //            = 0.937238
        val s = ValidationStats.compute(
            pairs(10.0 to 12.0, 14.0 to 13.0, 18.0 to 17.0, 22.0 to 20.0),
        )!!
        assertEquals(4, s.nPairs)
        assertEquals(4, s.nSubjects)
        assertEquals(0.5, s.bias, 1e-9)
        assertEquals(1.7320508, s.sdDiff, 1e-6)
        assertEquals(-2.89482, s.loaLow, 1e-4)
        assertEquals(3.89482, s.loaHigh, 1e-4)
        assertEquals(1.5, s.mae, 1e-9)
        assertEquals(1.5811388, s.rmse, 1e-6)
        assertEquals(10.06033, s.mape!!, 1e-3)
        assertEquals(0.937238, s.icc!!, 1e-4)
        assertEquals(16.0, s.meanPhone, 1e-9)
        assertEquals(15.5, s.meanGold, 1e-9)
    }

    // ── Guards / edge cases ────────────────────────────────────────────────

    @Test
    fun fewerThanMinPairs_returnsNull() {
        assertNull(ValidationStats.compute(pairs(70.0 to 71.0, 72.0 to 70.0)))
    }

    @Test
    fun allValuesIdentical_iccUndefinedButStatsValid() {
        val s = ValidationStats.compute(pairs(50.0 to 50.0, 50.0 to 50.0, 50.0 to 50.0))!!
        assertEquals(0.0, s.bias, 1e-9)
        assertEquals(0.0, s.mae, 1e-9)
        assertNull(s.icc) // no variance anywhere → ICC undefined, not 1 or NaN
    }

    @Test
    fun mapeSkipsZeroGoldPairs() {
        val s = ValidationStats.compute(
            pairs(10.0 to 0.0, 11.0 to 10.0, 22.0 to 20.0, 33.0 to 30.0),
        )!!
        // Only the three non-zero-gold pairs contribute: each 10% → 10%.
        assertEquals(10.0, s.mape!!, 1e-9)
    }

    @Test
    fun subjectCounting_repeatedSubjectIsOneSubject() {
        val s = ValidationStats.compute(
            listOf(
                PairSample(70.0, 71.0, subjectId = 7),
                PairSample(72.0, 70.0, subjectId = 7),
                PairSample(75.0, 76.0, subjectId = 7),
            ),
        )!!
        assertEquals(3, s.nPairs)
        assertEquals(1, s.nSubjects)
    }

    // ── MCID verdict (decision rule from plan §3.5.5) ─────────────────────

    private fun statsWithLoa(low: Double, high: Double) = AgreementStats(
        nPairs = 30, nSubjects = 30, bias = (low + high) / 2, sdDiff = 1.0,
        loaLow = low, loaHigh = high, mae = 1.0, rmse = 1.0, mape = null,
        icc = 0.95, meanPhone = 0.0, meanGold = 0.0,
    )

    @Test
    fun fitForTrackingChange_loaInsideMcid() {
        val verdict = ValidationStats.fitForTrackingChange(statsWithLoa(-10.0, 20.0), mcid = 25.0)
        assertNotNull(verdict)
        assertTrue(verdict!!)
    }

    @Test
    fun fitForTrackingChange_loaWiderThanMcid() {
        val verdict = ValidationStats.fitForTrackingChange(statsWithLoa(-10.0, 20.0), mcid = 15.0)
        assertFalse(verdict!!)
    }

    @Test
    fun fitForTrackingChange_noMcidConfigured() {
        assertNull(ValidationStats.fitForTrackingChange(statsWithLoa(-1.0, 1.0), mcid = null))
    }
}
