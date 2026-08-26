package com.hridpindo.app

import com.hridpindo.app.data.ble.PmdProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The PMD frames here are hand-built to the documented layout. They are the only
 * check we get before the strap is on a chest — a sign or endianness error would
 * otherwise surface as a plausible-looking but wrong waveform, which is the worst
 * kind of bug in a measurement system.
 */
class PmdProtocolTest {

    private fun header(type: Int, tsNs: Long, frameType: Int): ByteArray {
        val b = ByteArray(10)
        b[0] = type.toByte()
        var t = tsNs
        for (i in 1..8) { b[i] = (t and 0xFF).toByte(); t = t ushr 8 }
        b[9] = frameType.toByte()
        return b
    }

    // ── control point ───────────────────────────────────────────────────────

    /**
     * Each setting in a START command is exactly FOUR bytes:
     *   setting type (1) · item count (1, always 1 here) · value (2, uint16 LE).
     * An earlier revision emitted a spurious zero inside each setting, which the
     * strap reads as a sample rate of 0x8200 = 33280 Hz — it rejects the command
     * and no stream ever starts. Asserting the whole array (not just the rate
     * bytes) is what makes that drift impossible to reintroduce.
     */
    @Test
    fun ecg_start_command_matches_the_documented_bytes() {
        // 02=start 00=ECG | 00 (rate) 01 = 1 item, 82 00 = 130 Hz | 01 (res) 01, 0E 00 = 14 bit
        assertArrayEquals(
            byteArrayOf(0x02, 0x00, 0x00, 0x01, 0x82.toByte(), 0x00, 0x01, 0x01, 0x0E, 0x00),
            PmdProtocol.startEcgCommand(),
        )
        assertEquals(10, PmdProtocol.startEcgCommand().size)
    }

    @Test
    fun acc_start_command_matches_the_documented_bytes_at_our_defaults() {
        // 02=start 02=ACC | 00 (rate) 01, 19 00 = 25 Hz | 01 (res) 01, 10 00 = 16 bit
        //                 | 02 (range) 01, 04 00 = ±4 g          (BLOCK3 §1.6 defaults)
        assertArrayEquals(
            byteArrayOf(
                0x02, 0x02,
                0x00, 0x01, 0x19, 0x00,
                0x01, 0x01, 0x10, 0x00,
                0x02, 0x01, 0x04, 0x00,
            ),
            PmdProtocol.startAccCommand(),
        )
        assertEquals(14, PmdProtocol.startAccCommand().size)
    }

    @Test
    fun acc_start_command_encodes_the_requested_rate_little_endian() {
        val at200 = PmdProtocol.startAccCommand(sampleRateHz = 200)
        assertEquals(0xC8.toByte(), at200[4])   // 200 = 0x00C8
        assertEquals(0x00.toByte(), at200[5])
        val at25 = PmdProtocol.startAccCommand(sampleRateHz = 25)
        assertEquals(0x19.toByte(), at25[4])    // 25 = 0x0019
        assertEquals(0x00.toByte(), at25[5])
    }

    @Test
    fun acc_start_command_encodes_the_requested_range() {
        assertEquals(0x08.toByte(), PmdProtocol.startAccCommand(rangeG = 8)[12])
        assertEquals(0x02.toByte(), PmdProtocol.startAccCommand(rangeG = 2)[12])
    }

    @Test(expected = IllegalArgumentException::class)
    fun acc_rejects_an_unsupported_rate() {
        PmdProtocol.startAccCommand(sampleRateHz = 33)
    }

    @Test(expected = IllegalArgumentException::class)
    fun acc_rejects_an_unsupported_range() {
        PmdProtocol.startAccCommand(rangeG = 3)
    }

    @Test
    fun stop_targets_the_right_stream() {
        assertArrayEquals(byteArrayOf(0x03, 0x00), PmdProtocol.stopCommand(PmdProtocol.TYPE_ECG))
        assertArrayEquals(byteArrayOf(0x03, 0x02), PmdProtocol.stopCommand(PmdProtocol.TYPE_ACC))
    }

    // ── control-point responses ─────────────────────────────────────────────

    @Test
    fun a_successful_start_is_recognised() {
        val r = PmdProtocol.parseControlResponse(
            byteArrayOf(0xF0.toByte(), 0x02, 0x00, 0x00, 0x00),
        )!!
        assertTrue(r.isSuccess)
        assertEquals(PmdProtocol.TYPE_ECG, r.measurementType)
    }

    /**
     * The failure C12 would have produced on hardware: a mis-encoded setting is
     * rejected as INVALID_PARAMETER and nothing streams. Without parsing this,
     * the symptom is silence — which is why the response is read at all.
     */
    @Test
    fun a_rejected_command_reports_why_instead_of_going_silent() {
        val r = PmdProtocol.parseControlResponse(
            byteArrayOf(0xF0.toByte(), 0x02, 0x00, 0x05, 0x00),
        )!!
        assertFalse(r.isSuccess)
        assertEquals("invalid parameter", r.message)
    }

    @Test
    fun unknown_error_codes_are_reported_not_guessed_at() {
        assertEquals("PMD error 99", PmdProtocol.describeError(99))
    }

    @Test
    fun a_non_response_frame_is_not_mistaken_for_one() {
        assertEquals(null, PmdProtocol.parseControlResponse(byteArrayOf(0x00, 0x02, 0x00, 0x00)))
        assertEquals(null, PmdProtocol.parseControlResponse(byteArrayOf(0xF0.toByte(), 0x02)))
    }

    // ── header ──────────────────────────────────────────────────────────────

    @Test
    fun header_reads_type_timestamp_and_frame_type() {
        val h = PmdProtocol.parseHeader(header(PmdProtocol.TYPE_ECG, 1_234_567_890L, 0))!!
        assertEquals(PmdProtocol.TYPE_ECG, h.measurementType)
        assertEquals(1_234_567_890L, h.timestampNs)
        assertEquals(0, h.frameType)
        assertFalse(h.isCompressed)
    }

    @Test
    fun header_converts_the_polar_epoch_to_unix() {
        val h = PmdProtocol.parseHeader(header(PmdProtocol.TYPE_ECG, 0L, 0))!!
        // Polar counts from 2000-01-01; unix ns for that instant is the offset itself.
        assertEquals(PmdProtocol.POLAR_EPOCH_OFFSET_NS, h.unixNs)
    }

    @Test
    fun compressed_frames_are_detected_not_silently_misparsed() {
        val h = PmdProtocol.parseHeader(header(PmdProtocol.TYPE_ACC, 1L, 0x80))!!
        assertTrue(h.isCompressed)
        // and yield nothing rather than garbage samples
        assertTrue(PmdProtocol.parseAcc(header(PmdProtocol.TYPE_ACC, 1L, 0x80) + ByteArray(12)).isEmpty())
    }

    @Test
    fun truncated_frame_is_rejected() {
        assertEquals(null, PmdProtocol.parseHeader(ByteArray(4)))
        assertEquals(0, PmdProtocol.parseEcg(ByteArray(4)).size)
    }

    // ── ECG samples ─────────────────────────────────────────────────────────

    @Test
    fun ecg_decodes_three_byte_signed_little_endian_microvolts() {
        val body = byteArrayOf(
            0x01, 0x00, 0x00,              // +1
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), // -1 (two's complement)
            0x10, 0x27, 0x00,              // +10000
            0xF0.toByte(), 0xD8.toByte(), 0xFF.toByte(), // -10000
        )
        val ecg = PmdProtocol.parseEcg(header(PmdProtocol.TYPE_ECG, 5L, 0) + body)
        assertArrayEquals(intArrayOf(1, -1, 10_000, -10_000), ecg)
    }

    @Test
    fun ecg_handles_the_full_24_bit_range() {
        val body = byteArrayOf(
            0xFF.toByte(), 0xFF.toByte(), 0x7F,          // +8388607 (max positive)
            0x00, 0x00, 0x80.toByte(),                   // -8388608 (max negative)
        )
        val ecg = PmdProtocol.parseEcg(header(PmdProtocol.TYPE_ECG, 5L, 0) + body)
        assertArrayEquals(intArrayOf(8_388_607, -8_388_608), ecg)
    }

    @Test
    fun ecg_ignores_a_frame_of_the_wrong_measurement_type() {
        val body = byteArrayOf(0x01, 0x00, 0x00)
        assertEquals(0, PmdProtocol.parseEcg(header(PmdProtocol.TYPE_ACC, 5L, 0) + body).size)
    }

    // ── ACC samples ─────────────────────────────────────────────────────────

    @Test
    fun acc_decodes_three_int16_axes_little_endian() {
        val body = byteArrayOf(
            0x01, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xE8.toByte(), 0x03,  // (1, -1, 1000)
            0x00, 0x00, 0x18, 0xFC.toByte(), 0x00, 0x00,                    // (0, -1000, 0)
        )
        val acc = PmdProtocol.parseAcc(header(PmdProtocol.TYPE_ACC, 9L, 1) + body)
        assertEquals(2, acc.size)
        assertEquals(PmdProtocol.AccSample(1, -1, 1000), acc[0])
        assertEquals(PmdProtocol.AccSample(0, -1000, 0), acc[1])
    }

    // ── timestamps ──────────────────────────────────────────────────────────

    @Test
    fun sample_timestamps_back_date_from_the_last_sample() {
        // Polar stamps the LAST sample; earlier ones are one period apart before it.
        val ts = PmdProtocol.sampleTimestampsNs(lastSampleNs = 1_000_000_000L, count = 3, sampleRateHz = 130)
        val period = 1_000_000_000L / 130
        assertArrayEquals(
            longArrayOf(1_000_000_000L - 2 * period, 1_000_000_000L - period, 1_000_000_000L),
            ts,
        )
    }

    @Test
    fun single_sample_frame_is_stamped_exactly() {
        assertArrayEquals(
            longArrayOf(42L),
            PmdProtocol.sampleTimestampsNs(lastSampleNs = 42L, count = 1, sampleRateHz = 130),
        )
    }
}
