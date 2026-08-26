package com.hridpindo.app

import com.hridpindo.app.data.PairSample
import com.hridpindo.app.data.ValidationStats
import com.hridpindo.app.data.cr.Ridge
import org.junit.Test
import java.io.File

/**
 * TRAINING_PLAN §8 — Experiment 6, the ML comparison arm.
 *
 * **Question: does a fitted model add anything over measurement?** Ridge, LOSO
 * grouped by patient, scored by the shipped [ValidationStats] — the same
 * yardstick Experiment 2 used, so the model is judged exactly as our sensors are.
 *
 * For max HR the model competes against the formulae the app would otherwise use
 * (Tanaka and 220−age). §8 commits in advance: ridge **will not be swapped for
 * something fancier if it underperforms**. A model that loses to a formula is a
 * result.
 *
 * Missing feature values are imputed to the **training fold's** mean, never the
 * whole column's — imputing from all rows leaks the held-out patient into its own
 * training set, and the only symptom is a better score.
 *
 * Inert without EXP1_DIR.
 */
class Exp6ModelHarness {

    private data class Data(
        val patients: List<String>,
        val featureNames: List<String>,
        val x: List<List<Double?>>,
        val targets: Map<String, List<Double?>>,
    )

    private fun load(f: File): Data {
        val lines = f.readLines().filter { it.isNotBlank() }
        val header = lines.first().split(",")
        val targetNames = listOf("max_hr", "max_load", "sixmwt")
        val featureIdx = header.indices.filter {
            header[it] != "patient" && header[it] !in targetNames
        }
        val patients = mutableListOf<String>()
        val x = mutableListOf<List<Double?>>()
        val targets = targetNames.associateWith { mutableListOf<Double?>() }
        for (line in lines.drop(1)) {
            val p = line.split(",")
            if (p.size < header.size) continue
            patients += p[header.indexOf("patient")]
            x += featureIdx.map { p[it].toDoubleOrNull() }
            for (t in targetNames) targets.getValue(t) += p[header.indexOf(t)].toDoubleOrNull()
        }
        return Data(patients, featureIdx.map { header[it] }, x, targets)
    }

    /** Impute against the training rows only. */
    private fun impute(
        x: List<List<Double?>>,
        trainIdx: List<Int>,
    ): Pair<List<List<Double>>, List<Double>> {
        val p = x[0].size
        val means = (0 until p).map { j ->
            val v = trainIdx.mapNotNull { x[it][j] }
            if (v.isEmpty()) 0.0 else v.average()
        }
        return x.map { row -> row.mapIndexed { j, v -> v ?: means[j] } } to means
    }

    private fun losoWithImputation(
        x: List<List<Double?>>,
        y: List<Double>,
        groups: List<String>,
        lambda: Double,
    ): List<Double?> {
        val out = MutableList<Double?>(x.size) { null }
        for (g in groups.distinct()) {
            val tr = x.indices.filter { groups[it] != g }
            val te = x.indices.filter { groups[it] == g }
            if (tr.isEmpty() || te.isEmpty()) continue
            val (filled, _) = impute(x, tr)
            val m = Ridge.fit(tr.map { filled[it] }, tr.map { y[it] }, lambda) ?: continue
            for (i in te) out[i] = m.predict(filled[i])
        }
        return out
    }

    @Test
    fun ridge_versus_formula() {
        val dir = System.getenv("EXP1_DIR") ?: return
        val src = File(dir, "exp6_features.csv")
        check(src.exists()) { "EXP1_DIR set to $dir but exp6_features.csv is missing" }
        val d = load(src)
        val ceilingFile = File(dir, "exp6_features_ceiling.csv")

        val sb = StringBuilder("target,model,n,lambda,bias,mae,rmse,mape,icc\n")
        val ids = HashMap<String, Int>()
        fun pairsOf(pred: List<Double?>, gold: List<Double?>, pats: List<String>) =
            pred.indices.mapNotNull { i ->
                val p = pred[i]; val g = gold[i]
                if (p == null || g == null) null
                else PairSample(p, g, ids.getOrPut(pats[i]) { ids.size + 1 })
            }

        fun report(target: String, model: String, pairs: List<PairSample>, lambda: Double) {
            val s = ValidationStats.compute(pairs) ?: return
            sb.append(
                "$target,$model,${s.nPairs},$lambda,${s.bias},${s.mae},${s.rmse},"
                    + "${s.mape ?: ""},${s.icc ?: ""}\n"
            )
            println(
                "Exp6 $target/$model n=${s.nPairs} bias=${"%.1f".format(s.bias)} "
                    + "MAE=${"%.1f".format(s.mae)} ICC=${s.icc?.let { "%.3f".format(it) } ?: "n/a"}"
            )
        }

        val lambdas = listOf(0.1, 1.0, 3.0, 10.0, 30.0, 100.0, 300.0)

        for (target in listOf("max_hr", "max_load", "sixmwt")) {
            val goldAll = d.targets.getValue(target)
            val keep = goldAll.indices.filter { goldAll[it] != null }
            val x = keep.map { d.x[it] }
            val y = keep.map { goldAll[it]!! }
            val g = keep.map { d.patients[it] }

            // Pick lambda by LOSO MAE. Reported, because choosing it on the same
            // split that scores the model is mildly optimistic and should be visible.
            var best = Double.MAX_VALUE
            var bestLambda = lambdas.first()
            for (lam in lambdas) {
                val pr = losoWithImputation(x, y, g, lam)
                val ps = pairsOf(pr, y.map { it }, g)
                val s = ValidationStats.compute(ps) ?: continue
                if (s.mae < best) { best = s.mae; bestLambda = lam }
            }
            val pred = losoWithImputation(x, y, g, bestLambda)
            report(target, "ridge_loso", pairsOf(pred, y.map { it }, g), bestLambda)

            // Baselines for max HR: the formulae the app would otherwise use.
            if (target == "max_hr") {
                val ageIdx = d.featureNames.indexOf("age")
                val tanaka = keep.map { i -> d.x[i][ageIdx]?.let { 208.0 - 0.7 * it } }
                val classic = keep.map { i -> d.x[i][ageIdx]?.let { 220.0 - it } }
                report(target, "tanaka_208_0.7age", pairsOf(tanaka, y.map { it }, g), 0.0)
                report(target, "classic_220_age", pairsOf(classic, y.map { it }, g), 0.0)
                // Mean-only: the honest floor any model must beat.
                val meanOnly = keep.map { _ -> y.average() }
                report(target, "mean_only", pairsOf(meanOnly, y.map { it }, g), 0.0)
            } else {
                val meanOnly = keep.map { _ -> y.average() }
                report(target, "mean_only", pairsOf(meanOnly, y.map { it }, g), 0.0)
            }

            // Ceiling model: adds the force-plate features we cannot obtain in
            // deployment, to quantify what is lost by not having them.
            if (ceilingFile.exists()) {
                val dc = load(ceilingFile)
                val gc = dc.targets.getValue(target)
                val keepC = gc.indices.filter { gc[it] != null }
                val xc = keepC.map { dc.x[it] }
                val yc = keepC.map { gc[it]!! }
                val gg = keepC.map { dc.patients[it] }
                val predC = losoWithImputation(xc, yc, gg, bestLambda)
                report(target, "ridge_ceiling_forceplate", pairsOf(predC, yc.map { it }, gg), bestLambda)
            }
        }

        // Coefficients of the full-data max-HR fit, for interpretability (§8).
        val goldHr = d.targets.getValue("max_hr")
        val keepHr = goldHr.indices.filter { goldHr[it] != null }
        val (filled, _) = impute(d.x, keepHr)
        Ridge.fit(keepHr.map { filled[it] }, keepHr.map { goldHr[it]!! }, 10.0)?.let { m ->
            val co = StringBuilder("feature,standardised_coefficient\n")
            for ((i, c) in m.ranked()) co.append("${d.featureNames[i]},$c\n")
            File(dir, "exp6_coefficients.csv").writeText(co.toString())
        }
        File(dir, "exp6_results.csv").writeText(sb.toString())
    }
}
