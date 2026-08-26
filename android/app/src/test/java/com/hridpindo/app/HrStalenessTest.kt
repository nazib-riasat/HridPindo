package com.hridpindo.app

import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.ble.HrParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Defect **C42** — a heart rate that stopped arriving kept being displayed.
 *
 * The Polar H10's pod carries the battery, the electronics and the radio; the
 * belt is only a pair of electrodes. **Taking the pod off the belt does not
 * disconnect it** — the BLE link stays up with nothing to measure, so
 * notifications simply stop. No disconnect, no error, no timeout.
 *
 * `HrBle.latest` is a `StateFlow` and held its last value indefinitely, so the
 * app went on painting a real heart rate — frozen at the instant of detachment —
 * for as long as anyone looked at it. Found on the strap 2026-08-11 by the
 * project owner, who asked the right question: why is it showing 100 bpm instead
 * of saying it is no longer connected?
 *
 * Related and separate: **C41**, the sensor-contact bit is parsed and then
 * ignored by every consumer, and is not persisted at all.
 */
class HrStalenessTest {

    /** Mirrors the watchdog decision in `HrBle.armStaleWatchdog`. */
    private fun isStale(lastSampleMs: Long, nowMs: Long): Boolean =
        nowMs - lastSampleMs >= Tuning.HR_STALE_AFTER_SEC * 1000L

    @Test
    fun a_fresh_reading_is_shown() {
        val t = 1_700_000_000_000L
        assertFalse(isStale(t, t + 1_000))
    }

    @Test
    fun a_reading_older_than_the_window_is_expired() {
        val t = 1_700_000_000_000L
        assertTrue(isStale(t, t + Tuning.HR_STALE_AFTER_SEC * 1000L))
        assertTrue("a minute of silence must not still show a rate",
            isStale(t, t + 60_000))
    }

    /** The strap sends about once a second, so the window must comfortably
     *  exceed one interval or normal jitter would blank the display. */
    @Test
    fun the_window_is_longer_than_the_straps_own_cadence() {
        assertTrue("HR_STALE_AFTER_SEC=${Tuning.HR_STALE_AFTER_SEC} is too tight for a ~1 Hz strap",
            Tuning.HR_STALE_AFTER_SEC >= 5)
        assertTrue("a stale reading must not survive a minute",
            Tuning.HR_STALE_AFTER_SEC <= 30)
    }

    /**
     * C41 — the contact bit IS parsed correctly. It is the consumers that ignore
     * it. This pins the parse so that when contact handling is wired up, the
     * input to it is known good.
     */
    @Test
    fun contact_bits_are_parsed_from_the_flags_byte() {
        // flags bit0=0 (uint8 HR), bit1=contact detected, bit2=contact supported
        val supportedAndDetected = HrParser.parse(byteArrayOf(0x06, 70))
        assertNotNull(supportedAndDetected)
        assertTrue(supportedAndDetected!!.sensorContactSupported)
        assertEquals(true, supportedAndDetected.sensorContact)

        // supported, NOT detected — the pod off the belt case
        val supportedNotDetected = HrParser.parse(byteArrayOf(0x04, 70))
        assertNotNull(supportedNotDetected)
        assertTrue(supportedNotDetected!!.sensorContactSupported)
        assertEquals(
            "a strap reporting no skin contact must parse as contact=false",
            false, supportedNotDetected.sensorContact,
        )

        // feature unsupported -> null, which is "unknown", not "no contact"
        val unsupported = HrParser.parse(byteArrayOf(0x00, 70))
        assertNotNull(unsupported)
        assertFalse(unsupported!!.sensorContactSupported)
        assertNull(unsupported.sensorContact)
    }
}
