package com.hridpindo.app.data.cr

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Ridge regression — closed form (TRAINING_PLAN §8).
 *
 *     beta_hat = (XᵀX + lambda·I)⁻¹ Xᵀy
 *
 * ### Why ridge and not something stronger
 * The dataset this was written for has **n = 79 patients and ~13 features**.
 * Random forests and gradient boosting fit noise at that ratio and cannot be
 * defended in a clinical write-up. Ridge is the right capacity, it is
 * inspectable — which matters for a product whose whole claim is that its
 * clinical logic can be read — and per §8 it **will not be swapped for something
 * fancier if it underperforms**. A model that loses to a formula is a result, not
 * a problem to engineer around.
 *
 * ### Two details that are easy to get silently wrong
 * 1. **The intercept is never penalised.** Shrinking it drags every prediction
 *    toward zero rather than toward the mean, which looks like a mediocre fit
 *    instead of a bug. Handled by centring both X and y, fitting without an
 *    intercept column, then recovering it as `mean(y) − x̄ᵀβ`.
 * 2. **Features are standardised.** With raw units, lambda penalises a coefficient
 *    on "days after surgery" differently from one on "height in cm" purely
 *    because of scale, so the same lambda means different things per column. The
 *    scaling is learned on the TRAINING fold only and applied to the held-out
 *    row — computing it over all rows leaks the test point into the fit.
 */
object Ridge {

    /** A fitted model. [predict] applies the stored centring and scaling. */
    data class Model(
        val coefficients: List<Double>,
        val intercept: Double,
        val featureMean: List<Double>,
        val featureSd: List<Double>,
        val lambda: Double,
    ) {
        fun predict(x: List<Double>): Double {
            require(x.size == coefficients.size) {
                "expected ${coefficients.size} features, got ${x.size}"
            }
            var acc = intercept
            for (j in x.indices) {
                val z = if (featureSd[j] > 0.0) (x[j] - featureMean[j]) / featureSd[j] else 0.0
                acc += coefficients[j] * z
            }
            return acc
        }

        /** Coefficients in standardised units — directly comparable across features. */
        fun ranked(): List<Pair<Int, Double>> =
            coefficients.withIndex()
                .map { (i, c) -> i to c }
                .sortedByDescending { abs(it.second) }
    }

    /**
     * Fit on [x] (rows = samples) and [y].
     *
     * A feature with zero variance in the training fold is standardised to a
     * constant 0 column rather than dividing by zero, so it simply contributes
     * nothing instead of producing NaNs that propagate into every prediction.
     */
    fun fit(x: List<List<Double>>, y: List<Double>, lambda: Double): Model? {
        val n = x.size
        if (n == 0 || y.size != n) return null
        val p = x[0].size
        if (p == 0) return null

        val mean = DoubleArray(p)
        for (row in x) for (j in 0 until p) mean[j] += row[j]
        for (j in 0 until p) mean[j] /= n

        val sd = DoubleArray(p)
        for (row in x) for (j in 0 until p) {
            val d = row[j] - mean[j]
            sd[j] += d * d
        }
        for (j in 0 until p) sd[j] = sqrt(sd[j] / n)

        val z = Array(n) { i ->
            DoubleArray(p) { j -> if (sd[j] > 1e-12) (x[i][j] - mean[j]) / sd[j] else 0.0 }
        }
        val yMean = y.average()
        val yc = DoubleArray(n) { y[it] - yMean }

        // Normal equations on the centred, standardised design.
        val a = Array(p) { DoubleArray(p) }
        val b = DoubleArray(p)
        for (j in 0 until p) {
            for (k in j until p) {
                var s = 0.0
                for (i in 0 until n) s += z[i][j] * z[i][k]
                a[j][k] = s
                a[k][j] = s
            }
            a[j][j] += lambda
            var s = 0.0
            for (i in 0 until n) s += z[i][j] * yc[i]
            b[j] = s
        }

        val beta = solve(a, b) ?: return null
        var intercept = yMean
        // beta is in standardised space and z is centred, so the intercept is
        // simply the mean of y; kept explicit because it stops being true the
        // moment anyone changes the centring.
        return Model(beta.toList(), intercept, mean.toList(), sd.toList(), lambda)
    }

    /** Gaussian elimination with partial pivoting. Null when singular. */
    private fun solve(aIn: Array<DoubleArray>, bIn: DoubleArray): DoubleArray? {
        val p = bIn.size
        val a = Array(p) { aIn[it].copyOf() }
        val b = bIn.copyOf()
        for (col in 0 until p) {
            var pivot = col
            for (r in col + 1 until p) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            if (abs(a[pivot][col]) < 1e-12) return null
            if (pivot != col) {
                val t = a[pivot]; a[pivot] = a[col]; a[col] = t
                val tb = b[pivot]; b[pivot] = b[col]; b[col] = tb
            }
            for (r in col + 1 until p) {
                val f = a[r][col] / a[col][col]
                if (f == 0.0) continue
                for (c in col until p) a[r][c] -= f * a[col][c]
                b[r] -= f * b[col]
            }
        }
        val out = DoubleArray(p)
        for (r in p - 1 downTo 0) {
            var s = b[r]
            for (c in r + 1 until p) s -= a[r][c] * out[c]
            out[r] = s / a[r][r]
        }
        return out
    }

    /**
     * Leave-one-group-out cross-validation.
     *
     * [groups] must be the PATIENT, never the session or the row index: a patient
     * contributing several recordings would otherwise appear in both the training
     * and held-out sets, and the resulting score would be optimistic for a reason
     * no reader could see (§1.10a).
     */
    fun losoPredict(
        x: List<List<Double>>,
        y: List<Double>,
        groups: List<String>,
        lambda: Double,
    ): List<Double?> {
        val out = MutableList<Double?>(x.size) { null }
        for (g in groups.distinct()) {
            val trIdx = x.indices.filter { groups[it] != g }
            val teIdx = x.indices.filter { groups[it] == g }
            if (trIdx.isEmpty() || teIdx.isEmpty()) continue
            val m = fit(trIdx.map { x[it] }, trIdx.map { y[it] }, lambda) ?: continue
            for (i in teIdx) out[i] = m.predict(x[i])
        }
        return out
    }
}
