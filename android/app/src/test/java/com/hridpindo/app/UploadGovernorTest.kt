package com.hridpindo.app

import com.hridpindo.app.data.ble.ContinuousSummary
import com.hridpindo.app.data.ble.HRV_ANALYSIS_VERSION
import com.hridpindo.app.data.ble.HrTick
import com.hridpindo.app.data.ble.NetworkState
import com.hridpindo.app.data.ble.UploadGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Block 3.4 / 3.4b — the data governor and the continuous-wear summary. */
class UploadGovernorTest {

    private val offline = NetworkState(connected = false)
    private val mobile = NetworkState(connected = true, unmetered = false, charging = false)
    private val wifi = NetworkState(connected = true, unmetered = true, charging = false)
    private val wifiCharging = NetworkState(connected = true, unmetered = true, charging = true)

    private fun t(name: String) = UploadGovernor.tier(UploadGovernor.DEFAULTS, name)!!

    // ── the property the whole design rests on ──────────────────────────────

    /**
     * §3.5: a doctor's view must never be blocked on connectivity, so the summary
     * tier goes up on ANY connection — including metered mobile, unplugged.
     */
    @Test
    fun the_summary_tier_uploads_on_any_connection() {
        assertTrue(UploadGovernor.allows(t("A"), mobile))
        assertTrue(UploadGovernor.allows(t("A"), wifi))
        assertTrue(UploadGovernor.canUploadFeatures(net = mobile))
    }

    @Test
    fun the_r_r_series_also_goes_on_any_connection() {
        // ~150 KB — the intervals are their own timestamps, which is why the
        // complete beat-to-beat record is affordable anywhere.
        assertTrue(UploadGovernor.allows(t("B"), mobile))
    }

    @Test
    fun ecg_snippets_wait_for_wifi() {
        assertFalse(UploadGovernor.allows(t("C"), mobile))
        assertTrue(UploadGovernor.allows(t("C"), wifi))
    }

    /**
     * Tier D is gated on someone ASKING, and on nothing else (changed 2026-07-26).
     * A clinician waiting on a waveform is the case that matters, so a request is
     * honoured on mobile data and off charge.
     */
    @Test
    fun the_full_waveform_needs_only_that_someone_asked_for_it() {
        assertTrue(UploadGovernor.allows(t("D"), mobile, explicitlyRequested = true))
        assertTrue(UploadGovernor.allows(t("D"), wifi, explicitlyRequested = true))
        assertTrue(UploadGovernor.allows(t("D"), wifiCharging, explicitlyRequested = true))
    }

    /**
     * The cost control that remains: full raw is NEVER uploaded in bulk on its
     * own. Without a request it is refused on every connection, however good —
     * so a patient's data is spent deliberately, never by background backfill.
     */
    @Test
    fun the_full_waveform_is_never_uploaded_unasked_on_any_connection() {
        for (net in listOf(mobile, wifi, wifiCharging)) {
            assertFalse(UploadGovernor.allows(t("D"), net, explicitlyRequested = false))
        }
    }

    @Test
    fun nothing_uploads_while_offline() {
        for (tier in UploadGovernor.DEFAULTS) {
            assertFalse(tier.tier, UploadGovernor.allows(tier, offline, explicitlyRequested = true))
        }
        assertTrue(UploadGovernor.readyNow(UploadGovernor.DEFAULTS, offline).isEmpty())
    }

    /** A requested waveform must not wait for the patient to reach Wi-Fi — that
     *  wait is what made a clinician's request look like it had failed. */
    @Test
    fun a_request_is_answered_on_mobile_data_without_charge() {
        val onTheMove = NetworkState(connected = true, unmetered = false, charging = false)
        assertTrue(UploadGovernor.allows(t("D"), onTheMove, explicitlyRequested = true))
    }

    @Test
    fun a_disabled_tier_never_uploads() {
        val off = t("A").copy(enabled = false)
        assertFalse(UploadGovernor.allows(off, wifiCharging, explicitlyRequested = true))
    }

    @Test
    fun ready_now_grows_as_conditions_improve() {
        assertEquals(listOf("A", "B"), UploadGovernor.readyNow(UploadGovernor.DEFAULTS, mobile))
        assertEquals(listOf("A", "B", "C"), UploadGovernor.readyNow(UploadGovernor.DEFAULTS, wifiCharging))
    }

    /** The compiled defaults must mirror the rows seeded by the migration. */
    @Test
    fun compiled_defaults_match_the_seeded_config() {
        assertEquals(4, UploadGovernor.DEFAULTS.size)
        assertEquals(listOf("A", "B", "C", "D"), UploadGovernor.DEFAULTS.map { it.tier })
        assertFalse(t("A").requiresWifi); assertFalse(t("A").requiresCharging); assertFalse(t("A").onRequestOnly)
        assertFalse(t("B").requiresWifi); assertFalse(t("B").requiresCharging); assertFalse(t("B").onRequestOnly)
        assertTrue(t("C").requiresWifi);  assertFalse(t("C").requiresCharging); assertFalse(t("C").onRequestOnly)
        assertFalse(t("D").requiresWifi); assertFalse(t("D").requiresCharging); assertTrue(t("D").onRequestOnly)
    }

    // ── continuous-wear summary ─────────────────────────────────────────────

    private val base = 60_000L * 1000
    private fun wear(minutes: Int, hr: Int = 60, rr: Double = 1000.0): List<HrTick> =
        (0 until minutes * 60).map { HrTick(base + it * 1000L, hr, listOf(rr)) }

    @Test
    fun a_wear_becomes_one_row_per_minute_not_one_per_second() {
        val ticks = wear(30)
        val r = ContinuousSummary.build("s1", ticks, utcOffsetMinutes = 360)
        assertEquals(1800, ticks.size)     // what row-per-second would have written
        assertEquals(30, r.rollups.size)   // what we actually write
    }

    @Test
    fun an_eighteen_hour_wear_stays_near_a_thousand_rows() {
        // The number the free tier survives: 64 800 samples → 1 080 rows.
        val r = ContinuousSummary.build("s1", wear(18 * 60), utcOffsetMinutes = 360)
        assertEquals(1080, r.rollups.size)
    }

    @Test
    fun the_whole_wear_feature_row_carries_its_window_and_artefact_rate() {
        val r = ContinuousSummary.build("s1", wear(10), utcOffsetMinutes = 360)
        val f = r.features!!
        assertEquals("s1", f.sessionId)
        assertEquals(599, f.windowSec)                 // first to last tick
        assertEquals(60.0, f.meanHr!!, 0.5)
        assertEquals(0.0, f.artefactPct, 1e-9)
        assertEquals(HRV_ANALYSIS_VERSION, f.analysisVersion)
        assertNotNull(f.sdnn)
        assertNotNull(f.sd1)
    }

    /** The night window that produced a nocturnal number travels with it. */
    @Test
    fun the_feature_row_states_the_night_window_it_used() {
        val f = ContinuousSummary.build("s1", wear(5), utcOffsetMinutes = 360).features!!
        assertEquals(0, f.nightStartHour)
        assertEquals(6, f.nightEndHour)
    }

    @Test
    fun every_rollup_carries_the_analysis_version_for_reprocessing() {
        val r = ContinuousSummary.build("s1", wear(3), utcOffsetMinutes = 360)
        assertTrue(r.rollups.all { it.analysisVersion == HRV_ANALYSIS_VERSION })
    }

    @Test
    fun an_empty_wear_produces_nothing_rather_than_a_zero_filled_row() {
        val r = ContinuousSummary.build("s1", emptyList(), utcOffsetMinutes = 360)
        assertTrue(r.rollups.isEmpty())
        assertNull(r.features)
        assertEquals(0, r.beatCount)
    }
}
