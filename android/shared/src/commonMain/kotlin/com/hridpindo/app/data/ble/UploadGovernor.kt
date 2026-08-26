package com.hridpindo.app.data.ble

/**
 * Block 3 stage 3.4b — **the data governor**: what may be uploaded, and when.
 *
 * BLOCK3_CONTINUOUS §3.5 sets the shape. The load-bearing property is that
 * **tier A is small enough that a doctor's view is never blocked on
 * connectivity** — features and rollups (~90 KB) go up on any connection, so
 * they land *even when the raw waveform never does*. Everything expensive is
 * deferred, and the 25 MB waveform is only uploaded when someone actually asks
 * for it (or inside the 7-day window on Wi-Fi + charging).
 *
 * ### Why the tiers live in a table but the defaults live here
 * `capture_upload_tiers` makes the policy tunable without an app release — which
 * matters because upload behaviour is exactly the kind of thing a pilot has to
 * adjust in the field. But the phone has to work **before it has ever read that
 * table**: first run, offline enrolment, a patient whose phone has not synced in
 * days. So the defaults are compiled in and the table is an *override*, never a
 * prerequisite. A config source you cannot boot without is a config source that
 * takes the product down with it.
 */
data class UploadTier(
    val tier: String,
    val requiresWifi: Boolean,
    val requiresCharging: Boolean,
    val onRequestOnly: Boolean,
    val enabled: Boolean = true,
)

/** What the phone can see about its own connection right now. */
data class NetworkState(
    val connected: Boolean,
    /** Wi-Fi or another unmetered link — never a metered mobile connection. */
    val unmetered: Boolean = false,
    val charging: Boolean = false,
)

object UploadGovernor {

    const val TIER_SUMMARY = "A"      // session summary + per-minute rollups + events
    const val TIER_RR = "B"           // full R-R series blob
    const val TIER_SNIPPETS = "C"     // ECG snippets around flagged segments
    const val TIER_RAW = "D"          // full raw waveform

    /** Mirrors the rows seeded by MIGRATION 2026-07-25 (G). Kept in sync by test. */
    val DEFAULTS: List<UploadTier> = listOf(
        UploadTier(TIER_SUMMARY, requiresWifi = false, requiresCharging = false, onRequestOnly = false),
        UploadTier(TIER_RR, requiresWifi = false, requiresCharging = false, onRequestOnly = false),
        UploadTier(TIER_SNIPPETS, requiresWifi = true, requiresCharging = false, onRequestOnly = false),
        UploadTier(TIER_RAW, requiresWifi = false, requiresCharging = false, onRequestOnly = true),
    )

    fun tier(tiers: List<UploadTier>, name: String): UploadTier? = tiers.firstOrNull { it.tier == name }

    /**
     * May this tier upload right now?
     *
     * [explicitlyRequested] is what a doctor's pull-on-demand sets: it lifts the
     * `onRequestOnly` bar, which is the entire point of the request.
     *
     * **Changed 2026-07-26 (product decision):** tier D no longer requires Wi-Fi
     * or charging. A clinician waiting on a waveform is the case that matters, and
     * making them wait for a patient to get home defeats it. The cost control that
     * remains is `onRequestOnly`: full raw is **never** uploaded in bulk on its own
     * — only the slice someone actually asked for — so a patient's mobile data is
     * spent deliberately, not by a background backfill.
     */
    fun allows(tier: UploadTier, net: NetworkState, explicitlyRequested: Boolean = false): Boolean {
        if (!tier.enabled) return false
        if (!net.connected) return false
        if (tier.onRequestOnly && !explicitlyRequested) return false
        if (tier.requiresWifi && !net.unmetered) return false
        if (tier.requiresCharging && !net.charging) return false
        return true
    }

    /** Every tier that could upload right now, cheapest first. */
    fun readyNow(tiers: List<UploadTier>, net: NetworkState): List<String> =
        tiers.filter { allows(it, net) }.map { it.tier }.sorted()

    /**
     * Whether the derived artefacts (the doctor-facing ones) can go up. Deliberately
     * separate from the raw path: §3.5 requires that features always land even when
     * raw never does, so the two are independently retryable and a stuck waveform
     * upload can never hold a clinical summary hostage.
     */
    fun canUploadFeatures(tiers: List<UploadTier> = DEFAULTS, net: NetworkState): Boolean =
        tier(tiers, TIER_SUMMARY)?.let { allows(it, net) } ?: net.connected
}
