package com.hridpindo.app.data.ble

/**
 * Block 3 stage 3.2 — the on-phone **raw chunk** file format.
 *
 * Raw ECG/ACC never becomes database rows: 130 Hz × 18 h = 8.4 M samples, which
 * at ~100 B/row would be ~840 MB of Postgres for ONE wear (BLOCK3_CONTINUOUS §2).
 * It lives as binary chunk files on the phone, and a chunk is the unit of upload,
 * retry and deletion (§3).
 *
 * ### Why the header never records the sample count
 * The obvious design — write a header, append samples, then seek back and patch
 * the count at close — has a failure mode we cannot accept over an 18-hour wear:
 * a process death between the last append and the patch leaves a header that
 * *lies* about its own file. Instead the count is **derived from the file length**,
 * so the file is append-only and self-consistent at every instant. A crash
 * mid-write can only leave a partial trailing sample, which readers truncate.
 * **Worst case we lose one sample, never a chunk** — and §3.5 requires exactly
 * this kind of resumption after process death.
 *
 * ### Why samples keep the device's own encoding
 * ECG stays 3-byte signed LE µV, as the strap sends it. Re-encoding to int32
 * would inflate a wear from 25 MB to 33 MB and invalidate every figure in §2/§2.5
 * — the numbers the whole retention design rests on. Keeping the wire encoding
 * also means the archived bytes are byte-identical to what the hardware produced,
 * which is what makes the dataset (§7) and later reprocessing (§3.5) defensible.
 *
 * ### Why each chunk carries its session UUID
 * 16 bytes × ~1 080 chunks per wear is ~17 KB — nothing — and it buys a file that
 * identifies itself. Assembling an EDF+/WFDB export months later (Block 5), or
 * diagnosing a half-finished upload, is a very different job when a stray chunk
 * on disk can say which session it belongs to without its directory.
 *
 * Layout — little-endian throughout, matching the device's own encoding so the
 * pipeline never mixes byte orders:
 * ```
 *  0..3   magic "HPC1"
 *  4      format version
 *  5      channel        0 = ECG, 1 = ACC
 *  6..7   sample rate Hz            uint16
 *  8..9   bytes per sample          uint16   (3 ECG · 6 ACC)
 * 10..11  flags (reserved, 0)       uint16
 * 12..15  chunk sequence            uint32
 * 16..31  session UUID              16 raw bytes
 * 32..39  first-sample time, unix   int64  NANOSECONDS
 * 40..47  reserved (0)
 * 48..    samples
 * ```
 * The reserved fields exist so a later addition (a per-chunk checksum, say) does
 * not move any existing offset — a format change that shifts offsets silently
 * mis-reads every archived chunk that came before it.
 */
object RawChunkFormat {

    const val VERSION = 1
    const val HEADER_BYTES = 48

    const val CHANNEL_ECG = 0
    const val CHANNEL_ACC = 1

    /** ECG: 3-byte signed LE µV, exactly as PMD delivers it. */
    const val ECG_BYTES_PER_SAMPLE = 3

    /** ACC: three int16 LE axes in milli-g. */
    const val ACC_BYTES_PER_SAMPLE = 6

    private val MAGIC = byteArrayOf('H'.code.toByte(), 'P'.code.toByte(), 'C'.code.toByte(), '1'.code.toByte())

    data class Header(
        val version: Int,
        val channel: Int,
        val sampleRateHz: Int,
        val bytesPerSample: Int,
        val chunkSeq: Int,
        val sessionId: String,
        val tStartUnixNs: Long,
    )

    fun bytesPerSample(channel: Int): Int =
        if (channel == CHANNEL_ACC) ACC_BYTES_PER_SAMPLE else ECG_BYTES_PER_SAMPLE

    // ── header ──────────────────────────────────────────────────────────────

    fun header(channel: Int, sampleRateHz: Int, chunkSeq: Int, sessionId: String, tStartUnixNs: Long): ByteArray {
        val b = ByteArray(HEADER_BYTES)
        MAGIC.copyInto(b, 0)
        b[4] = VERSION.toByte()
        b[5] = channel.toByte()
        putU16(b, 6, sampleRateHz)
        putU16(b, 8, bytesPerSample(channel))
        putU16(b, 10, 0)                       // flags
        putU32(b, 12, chunkSeq)
        (uuidToBytes(sessionId) ?: ByteArray(16)).copyInto(b, 16)
        putI64(b, 32, tStartUnixNs)
        return b
    }

    /** null when the bytes are not one of our chunks, or are a version we cannot read. */
    fun parseHeader(bytes: ByteArray): Header? {
        if (bytes.size < HEADER_BYTES) return null
        for (i in MAGIC.indices) if (bytes[i] != MAGIC[i]) return null
        val version = bytes[4].toInt() and 0xFF
        if (version != VERSION) return null
        return Header(
            version = version,
            channel = bytes[5].toInt() and 0xFF,
            sampleRateHz = getU16(bytes, 6),
            bytesPerSample = getU16(bytes, 8),
            chunkSeq = getU32(bytes, 12),
            sessionId = bytesToUuid(bytes, 16),
            tStartUnixNs = getI64(bytes, 32),
        )
    }

    /**
     * Samples actually present, from the file's length. A partial trailing sample
     * — the signature of a crash mid-append — is truncated rather than decoded
     * into a garbage value, because a plausible-looking wrong sample in a
     * measurement archive is worse than a missing one.
     */
    fun sampleCount(fileLengthBytes: Long, bytesPerSample: Int): Int {
        if (bytesPerSample <= 0 || fileLengthBytes <= HEADER_BYTES) return 0
        return ((fileLengthBytes - HEADER_BYTES) / bytesPerSample).toInt()
    }

    /** Duration a chunk of [sampleCount] samples covers, in nanoseconds. */
    fun durationNs(sampleCount: Int, sampleRateHz: Int): Long =
        if (sampleRateHz <= 0) 0L else sampleCount.toLong() * 1_000_000_000L / sampleRateHz

    // ── samples ─────────────────────────────────────────────────────────────

    /**
     * Values are clamped to the 24-bit range rather than rejected: capture must
     * never throw on a surprising sample — losing the rest of a wear to one bad
     * value would be a far worse outcome than one clipped µV reading.
     */
    fun encodeEcg(samples: IntArray): ByteArray {
        val out = ByteArray(samples.size * ECG_BYTES_PER_SAMPLE)
        var o = 0
        for (s in samples) {
            val v = s.coerceIn(-8_388_608, 8_388_607)
            out[o] = (v and 0xFF).toByte()
            out[o + 1] = ((v shr 8) and 0xFF).toByte()
            out[o + 2] = ((v shr 16) and 0xFF).toByte()
            o += 3
        }
        return out
    }

    fun decodeEcg(payload: ByteArray, offset: Int = 0, lengthBytes: Int = payload.size - offset): IntArray {
        val n = lengthBytes / ECG_BYTES_PER_SAMPLE
        if (n <= 0) return IntArray(0)
        val out = IntArray(n)
        var o = offset
        for (i in 0 until n) {
            val v = (payload[o].toInt() and 0xFF) or
                ((payload[o + 1].toInt() and 0xFF) shl 8) or
                ((payload[o + 2].toInt() and 0xFF) shl 16)
            out[i] = if (v and 0x800000 != 0) v or 0xFF000000.toInt() else v
            o += 3
        }
        return out
    }

    fun encodeAcc(samples: List<PmdProtocol.AccSample>): ByteArray {
        val out = ByteArray(samples.size * ACC_BYTES_PER_SAMPLE)
        var o = 0
        for (s in samples) {
            putI16(out, o, s.x); putI16(out, o + 2, s.y); putI16(out, o + 4, s.z)
            o += 6
        }
        return out
    }

    fun decodeAcc(payload: ByteArray, offset: Int = 0, lengthBytes: Int = payload.size - offset): List<PmdProtocol.AccSample> {
        val n = lengthBytes / ACC_BYTES_PER_SAMPLE
        if (n <= 0) return emptyList()
        val out = ArrayList<PmdProtocol.AccSample>(n)
        var o = offset
        for (i in 0 until n) {
            out.add(PmdProtocol.AccSample(getI16(payload, o), getI16(payload, o + 2), getI16(payload, o + 4)))
            o += 6
        }
        return out
    }

    // ── UUID ⇄ bytes (no java.util.UUID in commonMain) ───────────────────────

    /** Canonical `8-4-4-4-12` hex → 16 bytes; null if it isn't a UUID. */
    fun uuidToBytes(uuid: String): ByteArray? {
        val hex = uuid.replace("-", "")
        if (hex.length != 32) return null
        val out = ByteArray(16)
        for (i in 0 until 16) {
            val v = hex.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
            out[i] = v.toByte()
        }
        return out
    }

    fun bytesToUuid(b: ByteArray, offset: Int): String {
        val sb = StringBuilder(36)
        for (i in 0 until 16) {
            if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
            val v = b[offset + i].toInt() and 0xFF
            sb.append(HEX[v shr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX = "0123456789abcdef"

    // ── little-endian primitives ────────────────────────────────────────────

    private fun putU16(b: ByteArray, o: Int, v: Int) {
        b[o] = (v and 0xFF).toByte(); b[o + 1] = ((v shr 8) and 0xFF).toByte()
    }

    private fun putI16(b: ByteArray, o: Int, v: Int) = putU16(b, o, v.coerceIn(-32_768, 32_767) and 0xFFFF)

    private fun putU32(b: ByteArray, o: Int, v: Int) {
        for (i in 0 until 4) b[o + i] = ((v shr (8 * i)) and 0xFF).toByte()
    }

    private fun putI64(b: ByteArray, o: Int, v: Long) {
        for (i in 0 until 8) b[o + i] = ((v shr (8 * i)) and 0xFF).toByte()
    }

    private fun getU16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun getI16(b: ByteArray, o: Int): Int = getU16(b, o).toShort().toInt()

    private fun getU32(b: ByteArray, o: Int): Int {
        var v = 0
        for (i in 3 downTo 0) v = (v shl 8) or (b[o + i].toInt() and 0xFF)
        return v
    }

    private fun getI64(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
        return v
    }
}
