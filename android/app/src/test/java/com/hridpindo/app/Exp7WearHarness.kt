package com.hridpindo.app

import com.hridpindo.app.data.ble.ActivityCounts
import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.ble.RawChunkFormat
import com.hridpindo.app.data.ble.WearInsights
import org.junit.Test
import java.io.File

/**
 * TRAINING_PLAN §9 — Experiment 7, transfer to our own recording.
 *
 * Runs the **shipped** chunk decoder, activity-count accumulator and detector
 * over raw chunks pulled off the phone, so this is literally §9's "proof the same
 * code path runs on our own device data".
 *
 * It is **not a test set**: n = 1, no ground truth, and the wearer is not a
 * cardiac patient. No accuracy claim comes out of it. What it can catch is a
 * pipeline bug — a feature landing outside the cohort's range means something is
 * wrong with our code, not with the patient.
 *
 * The ACC path is the point: C35's fix is what turns these chunks into
 * `activityCounts`, and until this ran, that had only ever been exercised by
 * hand-built fixtures.
 *
 *     EXP7_DIR=<pulled session dir> EXP7_HR=<out/exp7_hr.csv> \
 *       ./gradlew :app:testDebugUnitTest --tests '*Exp7WearHarness*' --rerun-tasks
 */
class Exp7WearHarness {

    @Test
    fun run_the_shipped_pipeline_over_our_own_wear() {
        val dir = System.getenv("EXP7_DIR") ?: return
        val hrCsv = System.getenv("EXP7_HR") ?: return
        val session = File(dir)
        check(session.isDirectory) { "EXP7_DIR=$dir is not a directory" }

        // ── ACC chunks -> per-minute counts, via the shipped decoder + accumulator
        val manifest = File(session, "manifest.jsonl")
        check(manifest.exists()) { "no manifest.jsonl in $dir" }

        val acc = ActivityCounts.Accumulator()
        var accChunks = 0
        var accSamples = 0
        manifest.forEachLine { line ->
            if (!line.contains("\"channel\":\"acc\"")) return@forEachLine
            val path = Regex("\"storage_path\":\"([^\"]+)\"").find(line)?.groupValues?.get(1)
                ?: return@forEachLine
            val tStart = Regex("\"t_start_ns\":(\\d+)").find(line)?.groupValues?.get(1)?.toLong()
                ?: return@forEachLine
            val rate = Regex("\"sample_rate\":(\\d+)").find(line)?.groupValues?.get(1)?.toInt()
                ?: return@forEachLine
            val f = File(session, path)
            if (!f.exists()) return@forEachLine
            val bytes = f.readBytes()
            if (bytes.size <= RawChunkFormat.HEADER_BYTES) return@forEachLine
            val samples = RawChunkFormat.decodeAcc(
                bytes, RawChunkFormat.HEADER_BYTES, bytes.size - RawChunkFormat.HEADER_BYTES,
            )
            acc.add(samples, tStart / 1_000_000L, rate)
            accChunks++
            accSamples += samples.size
        }
        val counts = acc.snapshot()
        println("Exp7 ACC: $accChunks chunks, $accSamples samples -> ${counts.size} minutes with counts")

        // ── HR minutes from the Python ECG pass
        val hrByMinute = LinkedHashMap<Long, MinuteRollup>()
        File(hrCsv).forEachLine { line ->
            if (line.startsWith("minute_start_ms")) return@forEachLine
            val p = line.split(",")
            if (p.size < 6) return@forEachLine
            val k = p[0].toLongOrNull() ?: return@forEachLine
            hrByMinute[k] = MinuteRollup(
                minuteStartMs = k,
                hrMin = p[1].toIntOrNull(),
                hrMean = p[2].toDoubleOrNull(),
                hrMax = p[3].toIntOrNull(),
                beatCount = p[4].toIntOrNull() ?: 0,
                rmssdMs = null,
                artefactPct = 0.0,
                quality = p[5].toDoubleOrNull() ?: 0.0,
            )
        }

        // ── the join C35 exists to make possible
        val rollups = ActivityCounts.attach(hrByMinute.values.toList(), counts)
        val withCounts = rollups.count { it.activityCounts != null }
        println("Exp7 rollups: ${rollups.size} minutes, $withCounts with activityCounts")

        val rest = WearInsights.restingHr(rollups)
        val bouts = WearInsights.bouts(rollups, rest?.bpm)
        var recoveries = 0
        val sb = StringBuilder("start_min,end_min,minutes,mean_hr,peak_hr,mean_activity,recovery_drop\n")
        for (b in bouts) {
            val r = WearInsights.recovery(rollups, b)
            if (r != null) recoveries++
            sb.append(
                "${b.startMs / HrRollup.MINUTE_MS},${b.endMs / HrRollup.MINUTE_MS},${b.minutes},"
                    + "${b.meanHr ?: ""},${b.peakHr ?: ""},${b.meanActivity ?: ""},"
                    + "${r?.dropBpm ?: ""}\n"
            )
        }

        val summary = StringBuilder()
        summary.append("metric,value\n")
        summary.append("insights_version,${WearInsights.INSIGHTS_VERSION}\n")
        summary.append("minutes,${rollups.size}\n")
        summary.append("minutes_with_activity_counts,$withCounts\n")
        summary.append("activity_min,${counts.values.minOrNull() ?: ""}\n")
        summary.append("activity_median,${counts.values.sorted().let { if (it.isEmpty()) "" else it[it.size / 2] }}\n")
        summary.append("activity_max,${counts.values.maxOrNull() ?: ""}\n")
        summary.append("resting_hr,${rest?.bpm ?: ""}\n")
        summary.append("stillness_used,${rest?.stillnessUsed ?: ""}\n")
        summary.append("bouts,${bouts.size}\n")
        summary.append("recoveries,$recoveries\n")
        summary.append("rule,\"${bouts.firstOrNull()?.rule ?: rest?.rule ?: ""}\"\n")

        val out = File(System.getenv("EXP1_DIR") ?: dir)
        File(out, "exp7_bouts.csv").writeText(sb.toString())
        File(out, "exp7_summary.csv").writeText(summary.toString())
        println("Exp7: resting=${rest?.bpm} stillnessUsed=${rest?.stillnessUsed} "
            + "bouts=${bouts.size} recoveries=$recoveries")
    }
}
