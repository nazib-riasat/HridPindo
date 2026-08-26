package com.hridpindo.app.data.ble

import com.hridpindo.app.data.Tuning
import kotlin.math.roundToInt

/**
 * Block 3 stage 3.5 — the **six-month patient archive**, format and retention.
 *
 * ### Why the archive holds R-R and not waveform
 * Daily wear × 180 days of raw ECG is ~4.5 GB, plus 1.8 GB of accelerometer.
 * Even compressed that is ~1.5 GB, which is not available on the budget Androids
 * this pilot targets. The same six months of **R-R + events + activity is ~100 MB**
 * and fits anywhere (§2.5). So the archive keeps the interval series continuously
 * and waveform only around events — which is how implantable loop recorders
 * already work, and that matters: it is a recognised design we can explain to a
 * cardiologist, not a compromise invented to save money.
 *
 * ### Why an R-R blob has no time column
 * **The intervals *are* the timestamps.** Beat times are the cumulative sum of the
 * intervals from a known start, so storing time separately would double the size
 * to encode something already present. One `int16` per beat in milliseconds gives
 * ~75 000 beats per 18-hour wear in ~150 KB.
 *
 * int16 caps at 32.767 s, far beyond any interval the plausibility filter admits
 * (2 s), so the range costs nothing. Values are clamped rather than rejected:
 * losing a whole archive entry to one odd interval would be a much worse outcome
 * than one clipped value.
 */
object RrBlob {

    /** Bytes per beat. */
    const val BYTES_PER_BEAT = 2

    fun encode(rrMs: List<Double>): ByteArray {
        val out = ByteArray(rrMs.size * BYTES_PER_BEAT)
        var o = 0
        for (rr in rrMs) {
            val v = if (rr.isNaN()) 0 else rr.roundToInt().coerceIn(0, 32_767)
            out[o] = (v and 0xFF).toByte()
            out[o + 1] = ((v shr 8) and 0xFF).toByte()
            o += 2
        }
        return out
    }

    fun decode(blob: ByteArray): List<Double> {
        val n = blob.size / BYTES_PER_BEAT
        if (n <= 0) return emptyList()
        val out = ArrayList<Double>(n)
        var o = 0
        for (i in 0 until n) {
            val v = (blob[o].toInt() and 0xFF) or ((blob[o + 1].toInt() and 0xFF) shl 8)
            out.add(v.toDouble())
            o += 2
        }
        return out
    }

    /** Beat times, reconstructed by cumulative sum — the property that makes the
     *  time column unnecessary in the first place. */
    fun beatTimesMs(rrMs: List<Double>, startMs: Long): LongArray {
        var acc = startMs.toDouble()
        return LongArray(rrMs.size) { i -> acc += rrMs[i]; acc.toLong() }
    }

    /** Size of a wear's beat series, for the storage projections in §2.5. */
    fun estimateBytes(beats: Int): Int = beats * BYTES_PER_BEAT
}

/**
 * What the phone keeps, and what it drops first when space runs short.
 *
 * Two windows, deliberately very different lengths (§2.5):
 *  - **the record** (R-R + events + activity) — six months, ~100 MB, because this
 *    is the patient's own longitudinal record and the thing that makes the phone
 *    archive a privacy *asset* rather than a liability: patient-held, in-country,
 *    deletable on request (PDPO).
 *  - **raw waveform** — a rolling ~14 days, ~350 MB, because it is 50× the size
 *    for data that is only read when someone asks for a specific moment.
 *
 * **Raw shrinks first.** Deleting raw never erases a finding — features and events
 * are computed before the prune and kept for the full six months — so the cheap
 * sacrifice is always the right one.
 */
object ArchiveRetention {

    /** What a prune pass decided, so the UI can report it instead of silently shrinking. */
    data class Plan(
        val pruneRawBeforeMs: Long,
        val pruneRecordBeforeMs: Long,
        /** True when storage pressure forced the raw window below its configured length. */
        val rawWindowShortened: Boolean,
        val effectiveRawDays: Int,
    )

    fun plan(
        nowMs: Long,
        freeBytes: Long,
        rawDays: Int = Tuning.ARCHIVE_RAW_DAYS,
        recordMonths: Int = Tuning.ARCHIVE_RECORD_MONTHS,
    ): Plan {
        // Under pressure, halve the raw window (repeatedly, down to a floor)
        // rather than touching the record. One day of raw is still enough for a
        // doctor to request "this morning"; a truncated six-month record cannot
        // be reconstructed at all.
        var days = rawDays
        var shortened = false
        while (days > Tuning.ARCHIVE_RAW_MIN_DAYS && freeBytes < Tuning.STORAGE_WARN_BYTES) {
            days /= 2
            shortened = true
        }
        return Plan(
            pruneRawBeforeMs = nowMs - days * 86_400_000L,
            pruneRecordBeforeMs = nowMs - recordMonths * 30L * 86_400_000L,
            rawWindowShortened = shortened,
            effectiveRawDays = days,
        )
    }

    /** Projected archive size for a patient wearing [hoursPerDay] for [days]. */
    fun estimateRecordBytes(days: Int, hoursPerDay: Double, meanHrBpm: Double = 70.0): Long {
        val beatsPerDay = (meanHrBpm * 60.0 * hoursPerDay).toLong()
        val rr = beatsPerDay * days * RrBlob.BYTES_PER_BEAT
        val minutes = (hoursPerDay * 60).toLong() * days
        val activity = minutes * ACTIVITY_BYTES_PER_MINUTE
        return rr + activity
    }

    /** A per-minute activity/rollup row, once serialised. */
    private const val ACTIVITY_BYTES_PER_MINUTE = 32L
}
