package com.hridpindo.app.data

/**
 * The platform seams the shared data layer needs (IOS_KMP_PLAN.md §4b) —
 * kept to a handful of expect functions instead of a datetime library so the
 * shared module adds zero dependencies beyond supabase-kt.
 */
expect object Platform {
    /** Wall-clock epoch milliseconds. */
    fun epochMillis(): Long

    /** The current instant as an ISO-8601 UTC string (timestamptz-ready). */
    fun isoNow(): String

    /** An epoch-milliseconds instant as an ISO-8601 UTC string. */
    fun isoFromEpochMillis(ms: Long): String

    /** "<manufacturer> <model>" — provenance stamped onto test_results rows. */
    fun deviceModel(): String
}

/**
 * Host-app facts a library cannot know about itself. The Android app sets
 * these from BuildConfig in HpApp.onCreate; the iOS app from its Bundle at
 * startup. Defaults are safe (rows just say "unknown").
 */
object AppInfo {
    var appVersion: String = "unknown"
}
