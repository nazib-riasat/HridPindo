package com.hridpindo.app

import com.hridpindo.app.data.ble.PmdProtocol
import com.hridpindo.app.data.ble.RawChunkFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Block 3.2 — the raw chunk file format.
 *
 * These files are the archive: a decoding error here is not a crash, it is a
 * plausible-looking wrong waveform months after the wear, with the original bytes
 * long deleted. So the tests are written against the layout documented in
 * `RawChunkFormat`'s header comment, and they check the crash-recovery properties
 * the format exists to provide.
 */
class RawChunkFormatTest {

    private val session = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"

    // ── header ──────────────────────────────────────────────────────────────

    @Test
    fun header_round_trips_every_field() {
        val h = RawChunkFormat.header(
            channel = RawChunkFormat.CHANNEL_ECG,
            sampleRateHz = 130,
            chunkSeq = 17,
            sessionId = session,
            tStartUnixNs = 1_753_000_000_123_456_789L,
        )
        assertEquals(RawChunkFormat.HEADER_BYTES, h.size)
        val p = RawChunkFormat.parseHeader(h)!!
        assertEquals(RawChunkFormat.VERSION, p.version)
        assertEquals(RawChunkFormat.CHANNEL_ECG, p.channel)
        assertEquals(130, p.sampleRateHz)
        assertEquals(RawChunkFormat.ECG_BYTES_PER_SAMPLE, p.bytesPerSample)
        assertEquals(17, p.chunkSeq)
        assertEquals(session, p.sessionId)
        assertEquals(1_753_000_000_123_456_789L, p.tStartUnixNs)
    }

    @Test
    fun acc_header_declares_six_bytes_per_sample() {
        val h = RawChunkFormat.header(RawChunkFormat.CHANNEL_ACC, 25, 0, session, 0L)
        assertEquals(RawChunkFormat.ACC_BYTES_PER_SAMPLE, RawChunkFormat.parseHeader(h)!!.bytesPerSample)
    }

    @Test
    fun a_foreign_or_truncated_file_is_rejected_not_guessed_at() {
        assertNull(RawChunkFormat.parseHeader(ByteArray(10)))
        assertNull(RawChunkFormat.parseHeader(ByteArray(RawChunkFormat.HEADER_BYTES)))  // no magic
        val wrongVersion = RawChunkFormat.header(0, 130, 0, session, 0L).also { it[4] = 9 }
        assertNull(RawChunkFormat.parseHeader(wrongVersion))
    }

    // ── the crash-recovery property the format exists for ───────────────────

    @Test
    fun sample_count_comes_from_file_length_so_the_header_never_needs_rewriting() {
        val n = 260
        val len = (RawChunkFormat.HEADER_BYTES + n * RawChunkFormat.ECG_BYTES_PER_SAMPLE).toLong()
        assertEquals(n, RawChunkFormat.sampleCount(len, RawChunkFormat.ECG_BYTES_PER_SAMPLE))
    }

    @Test
    fun a_partial_trailing_sample_is_truncated_not_decoded_into_garbage() {
        // Process death mid-append: two whole samples plus two stray bytes.
        val len = (RawChunkFormat.HEADER_BYTES + 2 * 3 + 2).toLong()
        assertEquals(2, RawChunkFormat.sampleCount(len, RawChunkFormat.ECG_BYTES_PER_SAMPLE))
    }

    @Test
    fun a_header_only_or_empty_file_has_no_samples() {
        assertEquals(0, RawChunkFormat.sampleCount(RawChunkFormat.HEADER_BYTES.toLong(), 3))
        assertEquals(0, RawChunkFormat.sampleCount(0L, 3))
        assertEquals(0, RawChunkFormat.sampleCount(20L, 3))    // died before the header landed
    }

    @Test
    fun duration_follows_the_sample_rate() {
        assertEquals(1_000_000_000L, RawChunkFormat.durationNs(130, 130))
        assertEquals(60_000_000_000L, RawChunkFormat.durationNs(130 * 60, 130))
        assertEquals(0L, RawChunkFormat.durationNs(100, 0))
    }

    // ── ECG samples ─────────────────────────────────────────────────────────

    @Test
    fun ecg_round_trips_including_negatives_and_the_full_range() {
        val samples = intArrayOf(0, 1, -1, 10_000, -10_000, 8_388_607, -8_388_608)
        val bytes = RawChunkFormat.encodeEcg(samples)
        assertEquals(samples.size * 3, bytes.size)
        assertArrayEquals(samples, RawChunkFormat.decodeEcg(bytes))
    }

    /** The encoding must stay byte-identical to what PMD delivered (provenance). */
    @Test
    fun ecg_bytes_match_the_wire_encoding_the_strap_sent() {
        val frameBody = byteArrayOf(
            0x01, 0x00, 0x00,                                   // +1
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),        // -1
            0x10, 0x27, 0x00,                                   // +10000
        )
        val header = ByteArray(10).also { it[0] = PmdProtocol.TYPE_ECG.toByte() }
        val decodedFromStrap = PmdProtocol.parseEcg(header + frameBody)
        assertArrayEquals(frameBody, RawChunkFormat.encodeEcg(decodedFromStrap))
    }

    @Test
    fun an_out_of_range_sample_is_clamped_rather_than_ending_the_wear() {
        val bytes = RawChunkFormat.encodeEcg(intArrayOf(Int.MAX_VALUE, Int.MIN_VALUE))
        assertArrayEquals(intArrayOf(8_388_607, -8_388_608), RawChunkFormat.decodeEcg(bytes))
    }

    @Test
    fun decoding_ignores_a_trailing_partial_sample() {
        val bytes = RawChunkFormat.encodeEcg(intArrayOf(5, 6)) + byteArrayOf(0x7F, 0x00)
        assertArrayEquals(intArrayOf(5, 6), RawChunkFormat.decodeEcg(bytes))
    }

    // ── ACC samples ─────────────────────────────────────────────────────────

    @Test
    fun acc_round_trips_three_axes() {
        val samples = listOf(
            PmdProtocol.AccSample(1, -1, 1000),
            PmdProtocol.AccSample(0, -1000, 0),
            PmdProtocol.AccSample(32_767, -32_768, 15),
        )
        val bytes = RawChunkFormat.encodeAcc(samples)
        assertEquals(samples.size * 6, bytes.size)
        assertEquals(samples, RawChunkFormat.decodeAcc(bytes))
    }

    // ── session identity ────────────────────────────────────────────────────

    @Test
    fun a_stray_chunk_can_still_name_its_session() {
        val bytes = RawChunkFormat.uuidToBytes(session)!!
        assertEquals(16, bytes.size)
        assertEquals(session, RawChunkFormat.bytesToUuid(bytes, 0))
    }

    @Test
    fun a_malformed_uuid_is_rejected() {
        assertNull(RawChunkFormat.uuidToBytes("not-a-uuid"))
        assertNull(RawChunkFormat.uuidToBytes(""))
        assertNull(RawChunkFormat.uuidToBytes("3f2504e0-4f89-41d3-9a0c-0305e82c33zz"))
    }

    @Test
    fun two_sessions_do_not_collide_in_the_header() {
        val other = "0305e82c-3301-41d3-9a0c-3f2504e04f89"
        val a = RawChunkFormat.parseHeader(RawChunkFormat.header(0, 130, 0, session, 0L))!!
        val b = RawChunkFormat.parseHeader(RawChunkFormat.header(0, 130, 0, other, 0L))!!
        assertNotEquals(a.sessionId, b.sessionId)
        assertEquals(other, b.sessionId)
    }
}
