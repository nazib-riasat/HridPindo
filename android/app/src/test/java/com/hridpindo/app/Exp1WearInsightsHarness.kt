package com.hridpindo.app

import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.ble.WearInsights
import org.junit.Test
import java.io.File

/**
 * TRAINING_PLAN §3.2(a) — re-score the shipped detector, unchanged, over 98 real
 * patient recordings (PhysioNet `wearable-exercise-frailty`).
 *
 * This is a **harness, not a unit test**. It asserts nothing about the detector;
 * it runs [WearInsights] exactly as shipped and writes what it found, so the
 * scoring in `exp1_score.py` compares against real Kotlin behaviour rather than
 * against a Python re-implementation of it. Given that three separate
 * re-implementations of an R-peak detector each produced plausible wrong output
 * during this work, a port of the detector under test was not worth the risk.
 *
 * It is inert unless pointed at data, so the normal suite is unaffected:
 *
 *     EXP1_DIR=/path/to/frailty_analysis/out ./gradlew :app:testDebugUnitTest \
 *         --tests '*Exp1WearInsightsHarness*' --rerun-tasks
 *
 * An environment variable rather than `-D`: Gradle forks a test JVM, so a `-D`
 * on the command line reaches Gradle and not the test, and the harness then does
 * nothing while the build still reports BUILD SUCCESSFUL. The environment is
 * inherited by the fork, so this fails loudly instead of quietly.
 *
 * Both configurations are run per session:
 *   - **shipped**  - `activityCounts = null`, which is what production actually
 *     produces (`HrRollup.perMinute` never sets it, see exp1_findings.md)
 *   - **designed** - `activityCounts` populated, the both-signals path the code
 *     was written for and that its tests exercise
 */
class Exp1WearInsightsHarness {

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
    fun rescore_shipped_detector_over_real_wears() {
        val dir = System.getenv("EXP1_DIR") ?: return
        val rollupDir = File(dir, "rollups")
        // Pointed at data but unable to read it is a failure, not a no-op: the
        // first run of this harness "passed" while writing nothing at all.
        check(rollupDir.isDirectory) { "EXP1_DIR set to $dir but $rollupDir is not a directory" }

        val files = rollupDir.listFiles { f: File -> f.name.endsWith(".csv") }
            ?.sortedBy { it.name }
        check(!files.isNullOrEmpty()) { "no rollup CSVs in $rollupDir" }

        val bouts = StringBuilder("session,config,start_min,end_min,minutes,mean_hr,peak_hr,mean_activity\n")
        val meta = StringBuilder("session,config,n_minutes,resting_hr,stillness_used,n_bouts,n_recovery,rule\n")

        for (f in files) {
            val sid = f.name.removeSuffix(".csv")
            val full = parse(f)
            val configs = listOf(
                "shipped" to full.map { it.copy(activityCounts = null) },
                "designed" to full,
            )
            for ((name, rollups) in configs) {
                val rest = WearInsights.restingHr(rollups)
                val bs = WearInsights.bouts(rollups, rest?.bpm)
                var nRec = 0
                for (b in bs) {
                    if (WearInsights.recovery(rollups, b) != null) nRec++
                    bouts.append(
                        "$sid,$name,${b.startMs / HrRollup.MINUTE_MS},"
                            + "${b.endMs / HrRollup.MINUTE_MS},${b.minutes},"
                            + "${b.meanHr ?: ""},${b.peakHr ?: ""},${b.meanActivity ?: ""}\n"
                    )
                }
                meta.append(
                    "$sid,$name,${rollups.size},${rest?.bpm ?: ""},"
                        + "${rest?.stillnessUsed ?: ""},${bs.size},$nRec,"
                        + "\"${bs.firstOrNull()?.rule ?: rest?.rule ?: ""}\"\n"
                )
            }
        }

        File(dir, "bouts.csv").writeText(bouts.toString())
        File(dir, "bouts_meta.csv").writeText(meta.toString())
        println("Exp1 harness: ${files.size} sessions -> $dir/bouts.csv")
    }
}
