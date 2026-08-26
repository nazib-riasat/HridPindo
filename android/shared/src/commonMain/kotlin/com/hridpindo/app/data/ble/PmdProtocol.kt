package com.hridpindo.app.data.ble

/**
 * Polar Measurement Data (PMD) — the vendor service that carries raw ECG and
 * accelerometer, neither of which the standard GATT Heart Rate profile exposes.
 *
 * Pure parsing/encoding: no Bluetooth types, no platform APIs, so it is unit
 * testable on the JVM and ports to iOS unchanged (Block 3 §7).
 *
 * ⚠️ Scope discipline (BLOCK3_CONTINUOUS §6): this file MOVES SAMPLES. It does
 * not interpret them. No rhythm classification, no "abnormal" anything, here or
 * downstream — we capture the evidence base; we do not make clinical claims.
 *
 * Protocol verified 2026-07-24 against Polar's SDK documentation and working
 * third-party implementations. Frame layout:
 *
 *   [0]      measurement type   (0x00 ECG, 0x02 ACC)
 *   [1..8]   timestamp, uint64 little-endian, NANOSECONDS, epoch 2000-01-01
 *   [9]      frame type         (0 / 1 = uncompressed; 0x80+ = delta-compressed)
 *   [10..]   samples
 *
 * ECG sample = 3 bytes, signed little-endian, microvolts.
 * ACC sample = 3 × int16 little-endian (x, y, z) in milli-g at frame type 1.
 */
object PmdProtocol {

    // ── Service / characteristics ───────────────────────────────────────────
    const val SERVICE_UUID = "FB005C80-02E7-F387-1CAD-8ACD2D8DF0C8"
    const val CONTROL_UUID = "FB005C81-02E7-F387-1CAD-8ACD2D8DF0C8"
    const val DATA_UUID    = "FB005C82-02E7-F387-1CAD-8ACD2D8DF0C8"

    // ── Measurement types ───────────────────────────────────────────────────
    const val TYPE_ECG = 0x00
    const val TYPE_ACC = 0x02

    // ── Control-point opcodes ───────────────────────────────────────────────
    private const val OP_GET_SETTINGS = 0x01
    private const val OP_START = 0x02
    private const val OP_STOP  = 0x03

    /** Nanoseconds between the Unix epoch and Polar's 2000-01-01 epoch. */
    const val POLAR_EPOCH_OFFSET_NS = 946_684_800_000_000_000L

    // ── Setting identifiers, and how a setting is encoded ───────────────────
    private const val SET_SAMPLE_RATE = 0x00
    private const val SET_RESOLUTION  = 0x01
    private const val SET_RANGE       = 0x02

    /**
     * One setting on the control point is **exactly four bytes**:
     * `type (1) · item count (1) · value (2, uint16 little-endian)`.
     *
     * ⚠️ Getting this wrong does not fail loudly: an extra byte per setting makes
     * the strap read the rate as `0x8200` = 33280 Hz, so it rejects the whole
     * START and simply never streams. Verified 2026-07-25 against Polar's own H10
     * documentation and independent working clients (Polar2LSL, polar-h10-ecg),
     * all of which emit the same 4-byte form.
     */
    private fun setting(type: Int, value: Int): ByteArray =
        byteArrayOf(type.toByte(), 0x01, lo(value), hi(value))

    /**
     * ECG at 130 Hz, 14-bit — the only combination the H10 supports, so it is
     * fixed rather than parameterised.
     * `02 00 | 00 01 82 00 | 01 01 0E 00`
     *  start ECG | setting 0 (rate) ×1 = 130 | setting 1 (resolution) ×1 = 14
     */
    fun startEcgCommand(): ByteArray =
        byteArrayOf(OP_START.toByte(), TYPE_ECG.toByte()) +
            setting(SET_SAMPLE_RATE, 130) +
            setting(SET_RESOLUTION, 14)

    /**
     * Accelerometer, 16-bit, at [sampleRateHz] (25/50/100/200) and ±[rangeG] g
     * (2/4/8).
     * `02 02 | 00 01 <rate LE> | 01 01 10 00 | 02 01 <range LE>`
     *
     * Defaults chosen in BLOCK3_CONTINUOUS §1.6, not by convention:
     *  - **25 Hz** — 200 Hz costs 78 MB per 18-hour wear against 10 MB, and the
     *    reason we want ACC at all (posture, activity, exertion context) does not
     *    need 200 Hz.
     *  - **±4 g** — a chest-mounted sensor on a rehab patient never reaches 8 g;
     *    halving the range doubles resolution over the range that actually occurs.
     *
     * The defaults live in `Tuning` so the capture planner's size arithmetic and
     * the bytes actually sent to the strap can never disagree — two copies of
     * "25 Hz" is exactly the drift that produces an estimate for one rate and a
     * recording at another.
     */
    fun startAccCommand(
        sampleRateHz: Int = com.hridpindo.app.data.Tuning.ACC_RATE_HZ,
        rangeG: Int = com.hridpindo.app.data.Tuning.ACC_RANGE_G,
    ): ByteArray {
        require(sampleRateHz in intArrayOf(25, 50, 100, 200)) { "unsupported ACC rate: $sampleRateHz" }
        require(rangeG in intArrayOf(2, 4, 8)) { "unsupported ACC range: ±${rangeG}g" }
        return byteArrayOf(OP_START.toByte(), TYPE_ACC.toByte()) +
            setting(SET_SAMPLE_RATE, sampleRateHz) +
            setting(SET_RESOLUTION, 16) +
            setting(SET_RANGE, rangeG)
    }

    fun stopCommand(measurementType: Int): ByteArray =
        byteArrayOf(OP_STOP.toByte(), measurementType.toByte())

    fun getSettingsCommand(measurementType: Int): ByteArray =
        byteArrayOf(OP_GET_SETTINGS.toByte(), measurementType.toByte())

    private fun lo(v: Int): Byte = (v and 0xFF).toByte()
    private fun hi(v: Int): Byte = ((v shr 8) and 0xFF).toByte()

    // ── Control-point responses ─────────────────────────────────────────────

    /** First byte of every control-point indication. */
    const val CONTROL_RESPONSE_CODE = 0xF0

    /**
     * The strap's answer to a START/STOP. **Reading this is not optional.**
     *
     * A rejected command produces no stream and no exception — the app simply
     * sits there receiving nothing, which is precisely the shape C12 would have
     * taken on hardware (a mis-encoded rate → `INVALID_PARAMETER` → silence).
     * Surfacing the error code turns an afternoon of "why is there no ECG" into a
     * one-line log, and it is the same lesson as C11: never swallow the reason.
     *
     * Layout: `F0 <opcode> <measurement type> <error code> <more>`.
     */
    data class ControlResponse(val opcode: Int, val measurementType: Int, val errorCode: Int) {
        val isSuccess: Boolean get() = errorCode == 0
        val message: String get() = describeError(errorCode)
    }

    fun parseControlResponse(frame: ByteArray): ControlResponse? {
        if (frame.size < 4) return null
        if ((frame[0].toInt() and 0xFF) != CONTROL_RESPONSE_CODE) return null
        return ControlResponse(
            opcode = frame[1].toInt() and 0xFF,
            measurementType = frame[2].toInt() and 0xFF,
            errorCode = frame[3].toInt() and 0xFF,
        )
    }

    /** Names follow Polar's PMD error enum; unknown codes are reported as numbers
     *  rather than guessed at. */
    fun describeError(code: Int): String = when (code) {
        0 -> "success"
        1 -> "invalid op code"
        2 -> "invalid measurement type"
        3 -> "not supported"
        4 -> "invalid length"
        5 -> "invalid parameter"          // ← a mis-encoded setting lands here
        6 -> "already in state"
        7 -> "invalid resolution"
        8 -> "invalid sample rate"
        9 -> "invalid range"
        10 -> "invalid MTU"
        11 -> "invalid number of channels"
        12 -> "invalid state"
        13 -> "device in charger"
        else -> "PMD error $code"
    }

    // ── Frames ──────────────────────────────────────────────────────────────

    /** Header common to every PMD data notification. */
    data class Header(
        val measurementType: Int,
        /** Sensor clock, nanoseconds since 2000-01-01. */
        val timestampNs: Long,
        val frameType: Int,
    ) {
        /** Nanoseconds since the Unix epoch — what we actually store. */
        val unixNs: Long get() = timestampNs + POLAR_EPOCH_OFFSET_NS
        /** Delta-compressed frames exist on newer firmware; we must detect, not assume. */
        val isCompressed: Boolean get() = (frameType and 0x80) != 0
    }

    /** Minimum bytes for a header + at least one sample. */
    private const val HEADER_LEN = 10

    fun parseHeader(frame: ByteArray): Header? {
        if (frame.size < HEADER_LEN) return null
        var ts = 0L
        for (i in 8 downTo 1) ts = (ts shl 8) or (frame[i].toLong() and 0xFF)
        return Header(frame[0].toInt() and 0xFF, ts, frame[9].toInt() and 0xFF)
    }

    /**
     * ECG samples in microvolts. Returns an empty array for a compressed frame
     * rather than emitting garbage — the caller logs and skips it.
     */
    fun parseEcg(frame: ByteArray): IntArray {
        val h = parseHeader(frame) ?: return IntArray(0)
        if (h.measurementType != TYPE_ECG || h.isCompressed) return IntArray(0)
        val n = (frame.size - HEADER_LEN) / 3
        if (n <= 0) return IntArray(0)
        val out = IntArray(n)
        var o = HEADER_LEN
        for (i in 0 until n) {
            out[i] = int24Le(frame, o)
            o += 3
        }
        return out
    }

    /** One tri-axial accelerometer sample, milli-g. */
    data class AccSample(val x: Int, val y: Int, val z: Int)

    fun parseAcc(frame: ByteArray): List<AccSample> {
        val h = parseHeader(frame) ?: return emptyList()
        if (h.measurementType != TYPE_ACC || h.isCompressed) return emptyList()
        val n = (frame.size - HEADER_LEN) / 6
        if (n <= 0) return emptyList()
        val out = ArrayList<AccSample>(n)
        var o = HEADER_LEN
        for (i in 0 until n) {
            out.add(AccSample(int16Le(frame, o), int16Le(frame, o + 2), int16Le(frame, o + 4)))
            o += 6
        }
        return out
    }

    /**
     * Per-sample timestamps. The frame header carries the time of the LAST
     * sample (Polar's convention), so earlier samples are back-dated by the
     * sampling period — getting this backwards would skew every alignment
     * against the phone's PPG in the research grid.
     */
    fun sampleTimestampsNs(lastSampleNs: Long, count: Int, sampleRateHz: Int): LongArray {
        val periodNs = 1_000_000_000L / sampleRateHz
        return LongArray(count) { i -> lastSampleNs - (count - 1 - i) * periodNs }
    }

    /** 3-byte signed little-endian (two's complement). */
    private fun int24Le(b: ByteArray, off: Int): Int {
        val v = (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16)
        return if (v and 0x800000 != 0) v or 0xFF000000.toInt() else v
    }

    /** 2-byte signed little-endian. */
    private fun int16Le(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)).toShort().toInt()
}
