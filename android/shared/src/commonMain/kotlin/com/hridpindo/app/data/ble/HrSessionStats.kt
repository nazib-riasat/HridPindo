package com.hridpindo.app.data.ble

import com.hridpindo.app.data.HpLock
import com.hridpindo.app.data.withLock

/**
 * Running statistics over a strap session's HR stream — pure Kotlin,
 * unit-tested. Computes what the session summary stores: count/min/avg/max,
 * R-R count, and time-in-zone against an optional prescribed %HRR band
 * (plan §4.3 "%HRR target adherence"). No clinical judgement here — numbers
 * only (standing rule #1).
 */
class HrSessionStats(private val targetLow: Int? = null, private val targetHigh: Int? = null) {

    data class Summary(
        val count: Int,
        val min: Int?,
        val avg: Double?,
        val max: Int?,
        val rrCount: Int,
        val inZoneSec: Int,
        val belowZoneSec: Int,
        val aboveZoneSec: Int,
    )

    private val lock = HpLock()
    private var count = 0
    private var sum = 0L
    private var min = Int.MAX_VALUE
    private var max = Int.MIN_VALUE
    private var rrCount = 0
    // Accumulate zone time in MILLISECONDS, never in truncated whole seconds.
    // A strap notifies roughly — not exactly — once a second (the gap is driven by
    // the negotiated BLE connection interval, e.g. ~937 ms, plus delivery jitter).
    // The previous code did `((tMs - lastTMs) / 1000.0).toInt()`, and toInt()
    // truncates: every gap under 1000 ms scored ZERO seconds. On a device whose
    // notifications average even slightly under 1 Hz, essentially the whole
    // session scored 0 — which is the "time in zone is way too low" report.
    // Milliseconds in, one division at the end: no per-sample truncation.
    private var inZoneMs = 0L
    private var belowMs = 0L
    private var aboveMs = 0L
    private var lastTMs = 0L
    private var hasPrev = false

    /** Feed one HR notification. Zone time integrates the gap since the previous sample.
     *  Locked: the recorder coroutine feeds while UI/stop() read summaries. */
    fun add(tMs: Long, hr: Int, rrCountInSample: Int): Unit = lock.withLock {
        if (hr <= 0) return@withLock
        count++
        sum += hr
        if (hr < min) min = hr
        if (hr > max) max = hr
        rrCount += rrCountInSample
        if (targetLow != null && targetHigh != null) {
            // Integrate wall time (capped: a reconnect gap shouldn't count as zone time).
            val dtMs = if (!hasPrev) 1000L else (tMs - lastTMs).coerceIn(0L, 5_000L)
            when {
                hr < targetLow -> belowMs += dtMs
                hr > targetHigh -> aboveMs += dtMs
                else -> inZoneMs += dtMs
            }
        }
        lastTMs = tMs
        hasPrev = true
    }

    val sampleCount: Int get() = lock.withLock { count }
    val currentMax: Int? get() = lock.withLock { if (count == 0) null else max }

    fun summary(): Summary = lock.withLock {
        Summary(
            count = count,
            min = if (count == 0) null else min,
            avg = if (count == 0) null else sum.toDouble() / count,
            max = if (count == 0) null else max,
            rrCount = rrCount,
            inZoneSec = msToSec(inZoneMs),
            belowZoneSec = msToSec(belowMs),
            aboveZoneSec = msToSec(aboveMs),
        )
    }

    /** Round (don't truncate) once, on the total. */
    private fun msToSec(ms: Long): Int = ((ms + 500) / 1000).toInt()
}
