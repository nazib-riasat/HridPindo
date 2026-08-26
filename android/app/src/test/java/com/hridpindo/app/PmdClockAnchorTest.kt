package com.hridpindo.app

import com.hridpindo.app.data.ble.PmdClockAnchor
import com.hridpindo.app.data.ble.PmdProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Block 3.2 — anchoring the strap's clock to the phone's (IMPROVEMENTS C18).
 *
 * The numbers here are the real ones from the failure: a strap that stamped
 * frames **2019-01-01** while the phone said **2026-07-26**, which put every
 * chunk 7.5 years in the past and made a doctor's request match nothing.
 */
class PmdClockAnchorTest {

    /** Real values observed on device. */
    private val strapNs = 1_546_301_890_696_182_128L   // 2019-01-01, the strap's idea
    private val phoneNs = 1_785_066_180_061_926_252L   // 2026-07-26, the truth

    @Test
    fun a_wrong_strap_clock_is_corrected_onto_the_phone_timeline() {
        val offset = PmdClockAnchor.offsetNs(strapNs, phoneNs)
        assertEquals(phoneNs, PmdClockAnchor.correct(strapNs, offset))
    }

    @Test
    fun the_seven_year_error_that_actually_happened_is_detected() {
        assertTrue(PmdClockAnchor.isImplausible(strapNs, phoneNs))
        val years = PmdClockAnchor.driftSeconds(strapNs, phoneNs) / (365.25 * 86_400)
        assertEquals(7.57, years, 0.05)
    }

    @Test
    fun ordinary_ble_delivery_delay_is_not_treated_as_a_broken_clock() {
        // A frame delivered 40 ms late is normal and must not raise the warning.
        val late = phoneNs - 40_000_000L
        assertFalse(PmdClockAnchor.isImplausible(late, phoneNs))
    }

    /**
     * The property that makes this an *anchor* and not a replacement: one offset
     * per session, so the strap's own spacing between samples survives untouched.
     * Recomputing per frame would stir BLE jitter into the sample times.
     */
    @Test
    fun one_offset_preserves_the_straps_relative_spacing_exactly() {
        val offset = PmdClockAnchor.offsetNs(strapNs, phoneNs)
        // Two frames one second apart on the strap's clock…
        val frame2 = strapNs + 1_000_000_000L
        val c1 = PmdClockAnchor.correct(strapNs, offset)
        val c2 = PmdClockAnchor.correct(frame2, offset)
        // …stay exactly one second apart after correction.
        assertEquals(1_000_000_000L, c2 - c1)
    }

    @Test
    fun corrected_frames_still_back_date_their_samples_correctly() {
        val offset = PmdClockAnchor.offsetNs(strapNs, phoneNs)
        val anchoredLast = PmdClockAnchor.correct(strapNs, offset)
        val ts = PmdProtocol.sampleTimestampsNs(anchoredLast, count = 3, sampleRateHz = 130)
        val period = 1_000_000_000L / 130
        assertEquals(anchoredLast, ts.last())                    // header stamps the LAST sample
        assertEquals(anchoredLast - 2 * period, ts.first())
    }

    /**
     * The end-to-end consequence: after anchoring, a chunk's start time lands in
     * the window a doctor would actually ask about. Before the fix this was the
     * failure — the request said 2026, the chunk claimed 2019, nothing matched,
     * and the phone reported "no raw retained for that window" while holding it.
     */
    @Test
    fun an_anchored_chunk_falls_inside_a_request_window_for_today() {
        val offset = PmdClockAnchor.offsetNs(strapNs, phoneNs)
        val chunkStartMs = PmdClockAnchor.correct(strapNs, offset) / 1_000_000L
        val requestFrom = phoneNs / 1_000_000L - 3_600_000L   // an hour ago
        val requestTo = phoneNs / 1_000_000L + 3_600_000L     // an hour ahead
        assertTrue(chunkStartMs in requestFrom..requestTo)

        // …and without the anchor it does not, which is exactly what went wrong.
        val uncorrectedMs = strapNs / 1_000_000L
        assertFalse(uncorrectedMs in requestFrom..requestTo)
        assertTrue(abs(uncorrectedMs - requestFrom) > 1_000L * 86_400 * 365)
    }
}
