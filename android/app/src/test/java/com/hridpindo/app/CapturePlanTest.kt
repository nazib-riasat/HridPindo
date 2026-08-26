package com.hridpindo.app

import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.ble.CaptureMode
import com.hridpindo.app.data.ble.CapturePlan
import com.hridpindo.app.data.ble.StorageGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Block 3.2 — capture policy and the storage guard.
 *
 * The size assertions deliberately restate the tables published in
 * BLOCK3_CONTINUOUS §2 and §1.7. Those figures are what the entire retention
 * design was argued from, so if a constant here ever drifts away from them a test
 * fails rather than the specification quietly becoming fiction — the same class of
 * problem as C12, where code and its own spec disagreed and nothing noticed.
 */
class CapturePlanTest {

    private val hour = 3_600_000L

    /** DECIMAL megabytes — the unit BLOCK3_CONTINUOUS §2's tables are quoted in
     *  (390 B/s × 64 800 s = 25.3 × 10⁶ B = "25 MB"; in MiB the same figure reads
     *  24.1 and none of the published numbers would match). */
    private val mb = 1_000_000.0

    // ── ECG duty cycle ──────────────────────────────────────────────────────

    @Test
    fun exercise_and_research_wears_stream_ecg_continuously() {
        for (elapsed in listOf(0L, 60_000L, hour, 18 * hour)) {
            assertTrue(CapturePlan.ecgActive(CaptureMode.EXERCISE, elapsed))
            assertTrue(CapturePlan.ecgActive(CaptureMode.RESEARCH, elapsed))
        }
    }

    @Test
    fun an_ambulatory_wear_captures_thirty_seconds_every_fifteen_minutes() {
        val m = CaptureMode.AMBULATORY
        assertTrue(CapturePlan.ecgActive(m, 0L))
        assertTrue(CapturePlan.ecgActive(m, 29_999L))
        assertFalse(CapturePlan.ecgActive(m, 30_000L))          // window closes
        assertFalse(CapturePlan.ecgActive(m, 14 * 60_000L))
        assertTrue(CapturePlan.ecgActive(m, 15 * 60_000L))      // next window opens
        assertTrue(CapturePlan.ecgActive(m, 15 * 60_000L + 10_000L))
    }

    @Test
    fun the_controller_can_sleep_to_the_next_transition_instead_of_polling() {
        val m = CaptureMode.AMBULATORY
        assertEquals(30_000L, CapturePlan.msUntilEcgTransition(m, 0L))
        assertEquals(10_000L, CapturePlan.msUntilEcgTransition(m, 20_000L))
        // Mid-gap: wait out the rest of the 15-minute period.
        assertEquals(15 * 60_000L - 60_000L, CapturePlan.msUntilEcgTransition(m, 60_000L))
        // Continuous modes never transition.
        assertEquals(Long.MAX_VALUE, CapturePlan.msUntilEcgTransition(CaptureMode.EXERCISE, 0L))
    }

    @Test
    fun a_negative_elapsed_time_cannot_confuse_the_duty_cycle() {
        // Clock adjustments happen on real phones; the cycle must not go undefined.
        assertTrue(CapturePlan.ecgActive(CaptureMode.AMBULATORY, -5_000L))
    }

    // ── chunk / session boundaries ──────────────────────────────────────────

    @Test
    fun samples_land_in_one_minute_chunks() {
        val start = 1_753_000_000_000L
        assertEquals(0, CapturePlan.chunkSeqFor(start, start))
        assertEquals(0, CapturePlan.chunkSeqFor(start, start + 59_999L))
        assertEquals(1, CapturePlan.chunkSeqFor(start, start + 60_000L))
        assertEquals(17, CapturePlan.chunkSeqFor(start, start + 17 * 60_000L + 1))
    }

    @Test
    fun a_sample_stamped_before_the_session_start_still_lands_in_chunk_zero() {
        val start = 1_753_000_000_000L
        assertEquals(0, CapturePlan.chunkSeqFor(start, start - 10_000L))
    }

    @Test
    fun a_session_splits_at_the_ceiling_or_on_disconnect() {
        val start = 1_753_000_000_000L
        assertFalse(CapturePlan.shouldSplitSession(start, start + 59 * 60_000L))
        assertTrue(CapturePlan.shouldSplitSession(start, start + 60 * 60_000L))
        // A disconnect ends the session immediately, however early.
        assertTrue(CapturePlan.shouldSplitSession(start, start + 1_000L, disconnected = true))
    }

    @Test
    fun an_eighteen_hour_wear_is_about_one_thousand_chunks_per_channel() {
        val start = 0L
        assertEquals(1080, CapturePlan.chunkSeqFor(start, 18 * hour))
    }

    // ── size estimates, pinned to the published tables ──────────────────────

    /** §2: ECG 130 Hz → 390 B/s → 25 MB per 18 h. */
    @Test
    fun continuous_ecg_costs_the_published_twenty_five_megabytes_per_wear() {
        assertEquals(390, CapturePlan.ECG_BYTES_PER_SEC)
        val bytes = CapturePlan.estimateWearBytes(CaptureMode.RESEARCH, hours = 18.0, accRateHz = 0)
        assertEquals(25.0, bytes / mb, 0.5)
    }

    /** §2: ACC 25 Hz → 10 MB per 18 h; 200 Hz → 78 MB. That gap is why 25 Hz is default. */
    @Test
    fun accelerometer_rate_reproduces_the_published_trade_off() {
        val at25 = CapturePlan.estimateWearBytes(CaptureMode.RESEARCH, 18.0, accRateHz = 25, ecgEnabled = false)
        val at200 = CapturePlan.estimateWearBytes(CaptureMode.RESEARCH, 18.0, accRateHz = 200, ecgEnabled = false)
        assertEquals(10.0, at25 / mb, 0.5)
        assertEquals(78.0, at200 / mb, 0.5)
        assertEquals(25, Tuning.ACC_RATE_HZ)      // the default we actually ship
    }

    /**
     * §1.7: duty cycling is what makes an all-day wear affordable.
     *
     * The saving is **30×** — 30 s of every 900 s — and it is 30× over *any*
     * window, because it is a ratio of rates. The spec originally printed "22×",
     * which came from dividing an 18-hour continuous figure (25 MB) by a 24-hour
     * duty-cycled one (1.1 MB); the doc was corrected on 2026-07-25 rather than
     * the code being bent to reproduce a number that compared two different wear
     * lengths. Both durations are asserted here so the mismatch cannot come back.
     */
    @Test
    fun duty_cycling_saves_thirty_fold_over_any_window() {
        val continuous18 = CapturePlan.estimateWearBytes(CaptureMode.RESEARCH, 18.0, accRateHz = 0)
        val duty18 = CapturePlan.estimateWearBytes(CaptureMode.AMBULATORY, 18.0, accRateHz = 0)
        val duty24 = CapturePlan.estimateWearBytes(CaptureMode.AMBULATORY, 24.0, accRateHz = 0)

        assertEquals(0.84, duty18 / mb, 0.05)      // 72 windows across an 18-h wear
        assertEquals(1.12, duty24 / mb, 0.05)      // 96 windows across a full day
        assertEquals(30.0, continuous18.toDouble() / duty18.toDouble(), 0.1)
        assertEquals(1.0 / 30.0, CapturePlan.ecgDutyFraction(CaptureMode.AMBULATORY), 1e-9)
    }

    /** §2: ECG + ACC@25 Hz ≈ 35 MB for an 18-hour research wear. */
    @Test
    fun a_full_fidelity_wear_totals_the_published_thirty_five_megabytes() {
        val bytes = CapturePlan.estimateWearBytes(CaptureMode.RESEARCH, 18.0, accRateHz = 25)
        assertEquals(35.0, bytes / mb, 1.0)
    }

    // ── storage guard ───────────────────────────────────────────────────────

    @Test
    fun capture_stops_rather_than_filling_the_phone() {
        val planned = CapturePlan.estimateWearBytes(CaptureMode.RESEARCH, 18.0)   // ~35 MB
        // Plenty free.
        assertEquals(StorageGuard.Decision.OK, StorageGuard.evaluate(4L * 1024 * 1024 * 1024, planned))
        // Would finish under the reserve → refuse before starting.
        assertEquals(StorageGuard.Decision.STOP, StorageGuard.evaluate(400L * 1024 * 1024, planned))
        // Fits, but leaves the phone tight → warn while the patient can still act.
        assertEquals(StorageGuard.Decision.LOW, StorageGuard.evaluate(800L * 1024 * 1024, planned))
    }

    @Test
    fun the_reserve_is_never_spent_even_by_a_tiny_wear() {
        val tiny = CapturePlan.estimateWearBytes(CaptureMode.EXERCISE, 0.5)
        assertEquals(
            StorageGuard.Decision.STOP,
            StorageGuard.evaluate(Tuning.STORAGE_RESERVE_BYTES, tiny),
        )
    }

    @Test
    fun affordable_hours_answers_what_the_phone_can_actually_take() {
        // 512 MB reserve + ~2 GB usable at ~35 MB per 18 h is far more than a day.
        val hours = StorageGuard.affordableHours(2L * 1024 * 1024 * 1024 + Tuning.STORAGE_RESERVE_BYTES, CaptureMode.RESEARCH)
        assertTrue("expected a long wear to be affordable, got $hours h", hours > 100.0)
        // A full phone affords nothing, and must not return a negative.
        assertEquals(0.0, StorageGuard.affordableHours(100L * 1024 * 1024, CaptureMode.RESEARCH), 1e-9)
    }
}
