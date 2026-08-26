package com.hridpindo.app.data.ble

/**
 * Dataset-capture gate.
 *
 * Full-fidelity capture (every stream, nothing pruned, retained for the research
 * dataset) is enabled ONLY for the project's own strap. Any other H10 — a real
 * patient's — behaves exactly as before: normal retention, normal governor, no
 * dataset rows. This is a deliberate blast-radius limit, not a feature flag.
 *
 * ### Identifying one specific H10
 * Polar device IDs are the 6–8 character code printed on the sensor, and the H10
 * advertises it as the suffix of its BLE name: `"Polar H10 1C3E5331"`. Three
 * signals, because no single one is reliable on its own:
 *
 *  1. **Advertised-name suffix** — present on first discovery, but Android can
 *     hand back a null or cached name after a reconnect.
 *  2. **MAC address**, pinned the first time the name matched. The H10 uses a
 *     static public address, so this survives name loss and is the workhorse.
 *  3. **Device Information Service serial** (`0x180A` / `0x2A25`) — read once as
 *     confirmation where available.
 *
 * Historical rows are recoverable too: `hr_sessions.device_name` already stores
 * the advertised name, so past sessions from this strap can be labelled
 * retroactively (BLOCK3_CONTINUOUS §8.3).
 */
object ResearchDevice {

    /**
     * The project's own H10. Deliberately a hard-coded allowlist rather than a
     * setting: a runtime toggle could be flipped on a patient's device, which is
     * exactly what this must never do.
     */
    val ALLOWED_DEVICE_IDS: Set<String> = setOf("1C3E5331")

    /** MAC pinned on the first name-based match, so later reconnects still match. */
    private var pinnedAddress: String? = null

    /**
     * `"Polar H10 1C3E5331"` → `"1C3E5331"`. Returns null when the trailing token
     * isn't a plausible device ID (6–8 alphanumerics), so `"Polar H10"` alone or a
     * user-renamed strap doesn't produce a bogus match.
     */
    fun deviceIdFromName(name: String?): String? {
        val token = name?.trim()?.split(' ', '\t')?.lastOrNull()?.uppercase() ?: return null
        if (token.length !in 6..8) return null
        if (!token.all { it.isLetterOrDigit() }) return null
        // Guard the degenerate case where the whole name IS the last token.
        if (token.equals("H10", ignoreCase = true) || token.equals("POLAR", ignoreCase = true)) return null
        return token
    }

    /** True if this advertised name belongs to an allowlisted strap. */
    fun isResearchName(name: String?): Boolean =
        deviceIdFromName(name)?.let { it in ALLOWED_DEVICE_IDS } == true

    /**
     * The runtime check. Matches on the name when we have one, otherwise falls
     * back to the pinned MAC. Pins the MAC as a side effect of a name match.
     */
    fun isResearchDevice(name: String?, address: String?): Boolean {
        if (isResearchName(name)) {
            if (address != null) pinnedAddress = address
            return true
        }
        return address != null && address == pinnedAddress
    }

    /** Confirmation path: the DIS serial number, when the characteristic is readable. */
    fun isResearchSerial(serial: String?): Boolean =
        serial?.trim()?.uppercase()?.let { s -> ALLOWED_DEVICE_IDS.any { s.endsWith(it) } } == true

    /** Test seam / sign-out reset. */
    fun resetPin() { pinnedAddress = null }
}
