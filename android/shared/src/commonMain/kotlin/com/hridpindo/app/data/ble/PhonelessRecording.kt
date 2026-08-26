package com.hridpindo.app.data.ble

import kotlin.math.roundToInt

/**
 * Block 3.8b — turning a wear the **strap** recorded into the same shape as a
 * wear the **phone** recorded.
 *
 * The strap's internal memory gives us a bare list of numbers plus a start time.
 * Everything downstream — rollups, HRV, segments, the archive, the doctor's
 * report — already consumes [HrTick]. So the entire import is: reconstruct the
 * timestamps, and hand the result to the pipeline that is already validated.
 * Nothing downstream needs to know or care that the phone was in a drawer.
 *
 * ### Reconstructing time from an R-R series
 * **The intervals are the clock.** A phoneless recording has no per-sample
 * timestamps and does not need any: beat *n* happened at
 * `start + rr[0] + rr[1] + … + rr[n]`. This is the same property that lets the
 * six-month archive store one int16 per beat with no time column (§2.5), applied
 * in reverse.
 *
 * That also means the recording's **start time is the only anchor**, and it comes
 * from the strap's own clock — which is exactly why [PolarH10.syncClock] runs
 * before a phoneless wear. A drifted strap clock does not distort the intervals
 * (they are durations), but it slides the whole wear along the day, and with it
 * the nocturnal/daytime split and any correlation with a symptom diary.
 *
 * ### Why an HR recording is the lesser mode
 * With `SampleType.HR` the strap stores one averaged bpm per interval and the
 * beat-to-beat detail is gone — so RMSSD, pNN50 and the Poincaré plot cannot be
 * computed at all. We therefore record R-R by default and treat HR as a fallback
 * that is honest about what it lost, rather than fabricating intervals from a
 * rate (which would produce plausible, entirely fictional HRV).
 */
object PhonelessRecording {

    /**
     * @param samples R-R in **milliseconds** when [isRrSeries], else HR in bpm
     * @param startMs recording start, from the strap's clock
     * @param intervalSec the recording interval (1 s or 5 s) — only used for HR series
     */
    fun toTicks(
        samples: List<Int>,
        startMs: Long,
        intervalSec: Int = 1,
        isRrSeries: Boolean = true,
    ): List<HrTick> {
        if (samples.isEmpty()) return emptyList()
        return if (isRrSeries) rrToTicks(samples, startMs) else hrToTicks(samples, startMs, intervalSec)
    }

    /** Beat times by cumulative sum; each tick carries its own interval so the
     *  HRV pipeline sees exactly what a live wear would have produced. */
    private fun rrToTicks(rrMs: List<Int>, startMs: Long): List<HrTick> {
        val out = ArrayList<HrTick>(rrMs.size)
        var t = startMs.toDouble()
        for (rr in rrMs) {
            if (rr <= 0) continue          // a zero interval is a dropout, not a beat
            t += rr
            out.add(
                HrTick(
                    tMs = t.toLong(),
                    hr = (60_000.0 / rr).roundToInt(),
                    rrMs = listOf(rr.toDouble()),
                ),
            )
        }
        return out
    }

    /**
     * One tick per interval, carrying **no** R-R list — deliberately. Leaving it
     * empty is what makes every HRV metric downstream return null instead of a
     * number invented from an averaged rate.
     */
    private fun hrToTicks(hr: List<Int>, startMs: Long, intervalSec: Int): List<HrTick> {
        val step = (if (intervalSec <= 0) 1 else intervalSec) * 1000L
        return hr.mapIndexedNotNull { i, bpm ->
            if (bpm <= 0) null else HrTick(tMs = startMs + i * step, hr = bpm, rrMs = emptyList())
        }
    }

    /** Wall-clock duration the recording covers, for the session row. */
    fun durationMs(samples: List<Int>, intervalSec: Int = 1, isRrSeries: Boolean = true): Long =
        if (isRrSeries) samples.filter { it > 0 }.sumOf { it.toLong() }
        else samples.size.toLong() * (if (intervalSec <= 0) 1 else intervalSec) * 1000L

    /**
     * How much a strap-stamped recording should be trusted in time.
     *
     * Reported rather than silently corrected: shifting a recording by a measured
     * drift is a judgement about which clock was right, and the honest thing is to
     * show the reader the uncertainty. Anything beyond a couple of minutes means
     * the day/night split for that wear is not reliable.
     */
    fun clockWarning(driftMs: Long?): String? = when {
        driftMs == null -> null
        kotlin.math.abs(driftMs) < 60_000L -> null
        else -> "The strap's clock was ${kotlin.math.abs(driftMs) / 60_000} min " +
            (if (driftMs > 0) "ahead of" else "behind") +
            " the phone when this was imported, so times of day in this recording may be off by that much."
    }
}
