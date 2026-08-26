package com.hridpindo.app

import com.hridpindo.app.data.ble.HrParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Defect **C41** — off-body readings were displayed and recorded.
 *
 * Taking the pod off the belt leaves it connected and transmitting, with the
 * sensor-contact bit cleared. The bit was parsed and two screens even printed
 * "No skin contact" — **beside the heart rate they were still showing**, while
 * `HrRecorder` persisted the same readings to `hr_samples`.
 *
 * Decision by the project owner (2026-08-11): suppress entirely — do not display
 * and do not record. Implemented at the source in `HrBle`, so all six consumers
 * of `samples`/`latest` inherit it rather than each having to remember.
 *
 * The suppression rule is reproduced here; `HrBle` itself needs a live
 * `BluetoothGatt` and cannot be driven from a JVM test.
 */
class NoSkinContactTest {

    /** Mirrors the guard in `HrBle`'s HR notification handler. */
    private fun suppressed(contact: Boolean?): Boolean = contact == false

    @Test
    fun a_reading_with_no_skin_contact_is_suppressed() {
        assertTrue("off-body readings must not reach the UI or the recorder",
            suppressed(false))
    }

    @Test
    fun a_reading_with_contact_is_kept() {
        assertFalse(suppressed(true))
    }

    /**
     * Unknown is not the same as absent. A strap that does not implement the
     * contact feature reports null, and suppressing those would silence every
     * such device completely.
     */
    @Test
    fun unknown_contact_is_not_suppressed() {
        assertFalse("null means the strap cannot tell us, not that it is off a body",
            suppressed(null))
    }

    /** The three flag combinations, straight from the 0x2A37 bytes. */
    @Test
    fun the_flag_byte_drives_the_decision() {
        // contact supported + detected -> keep
        val onBody = HrParser.parse(byteArrayOf(0x06, 72))
        assertNotNull(onBody)
        assertFalse(suppressed(onBody!!.sensorContact))

        // contact supported, not detected -> suppress (pod off the belt)
        val offBody = HrParser.parse(byteArrayOf(0x04, 72))
        assertNotNull(offBody)
        assertTrue(suppressed(offBody!!.sensorContact))

        // feature not supported -> unknown -> keep
        val unsupported = HrParser.parse(byteArrayOf(0x00, 72))
        assertNotNull(unsupported)
        assertNull(unsupported!!.sensorContact)
        assertFalse(suppressed(unsupported.sensorContact))
    }

    /**
     * The UI condition had to change with the behaviour: `latest` is null while
     * contact is lost, so the old `latest?.sensorContact == false` test could
     * never be true again and the warning would have vanished exactly when it was
     * needed. This pins the reasoning.
     */
    @Test
    fun the_warning_cannot_be_driven_from_a_suppressed_sample() {
        val latest: com.hridpindo.app.data.ble.HrSample? = null   // what HrBle now holds
        assertFalse(
            "the old condition is unreachable once suppression nulls `latest`",
            latest?.sensorContact == false,
        )
    }
}
