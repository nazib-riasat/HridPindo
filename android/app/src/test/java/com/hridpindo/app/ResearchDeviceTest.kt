package com.hridpindo.app

import com.hridpindo.app.data.ble.ResearchDevice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The blast-radius test. A false positive here would turn full-fidelity dataset
 * capture on for a real patient's strap, so the negative cases matter more than
 * the positive one.
 */
class ResearchDeviceTest {

    @Before fun clean() = ResearchDevice.resetPin()
    @After  fun reset() = ResearchDevice.resetPin()

    @Test
    fun extracts_the_device_id_from_the_advertised_name() {
        assertEquals("1C3E5331", ResearchDevice.deviceIdFromName("Polar H10 1C3E5331"))
        assertEquals("1C3E5331", ResearchDevice.deviceIdFromName("  Polar H10 1c3e5331  "))
    }

    @Test
    fun rejects_names_without_a_plausible_device_id() {
        assertNull(ResearchDevice.deviceIdFromName(null))
        assertNull(ResearchDevice.deviceIdFromName(""))
        assertNull(ResearchDevice.deviceIdFromName("Polar H10"))
        assertNull(ResearchDevice.deviceIdFromName("Polar"))
        assertNull(ResearchDevice.deviceIdFromName("Polar H10 ABC"))            // too short
        assertNull(ResearchDevice.deviceIdFromName("Polar H10 ABCDEFGHIJ"))     // too long
        assertNull(ResearchDevice.deviceIdFromName("Polar H10 1C3E-533"))       // not alnum
    }

    @Test
    fun matches_only_the_allowlisted_strap() {
        assertTrue(ResearchDevice.isResearchName("Polar H10 1C3E5331"))
        assertFalse(ResearchDevice.isResearchName("Polar H10 1C3E5332"))  // one digit off
        assertFalse(ResearchDevice.isResearchName("Polar H10 99999999"))
        assertFalse(ResearchDevice.isResearchName("Movesense 174630000192"))
        assertFalse(ResearchDevice.isResearchName(null))
    }

    @Test
    fun a_patient_strap_never_enables_dataset_capture() {
        assertFalse(ResearchDevice.isResearchDevice("Polar H10 44556677", "AA:BB:CC:DD:EE:FF"))
        // …and having seen it does not pin anything
        assertFalse(ResearchDevice.isResearchDevice(null, "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun pins_the_mac_so_a_reconnect_without_a_name_still_matches() {
        assertTrue(ResearchDevice.isResearchDevice("Polar H10 1C3E5331", "11:22:33:44:55:66"))
        // Android frequently hands back a null name on reconnect from cache.
        assertTrue(ResearchDevice.isResearchDevice(null, "11:22:33:44:55:66"))
    }

    @Test
    fun the_pin_does_not_leak_to_a_different_strap() {
        assertTrue(ResearchDevice.isResearchDevice("Polar H10 1C3E5331", "11:22:33:44:55:66"))
        assertFalse(ResearchDevice.isResearchDevice(null, "AA:BB:CC:DD:EE:FF"))
        assertFalse(ResearchDevice.isResearchDevice("Polar H10 44556677", "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun serial_number_confirms_independently_of_the_name() {
        assertTrue(ResearchDevice.isResearchSerial("1C3E5331"))
        assertTrue(ResearchDevice.isResearchSerial("00001C3E5331"))  // 13-digit serial ending in the id
        assertFalse(ResearchDevice.isResearchSerial("1C3E5332"))
        assertFalse(ResearchDevice.isResearchSerial(null))
    }
}
