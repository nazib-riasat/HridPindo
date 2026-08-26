package com.hridpindo.app.data.ble

import kotlin.math.abs

/**
 * Anchors the strap's sample clock to the phone's clock.
 *
 * ### The bug this exists to prevent (found in use 2026-07-26, IMPROVEMENTS C18)
 * PMD frames are stamped by the **H10's own clock**, which is battery-backed and
 * can be arbitrarily wrong — a real strap produced frames dated **2019-01-01**
 * while the phone said 2026-07-26. Those timestamps went straight into
 * `hr_signal_chunks.t_start/t_end`, so:
 *
 *  - a doctor's pull-on-demand request for a 2026 window matched nothing, and the
 *    phone answered "no raw retained for that window" while holding the data;
 *  - the ECG strip would have been drawn 7.5 years off on the time axis.
 *
 * ### The fix, and why it is an *anchor* rather than a replacement
 * The strap's clock is excellent at **relative** timing — the spacing between
 * samples and between frames is what its 130 Hz sampling depends on — and
 * unreliable at **absolute** timing. The phone's clock is the reverse: correct in
 * absolute terms (network time) but useless for sub-millisecond spacing, since a
 * frame arrives whenever BLE delivers it.
 *
 * So we take one offset from the first frame of a session and apply it to every
 * later frame: absolute position from the phone, internal spacing from the strap.
 * Recomputing the offset per frame would import BLE delivery jitter into the
 * sample times and destroy exactly what the strap clock is good for.
 *
 * Everything else in the system already runs on the phone clock (HR samples, the
 * research grid), so this also delivers what §7.7 requires: **one timeline**.
 */
object PmdClockAnchor {

    /**
     * Beyond this, the strap's clock is not merely drifting — it is wrong, and
     * that is worth reporting rather than silently correcting away. One minute is
     * far larger than any plausible BLE delivery delay, so it cannot fire on a
     * healthy strap.
     */
    const val IMPLAUSIBLE_MS = 60_000L

    /** `phoneNowNs − frameNs`, to be added to every subsequent frame time. */
    fun offsetNs(frameUnixNs: Long, phoneNowNs: Long): Long = phoneNowNs - frameUnixNs

    fun correct(frameUnixNs: Long, offsetNs: Long): Long = frameUnixNs + offsetNs

    /** True when the strap's clock disagrees with the phone by more than
     *  [IMPLAUSIBLE_MS] — surfaced so a wrong strap clock is visible, not silent. */
    fun isImplausible(frameUnixNs: Long, phoneNowNs: Long): Boolean =
        abs(phoneNowNs - frameUnixNs) > IMPLAUSIBLE_MS * 1_000_000L

    /** How far out the strap is, in whole seconds — for the log line and the UI. */
    fun driftSeconds(frameUnixNs: Long, phoneNowNs: Long): Long =
        (phoneNowNs - frameUnixNs) / 1_000_000_000L
}
