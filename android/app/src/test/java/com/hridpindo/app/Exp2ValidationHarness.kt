package com.hridpindo.app

import com.hridpindo.app.data.PairSample
import com.hridpindo.app.data.ValidationStats
import org.junit.Test
import java.io.File

/**
 * TRAINING_PLAN §4 — Experiment 2 agreement statistics.
 *
 * Runs the shipped [ValidationStats] over the walk-test pairs, i.e. **the
 * validation harness evaluating exactly what it was built to evaluate**, against
 * real clinical ground truth instead of a prospective study we do not have time
 * to run. Bland–Altman bias and limits of agreement, ICC(2,1), MAE, RMSE and
 * MAPE all come from the production implementation rather than a second one
 * written for the paper.
 *
 * Inert without EXP1_DIR (same env-var convention and reasoning as
 * [Exp1WearInsightsHarness]).
 */
class Exp2ValidationHarness {

    @Test
    fun agreement_stats_for_the_walk_test() {
        val dir = System.getenv("EXP1_DIR") ?: return
        // Any experiment that writes metric,session,patient,phone,gold pairs is
        // scored here, so every experiment is judged on one implementation of
        // agreement rather than each rolling its own.
        val sources = File(dir).listFiles { f: File ->
            f.name.startsWith("exp") && f.name.endsWith("_pairs.csv")
        }?.sortedBy { it.name }.orEmpty()
        check(sources.isNotEmpty()) { "no exp*_pairs.csv in $dir — run the experiment scripts first" }

        // subjectId must be the PATIENT, not the session: a patient contributes up
        // to three sessions and ValidationStats counts distinct subjects.
        val ids = HashMap<String, Int>()
        val byMetric = LinkedHashMap<String, MutableList<PairSample>>()

        for (src in sources) {
            src.forEachLine { line ->
                if (line.startsWith("metric")) return@forEachLine
                val p = line.split(",")
                if (p.size < 5) return@forEachLine
                val phone = p[3].toDoubleOrNull() ?: return@forEachLine
                val gold = p[4].toDoubleOrNull() ?: return@forEachLine
                val sid = ids.getOrPut(p[2]) { ids.size + 1 }
                byMetric.getOrPut(p[0]) { mutableListOf() } += PairSample(phone, gold, sid)
            }
        }
        check(byMetric.isNotEmpty()) { "no pairs parsed from ${sources.size} file(s)" }

        val sb = StringBuilder(
            "metric,n_pairs,n_subjects,bias,sd_diff,loa_low,loa_high,mae,rmse,mape,icc,mean_phone,mean_gold\n"
        )
        for ((metric, pairs) in byMetric) {
            val s = ValidationStats.compute(pairs) ?: continue
            sb.append(
                "$metric,${s.nPairs},${s.nSubjects},${s.bias},${s.sdDiff},${s.loaLow},"
                    + "${s.loaHigh},${s.mae},${s.rmse},${s.mape ?: ""},${s.icc ?: ""},"
                    + "${s.meanPhone},${s.meanGold}\n"
            )
            println(
                "Exp2 $metric: n=${s.nPairs} subj=${s.nSubjects} bias=${"%.1f".format(s.bias)} "
                    + "LoA=[${"%.1f".format(s.loaLow)}, ${"%.1f".format(s.loaHigh)}] "
                    + "MAE=${"%.1f".format(s.mae)} ICC=${s.icc?.let { "%.3f".format(it) } ?: "n/a"}"
            )
        }
        File(dir, "agreement.csv").writeText(sb.toString())
    }
}
