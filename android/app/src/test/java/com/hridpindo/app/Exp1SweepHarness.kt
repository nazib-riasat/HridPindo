package com.hridpindo.app

import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.ble.WearInsights
import org.junit.Test
import java.io.File

/**
 * TRAINING_PLAN §3.2(b) — sweep the four detection constants.
 *
 * Runs the **real** [WearInsights.bouts] across a grid, using its new parameter
 * defaults so the swept code is literally the shipped code. Emits every bout for
 * every combination; scoring stays in `exp1_score_sweep.py` so there is exactly
 * one implementation of "did this bout match a real test".
 *
 *     EXP1_DIR=<repo>/frailty_analysis/out ./gradlew :app:testDebugUnitTest \
 *         --tests '*Exp1SweepHarness*' --rerun-tasks
 *
 * Inert without EXP1_DIR (see [Exp1WearInsightsHarness] for why an env var and
 * not a `-D` system property).
 */
class Exp1SweepHarness {

    private fun parse(f: File): List<MinuteRollup> {
        val out = ArrayList<MinuteRollup>()
        f.forEachLine { line ->
            if (line.startsWith("minute_start_ms")) return@forEachLine
            val p = line.split(",")
            if (p.size < 7) return@forEachLine
            out += MinuteRollup(
                minuteStartMs = p[0].toLong(),
                hrMin = p[1].toIntOrNull(),
                hrMean = p[2].toDoubleOrNull(),
                hrMax = p[3].toIntOrNull(),
                beatCount = p[4].toIntOrNull() ?: 0,
                rmssdMs = null,
                artefactPct = 0.0,
                quality = p[5].toDoubleOrNull() ?: 0.0,
                activityCounts = p[6].toDoubleOrNull(),
            )
        }
        return out
    }

    @Test
    fun sweep_detection_constants() {
        val dir = System.getenv("EXP1_DIR") ?: return
        val rollupDir = File(dir, "rollups")
        check(rollupDir.isDirectory) { "EXP1_DIR set to $dir but $rollupDir is not a directory" }
        val files = rollupDir.listFiles { f: File -> f.name.endsWith(".csv") }?.sortedBy { it.name }
        check(!files.isNullOrEmpty()) { "no rollup CSVs in $rollupDir" }

        // Loaded once; the grid is CPU on in-memory data, not I/O.
        val wears = files.map { it.name.removeSuffix(".csv") to parse(it) }

        val minMinutes = listOf(1, 2, 3, 4, 5, 6, 8, 10)
        val hrRise = listOf(4.0, 6.0, 8.0, 10.0, 12.0, 15.0, 20.0, 25.0, 30.0)
        val gaps = listOf(1, 2, 3)
        val quantiles = listOf(0.10, 0.25, 0.50)

        val combos = StringBuilder("combo,config,min_minutes,hr_rise,gap,still_quantile\n")
        val bouts = StringBuilder("combo,session,start_min,end_min,minutes\n")
        var id = 0

        for (cfg in listOf("shipped", "designed")) {
            // With activityCounts null the quantile cannot matter, so sweeping it
            // in the shipped config would just duplicate every row.
            val qs = if (cfg == "shipped") listOf(0.25) else quantiles
            for (mm in minMinutes) for (hr in hrRise) for (g in gaps) for (q in qs) {
                combos.append("$id,$cfg,$mm,$hr,$g,$q\n")
                for ((sid, full) in wears) {
                    val rollups =
                        if (cfg == "shipped") full.map { it.copy(activityCounts = null) } else full
                    val rest = WearInsights.restingHr(rollups)?.bpm
                    val bs = WearInsights.bouts(
                        rollups,
                        restingHr = rest,
                        minMinutes = mm,
                        hrRiseBpm = hr,
                        gapMinutes = g,
                        stillQuantile = q,
                    )
                    for (b in bs) {
                        bouts.append(
                            "$id,$sid,${b.startMs / HrRollup.MINUTE_MS},"
                                + "${b.endMs / HrRollup.MINUTE_MS},${b.minutes}\n"
                        )
                    }
                }
                id++
            }
        }

        File(dir, "sweep_combos.csv").writeText(combos.toString())
        File(dir, "sweep_bouts.csv").writeText(bouts.toString())
        println("Exp1 sweep: $id combinations over ${wears.size} wears -> $dir/sweep_bouts.csv")
    }
}
