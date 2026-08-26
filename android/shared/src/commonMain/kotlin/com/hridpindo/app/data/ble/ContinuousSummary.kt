package com.hridpindo.app.data.ble

import com.hridpindo.app.data.Tuning

/**
 * Block 3 stage 3.4 — turns a continuous wear's heart-rate stream into the rows
 * that actually go to the server.
 *
 * ### Why a continuous wear is summarised instead of uploaded sample-by-sample
 * `hr_samples` is row-per-second. That was right for a 30-minute exercise
 * session and it is wrong at 18 hours: **64 800 rows per wear, ~1.4 GB per
 * patient over six months** — past the free tier on the first patient
 * (BLOCK3_CONTINUOUS §3.5). Per-minute rollups are 1 080 rows for the same wear,
 * 60× fewer, and lose nothing a doctor reads: the beat-to-beat series still
 * exists, it is just stored as a blob rather than as rows.
 *
 * The exercise path is untouched. This is a *second* mode, not a replacement —
 * the sequencing rule for this phase is that no Block 1/2 feature regresses.
 *
 * Pure: takes ticks, returns rows. The database layer does the writing, so the
 * arithmetic that a clinician will read is unit-testable without a network.
 */
object ContinuousSummary {

    /** One `hr_minute_rollups` row. */
    data class RollupRow(
        val sessionId: String,
        val minuteStartMs: Long,
        val hrMin: Int?,
        val hrMean: Double?,
        val hrMax: Int?,
        val beatCount: Int,
        val rmssd: Double?,
        val artefactPct: Double,
        val activityCounts: Double?,
        val posture: String?,
        val quality: Double,
        val analysisVersion: Int = HRV_ANALYSIS_VERSION,
    )

    /** One `hr_features` row — the whole-wear window. */
    data class FeatureRow(
        val sessionId: String,
        val windowStartMs: Long,
        val windowSec: Int,
        val meanHr: Double?,
        val minHr: Int?,
        val maxHr: Int?,
        val sdnn: Double?,
        val rmssd: Double?,
        val pnn50: Double?,
        val sd1: Double?,
        val sd2: Double?,
        val nocturnalHr: Double?,
        val dayHr: Double?,
        val nightStartHour: Int,
        val nightEndHour: Int,
        val lowestSustainedHr: Double?,
        val beatCount: Int,
        val artefactPct: Double,
        val analysisVersion: Int = HRV_ANALYSIS_VERSION,
    )

    data class Result(
        val rollups: List<RollupRow>,
        val features: FeatureRow?,
        /** Wear-level artefact rate — travels with every HRV number (§5.5). */
        val artefactPct: Double,
        val beatCount: Int,
    )

    /**
     * @param utcOffsetMinutes the wearer's offset, passed in rather than read from
     *   a clock so a wear can be re-analysed later in the offset it was *recorded*
     *   in — a nocturnal/daytime split computed in the wrong offset is silently
     *   wrong, which is the worst kind.
     */
    fun build(
        sessionId: String,
        ticks: List<HrTick>,
        utcOffsetMinutes: Int,
        nightStartHour: Int = Tuning.NIGHT_START_HOUR,
        nightEndHour: Int = Tuning.NIGHT_END_HOUR,
        /**
         * Per-minute accelerometer counts from [ActivityCounts.perMinute], keyed
         * by minute-start epoch millis. Empty means the wear had no usable
         * accelerometer, which stays distinct from "measured, and still" — see
         * [ActivityCounts.attach] (defect C35).
         */
        activityByMinute: Map<Long, Double> = emptyMap(),
    ): Result {
        if (ticks.isEmpty()) {
            return Result(emptyList(), null, 0.0, 0)
        }
        val ordered = ticks.sortedBy { it.tMs }
        val minutes = ActivityCounts.attach(HrRollup.perMinute(ordered), activityByMinute)
        val rollups = minutes.map {
            RollupRow(
                sessionId = sessionId,
                minuteStartMs = it.minuteStartMs,
                hrMin = it.hrMin,
                hrMean = it.hrMean,
                hrMax = it.hrMax,
                beatCount = it.beatCount,
                rmssd = it.rmssdMs,
                artefactPct = it.artefactPct,
                activityCounts = it.activityCounts,
                posture = it.posture,
                quality = it.quality,
            )
        }

        // Whole-wear HRV runs over the corrected series once, rather than being
        // averaged out of the per-minute numbers: SDNN over a wear is NOT the mean
        // of per-minute SDNNs (it also carries the between-minute variation), and
        // reporting one as the other would understate variability substantially.
        val cleaned = RrArtefact.clean(ordered.flatMap { it.rrMs })
        val hrv = Hrv.fromCorrected(cleaned.rrMs, cleaned.artefactPct)
        val diurnal = Diurnal.split(ordered, utcOffsetMinutes, nightStartHour, nightEndHour)
        val windowSec = ((ordered.last().tMs - ordered.first().tMs) / 1000L).toInt().coerceAtLeast(0)

        val feature = FeatureRow(
            sessionId = sessionId,
            windowStartMs = ordered.first().tMs,
            windowSec = windowSec,
            meanHr = hrv?.meanHr,
            minHr = hrv?.minHr,
            maxHr = hrv?.maxHr,
            sdnn = hrv?.sdnnMs,
            rmssd = hrv?.rmssdMs,
            pnn50 = hrv?.pnn50Pct,
            sd1 = hrv?.sd1Ms,
            sd2 = hrv?.sd2Ms,
            nocturnalHr = diurnal.nightMeanHr,
            dayHr = diurnal.dayMeanHr,
            nightStartHour = diurnal.nightStartHour,
            nightEndHour = diurnal.nightEndHour,
            lowestSustainedHr = HrRollup.lowestSustainedHr(
                rollups.map {
                    MinuteRollup(
                        minuteStartMs = it.minuteStartMs, hrMin = it.hrMin, hrMean = it.hrMean,
                        hrMax = it.hrMax, beatCount = it.beatCount, rmssdMs = it.rmssd,
                        artefactPct = it.artefactPct, quality = it.quality,
                        activityCounts = it.activityCounts,
                    )
                },
            ),
            beatCount = cleaned.rrMs.size,
            artefactPct = cleaned.artefactPct,
        )
        return Result(rollups, feature, cleaned.artefactPct, cleaned.rrMs.size)
    }
}
