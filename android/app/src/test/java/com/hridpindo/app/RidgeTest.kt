package com.hridpindo.app

import com.hridpindo.app.data.cr.Ridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Ridge regression (TRAINING_PLAN §8).
 *
 * The properties tested here are the ones whose failure is **silent**: a
 * penalised intercept, standardisation leaking across a cross-validation split,
 * a zero-variance column producing NaN, and a singular system. Each of those
 * yields a model that still returns numbers, and numbers that still look like
 * predictions.
 *
 * Targets are computed by hand or from an exactly-determined system rather than
 * captured from a previous run — a test that records what the code already does
 * cannot catch a formula error, which is how C12 survived.
 */
class RidgeTest {

    /** y = 3 + 2·x1 − 1·x2 exactly; with lambda = 0 ridge must recover it. */
    @Test
    fun recovers_an_exact_linear_relationship_when_unpenalised() {
        val x = listOf(
            listOf(1.0, 1.0), listOf(2.0, 1.0), listOf(3.0, 2.0),
            listOf(4.0, 3.0), listOf(5.0, 5.0), listOf(6.0, 8.0),
        )
        val y = x.map { 3.0 + 2.0 * it[0] - 1.0 * it[1] }
        val m = Ridge.fit(x, y, lambda = 0.0)
        assertNotNull(m)
        for (i in x.indices) {
            assertEquals("row $i", y[i], m!!.predict(x[i]), 1e-6)
        }
    }

    /** The intercept must NOT be shrunk: predictions stay centred on mean(y). */
    @Test
    fun intercept_is_not_penalised_so_heavy_shrinkage_goes_to_the_mean() {
        val x = listOf(
            listOf(1.0), listOf(2.0), listOf(3.0), listOf(4.0), listOf(5.0),
        )
        val y = listOf(100.0, 102.0, 104.0, 106.0, 108.0)   // mean 104
        val m = Ridge.fit(x, y, lambda = 1e9)
        assertNotNull(m)
        // With the slope crushed, every prediction should approach mean(y) — not 0.
        for (row in x) {
            assertEquals(104.0, m!!.predict(row), 0.01)
        }
    }

    /** Increasing lambda must monotonically shrink the standardised coefficient. */
    @Test
    fun larger_lambda_shrinks_coefficients() {
        val x = (1..20).map { listOf(it.toDouble(), (it * it).toDouble()) }
        val y = x.map { 5.0 + 1.5 * it[0] + 0.2 * it[1] }
        var prev = Double.MAX_VALUE
        for (lam in listOf(0.0, 1.0, 10.0, 100.0, 1000.0)) {
            val m = Ridge.fit(x, y, lam)!!
            val mag = m.coefficients.sumOf { abs(it) }
            assertTrue("lambda=$lam did not shrink ($mag >= $prev)", mag <= prev + 1e-9)
            prev = mag
        }
    }

    /** A constant column must contribute nothing, not NaN. */
    @Test
    fun zero_variance_feature_does_not_produce_nan() {
        val x = listOf(
            listOf(1.0, 7.0), listOf(2.0, 7.0), listOf(3.0, 7.0), listOf(4.0, 7.0),
        )
        val y = listOf(2.0, 4.0, 6.0, 8.0)
        val m = Ridge.fit(x, y, lambda = 0.1)
        assertNotNull(m)
        for (row in x) {
            val p = m!!.predict(row)
            assertTrue("prediction was $p", p.isFinite())
        }
        assertEquals("constant column must get a zero coefficient", 0.0, m!!.coefficients[1], 1e-9)
    }

    /** Perfectly collinear features make XᵀX singular at lambda = 0. */
    @Test
    fun singular_system_returns_null_rather_than_garbage() {
        val x = listOf(
            listOf(1.0, 2.0), listOf(2.0, 4.0), listOf(3.0, 6.0), listOf(4.0, 8.0),
        )
        val y = listOf(1.0, 2.0, 3.0, 4.0)
        assertNull("exactly collinear at lambda=0 must not silently return a fit",
            Ridge.fit(x, y, lambda = 0.0))
        // The ridge penalty is exactly what makes this solvable again.
        assertNotNull(Ridge.fit(x, y, lambda = 1.0))
    }

    @Test
    fun rejects_mismatched_input() {
        assertNull(Ridge.fit(emptyList(), emptyList(), 1.0))
        assertNull(Ridge.fit(listOf(listOf(1.0)), listOf(1.0, 2.0), 1.0))
    }

    /**
     * LOSO must group by patient. A patient with several rows must never appear
     * in both sides of a split — the failure is invisible because it only makes
     * the score better.
     */
    @Test
    fun loso_never_trains_on_the_held_out_patient() {
        // Patient "A" has a wildly different intercept from everyone else. If A's
        // own rows leaked into training, A would be predicted well; held out
        // properly, A must be predicted badly.
        val x = mutableListOf<List<Double>>()
        val y = mutableListOf<Double>()
        val g = mutableListOf<String>()
        for (i in 1..10) {
            x.add(listOf(i.toDouble())); y.add(10.0 + i.toDouble()); g.add("P$i")
        }
        x.add(listOf(3.0)); y.add(500.0); g.add("A")
        x.add(listOf(4.0)); y.add(505.0); g.add("A")

        val preds = Ridge.losoPredict(x, y, g, lambda = 1.0)
        val aIdx = g.indices.filter { g[it] == "A" }
        for (i in aIdx) {
            assertNotNull(preds[i])
            assertTrue(
                "A was predicted as ${preds[i]} — its own rows leaked into training",
                preds[i]!! < 100.0,
            )
        }
    }

    @Test
    fun predict_rejects_a_wrong_length_row() {
        val m = Ridge.fit(
            listOf(listOf(1.0, 2.0), listOf(2.0, 1.0), listOf(3.0, 4.0)),
            listOf(1.0, 2.0, 3.0), 1.0,
        )!!
        try {
            m.predict(listOf(1.0))
            throw AssertionError("expected an exception for a 1-feature row")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }
}
