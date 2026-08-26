package com.hridpindo.app

import com.hridpindo.app.data.ble.Hrv
import com.hridpindo.app.data.ble.RrArtefact
import org.junit.Test
import java.io.File

/**
 * TRAINING_PLAN §6 method 6 — feed the R-R series through the **shipped**
 * [RrArtefact] and [Hrv] and compare against the published method.
 *
 * Two questions:
 *   1. Does our artefact correction touch a similar fraction of beats as
 *      Lipponen & Tarvainen on identical input?
 *   2. Do the HRV values agree when each method corrects the same raw series?
 *
 * Answering these on real ECG is the only external check available on our HRV
 * chain; every other test of it is our own arithmetic against our own fixtures.
 *
 * Inert without EXP1_DIR.
 */
class Exp4HrvHarness {

    @Test
    fun compare_our_correction_and_hrv_against_the_published_method() {
        val dir = System.getenv("EXP1_DIR") ?: return
        val src = File(dir, "exp4_rr_rest.csv")
        check(src.exists()) { "EXP1_DIR set to $dir but ${src.name} is missing — run exp4_export_rr.py" }

        data class Row(val raw: List<Double>, val lt: List<Double>, val ltPct: Double)

        val bySession = LinkedHashMap<String, MutableMap<String, Pair<Double, List<Double>>>>()
        src.forEachLine { line ->
            if (line.startsWith("session")) return@forEachLine
            val p = line.split(",")
            if (p.size < 4) return@forEachLine
            val series = p[3].trim().split(" ").mapNotNull { it.toDoubleOrNull() }
            if (series.isEmpty()) return@forEachLine
            bySession.getOrPut(p[0]) { mutableMapOf() }[p[1]] =
                (p[2].toDoubleOrNull() ?: 0.0) to series
        }

        val out = StringBuilder(
            "session,n_raw,ours_artefact_pct,lt_artefact_pct,"
                + "ours_rmssd,lt_rmssd,ours_sdnn,lt_sdnn,ours_meanhr,lt_meanhr\n"
        )
        var n = 0
        for ((sid, kinds) in bySession) {
            val raw = kinds["raw"] ?: continue
            val lt = kinds["lt_corrected"] ?: continue

            // Ours: raw series through the shipped cleaner, then HRV.
            val cleaned = RrArtefact.clean(raw.second)
            val ours = Hrv.fromCorrected(cleaned.rrMs, cleaned.artefactPct) ?: continue
            // Theirs: already corrected, so HRV only — same Hrv implementation, so
            // any difference is attributable to the correction, not the metrics.
            val theirs = Hrv.fromCorrected(lt.second, lt.first) ?: continue

            out.append(
                "$sid,${raw.second.size},${cleaned.artefactPct},${lt.first},"
                    + "${ours.rmssdMs},${theirs.rmssdMs},${ours.sdnnMs},${theirs.sdnnMs},"
                    + "${ours.meanHr},${theirs.meanHr}\n"
            )
            n++
        }
        File(dir, "exp4_hrv_compare.csv").writeText(out.toString())
        println("Exp4 HRV harness: $n rest windows -> $dir/exp4_hrv_compare.csv")
    }
}
