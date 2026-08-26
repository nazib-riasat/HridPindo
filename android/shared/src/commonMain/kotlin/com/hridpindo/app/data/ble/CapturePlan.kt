package com.hridpindo.app.data.ble

import com.hridpindo.app.data.Tuning

/**
 * Block 3 stage 3.2 — **what to capture, for how long, and whether the phone can
 * afford it.** Pure decision logic, so the policy that governs an 18-hour wear is
 * unit-testable instead of being discovered on a patient's phone.
 *
 * The three modes exist because the same strap is doing three different jobs
 * (BLOCK3_CONTINUOUS §1.7), and treating them identically is what makes
 * continuous monitoring unaffordable:
 *
 * | Mode | Wear | ECG | Raw cost |
 * |---|---|---|---|
 * | [CaptureMode.EXERCISE] | 20–60 min | continuous | ~1–2 MB |
 * | [CaptureMode.AMBULATORY] | 8–18 h | **duty-cycled** | ~1–2 MB |
 * | [CaptureMode.RESEARCH] | as long as it runs | continuous, nothing pruned | 25 MB / 18 h |
 */
enum class CaptureMode {
    /** A prescribed session. Short, and the waveform is the point — capture all of it. */
    EXERCISE,

    /** A day of ordinary life. ECG is duty-cycled; HR/R-R/ACC stay continuous. */
    AMBULATORY,

    /** The project's own strap only (§7). Full fidelity, no duty cycle, no pruning. */
    RESEARCH,
}

object CapturePlan {

    // ── ECG duty cycle ──────────────────────────────────────────────────────

    /**
     * Whether ECG should be streaming [elapsedMs] into a wear.
     *
     * **Why duty-cycle at all:** 30 s every 15 min gives 96 windows ≈ 48 minutes
     * of representative waveform spread across a day for ~1.1 MB, against 25 MB
     * for the continuous stream — a 22× saving with no loss of the thing a doctor
     * actually looks at, and real battery savings on both devices. Ambulatory
     * monitors and consumer spot-check ECG both work this way, so it is a
     * recognised design rather than a corner we cut (§1.7).
     *
     * Exercise and research wears are short or deliberate, so they stream
     * continuously — the economy only matters across a whole day.
     */
    fun ecgActive(mode: CaptureMode, elapsedMs: Long): Boolean = when (mode) {
        CaptureMode.EXERCISE, CaptureMode.RESEARCH -> true
        CaptureMode.AMBULATORY -> (elapsedMs.coerceAtLeast(0L) % dutyPeriodMs()) < dutyWindowMs()
    }

    /**
     * Milliseconds until [ecgActive] flips. Lets the capture controller sleep to
     * the next transition instead of polling — polling a 15-minute cycle for 18
     * hours is pure battery cost for information we can compute exactly.
     */
    fun msUntilEcgTransition(mode: CaptureMode, elapsedMs: Long): Long {
        if (mode != CaptureMode.AMBULATORY) return Long.MAX_VALUE
        val phase = elapsedMs.coerceAtLeast(0L) % dutyPeriodMs()
        return if (phase < dutyWindowMs()) dutyWindowMs() - phase else dutyPeriodMs() - phase
    }

    private fun dutyWindowMs() = Tuning.ECG_DUTY_WINDOW_SEC * 1000L
    private fun dutyPeriodMs() = Tuning.ECG_DUTY_PERIOD_MIN * 60_000L

    // ── chunk and session boundaries ────────────────────────────────────────

    /**
     * Which ~1-minute chunk a sample belongs to.
     *
     * **Why chunk at all:** so nothing is ever an unbounded artefact (§1.7). A
     * mid-wear crash costs at most one chunk, and a chunk is small enough to
     * upload over a bad connection — which is what makes "features always land
     * even when raw never does" (§3.5) achievable.
     */
    fun chunkSeqFor(sessionStartMs: Long, tMs: Long): Int {
        val elapsed = (tMs - sessionStartMs).coerceAtLeast(0L)
        return (elapsed / (Tuning.CHUNK_SECONDS * 1000L)).toInt()
    }

    /**
     * A session ends at the 60-minute ceiling or on disconnect; a *wear* is the
     * sequence of sessions (§1.7). Splitting bounds how much a single corrupt or
     * unfinished session can cost, and gives the upload path natural units.
     */
    fun shouldSplitSession(sessionStartMs: Long, nowMs: Long, disconnected: Boolean = false): Boolean =
        disconnected || (nowMs - sessionStartMs) >= Tuning.SESSION_MAX_MINUTES * 60_000L

    // ── size estimates ──────────────────────────────────────────────────────
    //
    // These reproduce the published tables in BLOCK3_CONTINUOUS §2 / §1.7. They
    // are unit-tested against those numbers on purpose: if a constant here ever
    // drifts from the document the retention design was argued from, a test goes
    // red instead of the spec quietly becoming fiction.

    /** ECG bytes per second while streaming: 130 Hz × 3 B. */
    const val ECG_BYTES_PER_SEC = 130 * RawChunkFormat.ECG_BYTES_PER_SAMPLE

    fun accBytesPerSec(rateHz: Int = Tuning.ACC_RATE_HZ): Int = rateHz * RawChunkFormat.ACC_BYTES_PER_SAMPLE

    /** Fraction of wall time ECG actually streams in this mode. */
    fun ecgDutyFraction(mode: CaptureMode): Double = when (mode) {
        CaptureMode.EXERCISE, CaptureMode.RESEARCH -> 1.0
        CaptureMode.AMBULATORY -> dutyWindowMs().toDouble() / dutyPeriodMs().toDouble()
    }

    fun bytesPerSecond(mode: CaptureMode, accRateHz: Int = Tuning.ACC_RATE_HZ, ecgEnabled: Boolean = true): Double {
        val ecg = if (ecgEnabled) ECG_BYTES_PER_SEC * ecgDutyFraction(mode) else 0.0
        return ecg + accBytesPerSec(accRateHz)
    }

    /** Projected raw bytes for a wear of [hours]. Drives the storage guard. */
    fun estimateWearBytes(
        mode: CaptureMode,
        hours: Double,
        accRateHz: Int = Tuning.ACC_RATE_HZ,
        ecgEnabled: Boolean = true,
    ): Long = (bytesPerSecond(mode, accRateHz, ecgEnabled) * hours * 3600.0).toLong()
}

/**
 * Refuses to fill the patient's phone.
 *
 * **Why this is not optional:** the phone is not just a capture buffer, it is the
 * patient's own six-month archive (§2.5). Exhausting its storage would not merely
 * abandon the current wear — it threatens data already collected, and it breaks
 * the phone for everything else the patient uses it for. §3.5 is explicit that
 * capture must stop **loudly** rather than fill the disk.
 *
 * Three states rather than two, because a warning the patient can act on (free
 * some space tonight) is worth more than a stop they cannot anticipate.
 */
object StorageGuard {

    enum class Decision {
        /** Room for the planned wear with headroom to spare. */
        OK,

        /** It fits, but barely — warn the patient now, while they can still act. */
        LOW,

        /** Do not start / stop capturing. Say so; never fail silently. */
        STOP,
    }

    /**
     * @param freeBytes free space in the app's storage volume
     * @param plannedBytes projected raw for the wear ([CapturePlan.estimateWearBytes])
     */
    fun evaluate(freeBytes: Long, plannedBytes: Long): Decision {
        val afterCapture = freeBytes - plannedBytes
        return when {
            afterCapture < Tuning.STORAGE_RESERVE_BYTES -> Decision.STOP
            afterCapture < Tuning.STORAGE_WARN_BYTES -> Decision.LOW
            else -> Decision.OK
        }
    }

    /** Longest wear that still leaves the reserve intact — what the UI should offer. */
    fun affordableHours(
        freeBytes: Long,
        mode: CaptureMode,
        accRateHz: Int = Tuning.ACC_RATE_HZ,
    ): Double {
        val usable = freeBytes - Tuning.STORAGE_RESERVE_BYTES
        if (usable <= 0) return 0.0
        val perHour = CapturePlan.bytesPerSecond(mode, accRateHz) * 3600.0
        return if (perHour <= 0.0) 0.0 else usable / perHour
    }
}
