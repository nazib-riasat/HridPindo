package com.hridpindo.app

import com.hridpindo.app.data.ble.HrParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hand-built GATT Heart Rate Measurement packets against the Bluetooth SIG layout. */
class HrParserTest {

    @Test
    fun parses_uint8_hr_no_extras() {
        // flags 0x00: uint8 HR, no contact, no energy, no RR
        val m = HrParser.parse(byteArrayOf(0x00, 72))!!
        assertEquals(72, m.hr)
        assertTrue(m.rrMs.isEmpty())
        assertEquals(false, m.sensorContactSupported)
        assertNull(m.sensorContact)
        assertNull(m.energyKj)
    }

    @Test
    fun parses_uint16_hr() {
        // flags 0x01: uint16 HR little-endian = 0x0120 = 288 (device max sanity is caller's job)
        val m = HrParser.parse(byteArrayOf(0x01, 0x20, 0x01))!!
        assertEquals(288, m.hr)
    }

    @Test
    fun parses_rr_intervals_in_1024ths() {
        // flags 0x10: RR present. One RR of 1024/1024 s = 1000 ms.
        val m = HrParser.parse(byteArrayOf(0x10, 60, 0x00, 0x04))!!
        assertEquals(60, m.hr)
        assertEquals(1, m.rrMs.size)
        assertEquals(1000.0, m.rrMs[0], 0.01)
    }

    @Test
    fun parses_multiple_rr_intervals() {
        // Two RRs: 819 (~800 ms) and 850 (~830 ms) in 1/1024 s units.
        // 819 = 0x0333 → LE 0x33,0x03 ; 850 = 0x0352 → LE 0x52,0x03
        val m = HrParser.parse(byteArrayOf(0x10, 75, 0x33, 0x03, 0x52, 0x03))!!
        assertEquals(2, m.rrMs.size)
        assertEquals(819 * 1000.0 / 1024.0, m.rrMs[0], 0.01)
        assertEquals(850 * 1000.0 / 1024.0, m.rrMs[1], 0.01)
    }

    @Test
    fun parses_sensor_contact_bits() {
        // flags 0x06: contact supported (bit2) + detected (bit1)
        val on = HrParser.parse(byteArrayOf(0x06, 80))!!
        assertEquals(true, on.sensorContactSupported)
        assertEquals(true, on.sensorContact)
        // flags 0x04: supported but NOT detected
        val off = HrParser.parse(byteArrayOf(0x04, 80))!!
        assertEquals(false, off.sensorContact)
    }

    @Test
    fun parses_energy_then_rr() {
        // flags 0x18: energy (uint16) + RR. energy = 300 kJ → LE 0x2C,0x01; RR 512 → 500 ms.
        val m = HrParser.parse(byteArrayOf(0x18, 90, 0x2C, 0x01, 0x00, 0x02))!!
        assertEquals(90, m.hr)
        assertEquals(300, m.energyKj)
        assertEquals(1, m.rrMs.size)
        assertEquals(500.0, m.rrMs[0], 0.01)
    }

    @Test
    fun rejects_truncated_packets() {
        assertNull(HrParser.parse(byteArrayOf()))
        assertNull(HrParser.parse(byteArrayOf(0x01, 0x20))) // uint16 HR missing its high byte
    }
}
