package com.hridpindo.app.data.ble

/**
 * Parser for the standard BLE GATT **Heart Rate Measurement** characteristic
 * (0x2A37, Heart Rate Service 0x180D) — the vendor-neutral path of plan §4.1.
 * The Polar H10, Movesense HR+, and every compliant strap speak this, so basic
 * HR + R-R needs no vendor SDK. Pure Kotlin: unit-tested against hand-built
 * packets. R-R intervals arrive in 1/1024-second units and are ECG-derived
 * beat times on the H10 (the research label source — RESEARCH_PROTOCOL.md).
 *
 * Packet layout (Bluetooth SIG GATT spec):
 *   byte0   flags — bit0: HR is uint16 (else uint8)
 *                   bit1: sensor contact detected   bit2: contact feature supported
 *                   bit3: energy expended (uint16 kJ) present
 *                   bit4: R-R intervals present (uint16 × n, 1/1024 s each)
 *   then HR (1 or 2 bytes LE), optional energy (2), then R-Rs to the end.
 */
data class HrMeasurement(
    val hr: Int,
    /** R-R intervals in milliseconds (0..n per notification). */
    val rrMs: List<Double>,
    val sensorContactSupported: Boolean,
    /** null when the strap doesn't report contact. */
    val sensorContact: Boolean?,
    /** Energy expended in kJ, when present. */
    val energyKj: Int?,
)

object HrParser {

    fun parse(data: ByteArray): HrMeasurement? {
        if (data.isEmpty()) return null
        val flags = data[0].toInt() and 0xFF
        val hr16 = flags and 0x01 != 0
        val contactSupported = flags and 0x04 != 0
        val contactDetected = if (contactSupported) (flags and 0x02 != 0) else null
        val energyPresent = flags and 0x08 != 0
        val rrPresent = flags and 0x10 != 0

        var i = 1
        fun u8(): Int? = data.getOrNull(i)?.let { i += 1; it.toInt() and 0xFF }
        fun u16(): Int? {
            val lo = data.getOrNull(i) ?: return null
            val hi = data.getOrNull(i + 1) ?: return null
            i += 2
            return (lo.toInt() and 0xFF) or ((hi.toInt() and 0xFF) shl 8)
        }

        val hr = (if (hr16) u16() else u8()) ?: return null
        val energy = if (energyPresent) u16() else null
        val rrs = mutableListOf<Double>()
        if (rrPresent) {
            while (i + 1 < data.size) {
                val rr = u16() ?: break
                rrs.add(rr * 1000.0 / 1024.0) // 1/1024 s → ms
            }
        }
        return HrMeasurement(hr, rrs, contactSupported, contactDetected, energy)
    }
}
