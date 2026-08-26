package com.hridpindo.app.data.ble

import com.hridpindo.app.data.Tuning
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Block 3 stage 3.3 — **R-R / HRV feature extraction**.
 *
 * Everything here is arithmetic over beat-to-beat intervals the strap already
 * gives us (GATT 0x2A37, 1/1024 s, ECG-derived on the H10), so it works in every
 * tier of BLOCK3_CONTINUOUS §3 — including a phoneless wear that yields only a
 * tachogram. Pure Kotlin: no Bluetooth, no platform APIs, unit-tested on the JVM
 * and portable to iOS unchanged.
 *
 * ### ⚠️ Claims discipline (BLOCK3_CONTINUOUS §6)
 * This file **describes** a signal. It does not interpret one. There is no rhythm
 * classification here and none may be added downstream: no "AF", no "arrhythmia",
 * no "abnormal". Irregular intervals are published as **counts, with the rule that
 * produced them attached** ([RrIrregularity]) — never as a finding.
 *
 * ### Why artefact correction comes first, always
 * RMSSD is a root-mean-square of *successive differences*, so a single misdetected
 * beat can multiply it several-fold. An HRV number quoted without its artefact rate
 * is uninterpretable, which is why every metric here carries `artefactPct` and why
 * [Hrv.fromRaw] will not let a caller skip the cleaning step.
 *
 * Nomenclature follows the Task Force of the ESC/NASPE (1996): SDNN, RMSSD, pNN50,
 * plus the Poincaré descriptors SD1/SD2 that BLOCK3_CONTINUOUS §5.5 wants on the
 * doctor-facing view.
 */

/**
 * Bumped whenever any formula in this file changes. Every derived row persists it
 * (BLOCK3_CONTINUOUS §3.5) so a re-run over the six-month archive can never
 * silently mix v1 and v2 outputs, and a doctor reading an old report can see which
 * version produced it.
 */
const val HRV_ANALYSIS_VERSION = 1

// ─────────────────────────────────────────────────────────────────────────────
// Artefact correction
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Ectopic / missed-beat correction over an R-R series.
 *
 * Three passes, in this order, because each subsumes the next:
 *  1. **Implausible** — outside [Tuning.RR_PLAUSIBLE_MIN_MS]…[Tuning.RR_PLAUSIBLE_MAX_MS]
 *     (≈200…30 bpm). Dropped: the strap cannot have measured a real beat there.
 *  2. **Missed beat** — ~k× the local median (k ≤ [Tuning.RR_MAX_SPLIT]) means one
 *     detection covered k beats; split into k equal intervals rather than counted
 *     as one enormous gap that would inflate SDNN.
 *  3. **Ectopic / misdetection** — more than [Tuning.RR_RELATIVE_LIMIT] from the
 *     local median; replaced by that median.
 *
 * The reference is a **rolling median of recent accepted intervals**, not a fixed
 * bound, so a regular 150 bpm exercise series and a regular 50 bpm resting series
 * are both clean — a fixed threshold would flag every exercise session as artefact.
 */
object RrArtefact {

    data class Result(
        /** The corrected series HRV must be computed on. */
        val rrMs: List<Double>,
        val inputCount: Int,
        /** Implausible intervals, dropped entirely. */
        val rejectedCount: Int,
        /** Intervals replaced by the local median. */
        val interpolatedCount: Int,
        /** Detections that covered more than one beat and were split. */
        val splitCount: Int,
    ) {
        val correctedCount: Int get() = rejectedCount + interpolatedCount + splitCount

        /** % of *input* beats this pass had to touch. Publish it with every metric. */
        val artefactPct: Double
            get() = if (inputCount == 0) 0.0 else 100.0 * correctedCount / inputCount
    }

    fun clean(raw: List<Double>): Result {
        val out = ArrayList<Double>(raw.size)
        val recent = ArrayList<Double>(Tuning.RR_MEDIAN_WINDOW)
        var rejected = 0
        var interpolated = 0
        var split = 0

        fun accept(rr: Double) {
            out.add(rr)
            recent.add(rr)
            if (recent.size > Tuning.RR_MEDIAN_WINDOW) recent.removeAt(0)
        }

        for (rr in raw) {
            if (rr.isNaN() || rr.isInfinite() ||
                rr < Tuning.RR_PLAUSIBLE_MIN_MS || rr > Tuning.RR_PLAUSIBLE_MAX_MS
            ) {
                rejected++
                continue
            }
            val ref = median(recent)
            if (ref == null) {           // first plausible interval seeds the reference
                accept(rr)
                continue
            }
            val ratio = rr / ref
            val k = ratio.roundToInt()
            if (k in 2..Tuning.RR_MAX_SPLIT && abs(ratio - k) <= Tuning.RR_SPLIT_TOLERANCE) {
                val piece = rr / k
                repeat(k) { accept(piece) }
                split++
                continue
            }
            if (abs(rr - ref) / ref > Tuning.RR_RELATIVE_LIMIT) {
                accept(ref)
                interpolated++
                continue
            }
            accept(rr)
        }
        return Result(out, raw.size, rejected, interpolated, split)
    }

    private fun median(v: List<Double>): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2.0
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Time-domain + Poincaré HRV
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Task Force (ESC/NASPE 1996) time-domain HRV plus the Poincaré descriptors.
 * [windowSec] and [artefactPct] are part of the result, not optional extras —
 * BLOCK3_CONTINUOUS §5.5 requires both to be displayed with any HRV number.
 */
data class HrvMetrics(
    val beatCount: Int,
    /** Analysis window = the summed duration of the intervals actually used. */
    val windowSec: Double,
    val meanRrMs: Double,
    val meanHr: Double,
    /** From the LONGEST interval — the slowest instantaneous rate in the window. */
    val minHr: Int,
    /** From the shortest interval. */
    val maxHr: Int,
    val sdnnMs: Double,
    val rmssdMs: Double,
    val pnn50Pct: Double,
    val sd1Ms: Double,
    val sd2Ms: Double,
    val artefactPct: Double,
    val analysisVersion: Int = HRV_ANALYSIS_VERSION,
)

object Hrv {

    /**
     * The normal entry point: clean, then measure, so HRV can never be computed
     * on an uncorrected series by accident. Returns null when too few beats
     * survive ([Tuning.HRV_MIN_BEATS]) — a null is honest; a number from three
     * beats is not.
     */
    fun fromRaw(rawRrMs: List<Double>): HrvMetrics? {
        val cleaned = RrArtefact.clean(rawRrMs)
        return fromCorrected(cleaned.rrMs, cleaned.artefactPct)
    }

    /** For callers that already cleaned (e.g. the per-minute rollup pass). */
    fun fromCorrected(rrMs: List<Double>, artefactPct: Double): HrvMetrics? {
        if (rrMs.size < Tuning.HRV_MIN_BEATS) return null
        val n = rrMs.size
        val mean = rrMs.average()

        // SDNN — sample SD (n−1), matching ValidationStats' convention.
        val sdnn = sqrt(rrMs.sumOf { (it - mean) * (it - mean) } / (n - 1))

        // RMSSD / pNN50 over successive differences.
        val diffs = rrMs.zipWithNext { a, b -> b - a }
        val rmssd = sqrt(diffs.sumOf { it * it } / diffs.size)
        // The 50 ms in pNN50 is part of the metric's DEFINITION (Task Force 1996),
        // not a clinical cut-point — nothing is judged against it.
        val pnn50 = 100.0 * diffs.count { abs(it) > 50.0 } / diffs.size

        // Poincaré: SD1 is the short-axis (beat-to-beat) scatter, SD2 the long axis.
        val sd1 = rmssd / sqrt(2.0)
        val sd2 = sqrt(maxOf(0.0, 2.0 * sdnn * sdnn - sd1 * sd1))

        return HrvMetrics(
            beatCount = n,
            windowSec = rrMs.sum() / 1000.0,
            meanRrMs = mean,
            meanHr = 60_000.0 / mean,
            minHr = (60_000.0 / (rrMs.max())).roundToInt(),
            maxHr = (60_000.0 / (rrMs.min())).roundToInt(),
            sdnnMs = sdnn,
            rmssdMs = rmssd,
            pnn50Pct = pnn50,
            sd1Ms = sd1,
            sd2Ms = sd2,
            artefactPct = artefactPct,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Irregular-interval counts — COUNTS ONLY (BLOCK3_CONTINUOUS §4/§6)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * How many successive intervals differ by more than the relative limit.
 *
 * This is deliberately a **count with its rule attached**, never a label. The rule
 * text travels with the number so every surface can print "N intervals flagged by
 * <rule>" — which is what §6 permits — and so no caller can present the count as
 * a rhythm finding without also showing what produced it.
 */
object RrIrregularity {

    val RULE: String =
        "successive R-R intervals differing by more than " +
            "${(Tuning.RR_RELATIVE_LIMIT * 100).roundToInt()}% of the preceding interval"

    data class Counts(
        val rule: String,
        val irregularPairs: Int,
        val totalPairs: Int,
    ) {
        val pct: Double get() = if (totalPairs == 0) 0.0 else 100.0 * irregularPairs / totalPairs
    }

    /** Run on the CORRECTED series — otherwise this counts artefacts, not intervals. */
    fun count(correctedRrMs: List<Double>): Counts {
        if (correctedRrMs.size < 2) return Counts(RULE, 0, 0)
        var irregular = 0
        for (i in 1 until correctedRrMs.size) {
            val prev = correctedRrMs[i - 1]
            if (prev <= 0.0) continue
            if (abs(correctedRrMs[i] - prev) / prev > Tuning.RR_RELATIVE_LIMIT) irregular++
        }
        return Counts(RULE, irregular, correctedRrMs.size - 1)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Per-minute rollups (the storage mode an 18-hour wear needs)
// ─────────────────────────────────────────────────────────────────────────────

/** One heart-rate notification: phone clock, HR, and any R-R intervals it carried. */
data class HrTick(val tMs: Long, val hr: Int, val rrMs: List<Double> = emptyList())

/**
 * One row of `hr_minute_rollups` (BLOCK3_CONTINUOUS §7.7.3). 60× fewer rows than
 * row-per-second, which is what makes an 18-hour wear (64 800 samples) storable —
 * §2's row-per-sample prohibition applies to `hr_samples` at this scale too.
 *
 * [activityCounts] is filled at capture time by `PmdCapture` via [ActivityCounts]
 * (mean |‖a‖ − 1g| per minute). It was **not**, for the whole of stage 3.2 and
 * beyond: this comment used to promise that stage 3.2 would fill it, nothing did,
 * and the field arrived null on every row — so `WearInsights.quietLevel()` was
 * null in every wear, bout detection silently ran on heart rate alone, and
 * automatic heart-rate recovery was unreachable code (defect C35, fixed
 * 2026-08-11). **null still means "no usable accelerometer" and is deliberately
 * distinct from 0.0, which means measured and still.**
 *
 * [posture] is still unfilled and genuinely null.
 */
data class MinuteRollup(
    val minuteStartMs: Long,
    val hrMin: Int?,
    val hrMean: Double?,
    val hrMax: Int?,
    val beatCount: Int,
    val rmssdMs: Double?,
    val artefactPct: Double,
    /** 0..1 — how much of the minute is actually accounted for by data. */
    val quality: Double,
    val activityCounts: Double? = null,
    val posture: String? = null,
    val analysisVersion: Int = HRV_ANALYSIS_VERSION,
)

object HrRollup {

    const val MINUTE_MS = 60_000L

    /**
     * Buckets ticks into wall-clock minutes and summarises each.
     *
     * `quality` is the fraction of the minute we can account for: from the summed
     * accepted R-R when the strap reports intervals, otherwise from the sample
     * count against the ~1 Hz notification rate. Either way it answers "how much
     * of this minute is real data", which is what a reader needs in order to
     * discount a sparse minute.
     */
    fun perMinute(ticks: List<HrTick>): List<MinuteRollup> {
        if (ticks.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<Long, MutableList<HrTick>>()
        for (t in ticks.sortedBy { it.tMs }) {
            buckets.getOrPut(t.tMs / MINUTE_MS * MINUTE_MS) { mutableListOf() }.add(t)
        }
        return buckets.map { (minuteStart, group) ->
            val hrs = group.map { it.hr }.filter { it > 0 }
            val cleaned = RrArtefact.clean(group.flatMap { it.rrMs })
            val rmssd = Hrv.fromCorrected(cleaned.rrMs, cleaned.artefactPct)?.rmssdMs
            val coveredMs = cleaned.rrMs.sum()
            val quality = if (cleaned.rrMs.isNotEmpty()) {
                minOf(1.0, coveredMs / MINUTE_MS.toDouble())
            } else {
                minOf(1.0, hrs.size / 60.0)
            }
            MinuteRollup(
                minuteStartMs = minuteStart,
                hrMin = hrs.minOrNull(),
                hrMean = if (hrs.isEmpty()) null else hrs.average(),
                hrMax = hrs.maxOrNull(),
                beatCount = cleaned.rrMs.size,
                rmssdMs = rmssd,
                artefactPct = cleaned.artefactPct,
                quality = quality,
            )
        }
    }

    /**
     * Lowest sustained heart rate in the wear — the per-wear input to the
     * resting-HR trend (§4). Defined as the smallest mean over [windowMin]
     * *contiguous* minutes; a gap breaks the window rather than being bridged,
     * so a sleep gap can never masquerade as a low resting rate.
     */
    fun lowestSustainedHr(
        rollups: List<MinuteRollup>,
        windowMin: Int = Tuning.RESTING_HR_WINDOW_MIN,
    ): Double? {
        if (windowMin <= 0 || rollups.size < windowMin) return null
        val sorted = rollups.sortedBy { it.minuteStartMs }
        var best: Double? = null
        for (start in 0..sorted.size - windowMin) {
            val window = sorted.subList(start, start + windowMin)
            val contiguous = window.zipWithNext().all {
                it.second.minuteStartMs - it.first.minuteStartMs == MINUTE_MS
            }
            if (!contiguous) continue
            val means = window.mapNotNull { it.hrMean }
            if (means.size < windowMin) continue
            val m = means.average()
            if (best == null || m < best) best = m
        }
        return best
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Nocturnal vs daytime
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The nocturnal/daytime split (§4). The window is stated in the result because a
 * reader cannot judge "nocturnal HR 52" without knowing which hours produced it —
 * and because the window is a **reporting convention**, adjustable, not a clinical
 * judgement about the patient.
 */
data class DiurnalHr(
    val nightMeanHr: Double?,
    val nightMinHr: Int?,
    val nightSamples: Int,
    val dayMeanHr: Double?,
    val dayMinHr: Int?,
    val daySamples: Int,
    val nightStartHour: Int,
    val nightEndHour: Int,
    val utcOffsetMinutes: Int,
    val analysisVersion: Int = HRV_ANALYSIS_VERSION,
)

object Diurnal {

    /**
     * Local hour (0–23) for an instant, given the wearer's UTC offset in minutes.
     *
     * Passed in rather than read from a platform clock so this stays pure and
     * testable, and so a wear can be re-analysed later in the offset it was
     * *recorded* in — the shared module deliberately has no datetime dependency
     * (see `Platform`). Bangladesh is UTC+6 with no DST; the parameter keeps
     * anywhere else correct too.
     */
    fun localHourOfDay(epochMs: Long, utcOffsetMinutes: Int): Int {
        val local = epochMs + utcOffsetMinutes * 60_000L
        var h = ((local / 3_600_000L) % 24).toInt()
        if (h < 0) h += 24
        return h
    }

    /** [startHour, endHour) with wrap-around, so 22→6 works as well as 0→6. */
    fun isNight(hour: Int, startHour: Int, endHour: Int): Boolean =
        if (startHour <= endHour) hour >= startHour && hour < endHour
        else hour >= startHour || hour < endHour

    fun split(
        ticks: List<HrTick>,
        utcOffsetMinutes: Int,
        nightStartHour: Int = Tuning.NIGHT_START_HOUR,
        nightEndHour: Int = Tuning.NIGHT_END_HOUR,
    ): DiurnalHr {
        val night = ArrayList<Int>()
        val day = ArrayList<Int>()
        for (t in ticks) {
            if (t.hr <= 0) continue
            val h = localHourOfDay(t.tMs, utcOffsetMinutes)
            if (isNight(h, nightStartHour, nightEndHour)) night.add(t.hr) else day.add(t.hr)
        }
        return DiurnalHr(
            nightMeanHr = if (night.isEmpty()) null else night.average(),
            nightMinHr = night.minOrNull(),
            nightSamples = night.size,
            dayMeanHr = if (day.isEmpty()) null else day.average(),
            dayMinHr = day.minOrNull(),
            daySamples = day.size,
            nightStartHour = nightStartHour,
            nightEndHour = nightEndHour,
            utcOffsetMinutes = utcOffsetMinutes,
        )
    }
}
