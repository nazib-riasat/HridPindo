package com.hridpindo.app

import com.hridpindo.app.data.ble.ArchiveRetention
import com.hridpindo.app.data.ble.RrBlob
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The on-phone archive format.
 *
 * This had **no tests at all** until 2026-08-08, which was the most exposed gap
 * in the codebase: it is the encoding of a patient's six-month beat-to-beat
 * record, it is written once and read months later, and a silent encoding bug is
 * discovered only when someone tries to open an archive that no longer decodes.
 * There is no second copy — the cloud keeps raw signal for seven days.
 *
 * The round-trip test is therefore the whole point.
 */
class ArchiveFormatTest {

    // ── the property everything else depends on ────────────────────────────

    @Test
    fun a_realistic_beat_series_round_trips_exactly() {
        val rr = listOf(812.0, 799.0, 845.0, 1100.0, 640.0, 900.0, 1000.0)
        val back = RrBlob.decode(RrBlob.encode(rr))
        assertEquals(rr.size, back.size)
        rr.forEachIndexed { i, v -> assertEquals(v, back[i], 0.5) }
    }

    @Test
    fun the_blob_is_exactly_two_bytes_per_beat() {
        assertEquals(2, RrBlob.BYTES_PER_BEAT)
        assertEquals(14, RrBlob.encode(List(7) { 800.0 }).size)
        assertEquals(140, RrBlob.estimateBytes(70))
    }

    /** Little-endian, pinned to literal bytes. A byte-order flip survives a
     *  round-trip test (it is symmetric) and corrupts every archive written by a
     *  different build — the exact trap that produced C12 in the PMD protocol. */
    @Test
    fun byte_order_is_little_endian_and_pinned_to_literals() {
        assertArrayEquals(byteArrayOf(0x20, 0x03), RrBlob.encode(listOf(800.0)))   // 800 = 0x0320
        assertArrayEquals(byteArrayOf(0x01, 0x00), RrBlob.encode(listOf(1.0)))
        assertEquals(listOf(800.0), RrBlob.decode(byteArrayOf(0x20, 0x03)))
    }

    // ── inputs that must not corrupt the file ──────────────────────────────

    @Test
    fun out_of_range_and_nan_intervals_are_clamped_rather_than_wrapping() {
        // A 16-bit field wraps silently on overflow; a wrapped 70 000 ms interval
        // would decode as a plausible short beat and be indistinguishable from data.
        assertEquals(32_767.0, RrBlob.decode(RrBlob.encode(listOf(70_000.0))).single(), 0.0)
        assertEquals(0.0, RrBlob.decode(RrBlob.encode(listOf(Double.NaN))).single(), 0.0)
        assertEquals(0.0, RrBlob.decode(RrBlob.encode(listOf(-5.0))).single(), 0.0)
    }

    @Test
    fun an_empty_or_truncated_blob_decodes_to_nothing_rather_than_throwing() {
        assertTrue(RrBlob.decode(ByteArray(0)).isEmpty())
        assertTrue(RrBlob.decode(byteArrayOf(0x20)).isEmpty())          // half a beat
        assertEquals(1, RrBlob.decode(byteArrayOf(0x20, 0x03, 0x11)).size) // trailing odd byte ignored
    }

    @Test
    fun encoding_nothing_produces_nothing() {
        assertEquals(0, RrBlob.encode(emptyList()).size)
    }

    // ── the reason the time column can be omitted ──────────────────────────

    /** Beat times are reconstructed by cumulative sum. If this drifts, every
     *  timestamp in a six-month archive is wrong, and the file gives no hint. */
    @Test
    fun beat_times_are_the_cumulative_sum_of_the_intervals() {
        val rr = listOf(800.0, 900.0, 1000.0)
        val t = RrBlob.beatTimesMs(rr, startMs = 1_000_000L)
        assertArrayEquals(longArrayOf(1_000_800L, 1_001_700L, 1_002_700L), t)
    }

    @Test
    fun beat_times_do_not_accumulate_rounding_error_over_a_long_wear() {
        // 18 hours at ~70 bpm. Each interval carries a fractional part; summing as
        // Double and truncating only at the end keeps the end-to-end error tiny.
        val rr = List(75_600) { 857.3 }
        val t = RrBlob.beatTimesMs(rr, 0L)
        val expected = (75_600 * 857.3).toLong()
        assertTrue("drift was ${kotlin.math.abs(t.last() - expected)} ms",
            kotlin.math.abs(t.last() - expected) <= 2)
    }

    // ── retention ──────────────────────────────────────────────────────────

    /** Pinned to the exact arithmetic, because these figures are what the storage
     *  and retention decisions in BLOCK3 §2.5 were made from. */
    @Test
    fun the_storage_estimate_matches_the_documented_arithmetic() {
        // One 18-hour wear at 70 bpm: 70×60×18 = 75 600 beats × 2 B = 151 200 B of
        // R-R, plus 18×60 = 1 080 minutes of per-minute activity at 32 B = 34 560 B.
        val bytes = ArchiveRetention.estimateRecordBytes(days = 1, hoursPerDay = 18.0, meanHrBpm = 70.0)
        assertEquals(151_200L + 34_560L, bytes)
    }

    @Test
    fun six_months_of_daily_wears_stays_within_the_phone_budget() {
        // The 6-month archive is the product claim; if this ever exceeds a few
        // hundred MB the retention design needs revisiting rather than the phone.
        val halfYear = ArchiveRetention.estimateRecordBytes(days = 180, hoursPerDay = 18.0)
        assertTrue("6 months = $halfYear bytes", halfYear < 100_000_000L)
    }

    @Test
    fun a_longer_window_never_estimates_less_storage() {
        val a = ArchiveRetention.estimateRecordBytes(30, 18.0)
        val b = ArchiveRetention.estimateRecordBytes(180, 18.0)
        assertTrue(b > a)
    }
}
