package com.hridpindo.app.data

actual object Platform {
    actual fun epochMillis(): Long = System.currentTimeMillis()
    actual fun isoNow(): String = java.time.Instant.now().toString()
    actual fun isoFromEpochMillis(ms: Long): String = java.time.Instant.ofEpochMilli(ms).toString()
    actual fun deviceModel(): String = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
}
