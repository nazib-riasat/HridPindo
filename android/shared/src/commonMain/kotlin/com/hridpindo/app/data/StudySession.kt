package com.hridpindo.app.data

import kotlin.concurrent.Volatile

/**
 * Research study capture (RESEARCH_PROTOCOL.md §6/§8) — the phone records
 * camera-PPG + IMU/steps alongside the Polar H10's HR/RR on ONE phone-clock
 * timeline, phase-tagged (rest → 6MWT walk → recovery), and exports:
 *
 *   1. `<code>_<ts>_grid.csv` — the §8 one-row-per-second feature grid
 *      (hr_h10 label + phone features + covariate columns), the model's
 *      training table.
 *   2. `<code>_<ts>_ppg.csv`  — the RAW ~30 fps red-channel stream, so the
 *      offline pipeline can re-run the DSP baseline and engineer richer PPG
 *      features than the live ones (the RQ2 ablation needs this).
 *
 * De-identified by design: rows carry only the subject code; the code↔identity
 * key stays with the supervising researcher (protocol §8). Pure Kotlin — the
 * final file write is the platform side's job (Android: data/StudyFiles.kt;
 * iOS: its Files bridge), so the CSV format lives in ONE place for both apps.
 */
enum class StudyPhase { REST, WALK, RECOVERY, DONE }

/** Session covariates, entered at intake (§6 step 1). */
data class StudyMeta(
    val subjectCode: String,
    val cohort: String,          // "healthy" | "cardiac"
    val age: Int?,
    val sex: String?,            // "m" | "f" | "other"
    val fitzpatrick: String?,    // "I".."VI"
    val betaBlocker: Boolean,
    val restingHr: Int?,
    val deviceModel: String,
    val appVersion: String,
)

/** One raw PPG frame for the _ppg.csv stream. */
data class PpgRawRow(val tMs: Long, val red: Double, val phase: String)

class StudyGrid {

    class Row(val tSec: Long, val phase: String) {
        var hrH10: Int? = null
        val rrMs = mutableListOf<Double>()
        var ppgRedSum = 0.0
        var ppgRedN = 0
        var ppgBeats = 0
        var ppgBpmLive: Int? = null
        var accMagSum = 0.0
        var accMagN = 0
        var stepsCum: Int? = null
        var marker = false
    }

    /** Output row with the derived features resolved. */
    data class RowOut(
        val tMs: Long, val phase: String,
        val hrH10: Int?, val rrMs: List<Double>,
        val ppgBpmLive: Int?, val ppgRedMean: Double?, val ppgBeats: Int,
        val cadenceSpm: Double?, val motionMag: Double?, val stepsCum: Int?,
        val marker: Boolean,
    )

    // Feeders arrive on DIFFERENT threads (camera-analysis executor for PPG,
    // sensor callbacks for IMU/steps, a coroutine for H10, main for markers),
    // so every access to the row map goes through the lock. Snapshot sorts by
    // key (a TreeMap would keep order, but HashMap+sort is multiplatform).
    private val lock = HpLock()
    private val rows = HashMap<Long, Row>()

    @Volatile var phase: StudyPhase = StudyPhase.REST

    private fun row(tMs: Long): Row = rows.getOrPut(tMs / 1000) { Row(tMs / 1000, phase.name.lowercase()) }

    fun addH10(tMs: Long, hr: Int, rr: List<Double>): Unit = lock.withLock {
        val r = row(tMs)
        r.hrH10 = hr
        r.rrMs.addAll(rr)
    }

    fun addPpg(tMs: Long, red: Double, beat: Boolean, bpmLive: Int?): Unit = lock.withLock {
        val r = row(tMs)
        r.ppgRedSum += red
        r.ppgRedN++
        if (beat) r.ppgBeats++
        if (bpmLive != null) r.ppgBpmLive = bpmLive
    }

    fun addAccelMag(tMs: Long, mag: Double): Unit = lock.withLock {
        val r = row(tMs)
        r.accMagSum += mag
        r.accMagN++
    }

    fun addSteps(tMs: Long, cumulative: Int): Unit = lock.withLock {
        row(tMs).stepsCum = cumulative
    }

    fun mark(tMs: Long): Unit = lock.withLock {
        row(tMs).marker = true
    }

    val size: Int get() = lock.withLock { rows.size }

    /** Resolved rows in time order. Cadence = step delta over the nearest earlier
     *  row (≤ 6 s back) that carries a step count, scaled to steps/min. */
    fun snapshot(): List<RowOut> = lock.withLock {
        val list = rows.entries.sortedBy { it.key }.map { it.value }
        val out = ArrayList<RowOut>(list.size)
        for ((i, r) in list.withIndex()) {
            var cadence: Double? = null
            val cur = r.stepsCum
            if (cur != null) {
                for (j in i - 1 downTo 0) {
                    val prev = list[j]
                    val dt = r.tSec - prev.tSec
                    if (dt > 6) break
                    val ps = prev.stepsCum ?: continue
                    if (dt > 0) cadence = ((cur - ps).coerceAtLeast(0) * 60.0) / dt
                    break
                }
            }
            out.add(
                RowOut(
                    tMs = r.tSec * 1000,
                    phase = r.phase,
                    hrH10 = r.hrH10,
                    rrMs = r.rrMs,
                    ppgBpmLive = r.ppgBpmLive,
                    ppgRedMean = if (r.ppgRedN > 0) r.ppgRedSum / r.ppgRedN else null,
                    ppgBeats = r.ppgBeats,
                    cadenceSpm = cadence,
                    motionMag = if (r.accMagN > 0) r.accMagSum / r.accMagN else null,
                    stepsCum = r.stepsCum,
                    marker = r.marker,
                ),
            )
        }
        out
    }
}

object StudyCsv {

    private fun num(v: Double?): String = v?.let { fmtFixed(it, 3) } ?: ""

    /** `subject_<ts>` filename stem (platform code appends `_grid.csv` / `_ppg.csv`). */
    fun fileStem(meta: StudyMeta, timestamp: String): String {
        val safe = meta.subjectCode
            .map { if (it.isLetterOrDigit() || it == '_' || it == '-') it else '_' }
            .joinToString("")
            .ifBlank { "subject" }
        return "${safe}_$timestamp"
    }

    fun gridCsv(meta: StudyMeta, rows: List<StudyGrid.RowOut>): String = buildString {
        append("subject_code,cohort,phase,t_ms,hr_h10,rr_ms,ppg_bpm_live,ppg_red_mean,ppg_beats,")
        append("cadence_spm,motion_mag,steps_cum,marker,fitzpatrick,meds_betablocker,age,sex,resting_hr,device_model,app_version\n")
        for (r in rows) {
            append(meta.subjectCode).append(',').append(meta.cohort).append(',')
            append(r.phase).append(',').append(r.tMs).append(',')
            append(r.hrH10 ?: "").append(',')
            append('"').append(r.rrMs.joinToString(";") { fmtFixed(it, 1) }).append('"').append(',')
            append(r.ppgBpmLive ?: "").append(',')
            append(num(r.ppgRedMean)).append(',')
            append(r.ppgBeats).append(',')
            append(num(r.cadenceSpm)).append(',')
            append(num(r.motionMag)).append(',')
            append(r.stepsCum ?: "").append(',')
            append(if (r.marker) "1" else "0").append(',')
            append(meta.fitzpatrick ?: "").append(',')
            append(if (meta.betaBlocker) "1" else "0").append(',')
            append(meta.age ?: "").append(',')
            append(meta.sex ?: "").append(',')
            append(meta.restingHr ?: "").append(',')
            append('"').append(meta.deviceModel).append('"').append(',')
            append(meta.appVersion).append('\n')
        }
    }

    fun ppgCsv(meta: StudyMeta, rows: List<PpgRawRow>): String = buildString {
        append("subject_code,phase,t_ms,red\n")
        for (r in rows) {
            append(meta.subjectCode).append(',').append(r.phase).append(',')
            append(r.tMs).append(',').append(fmtFixed(r.red, 2)).append('\n')
        }
    }
}
