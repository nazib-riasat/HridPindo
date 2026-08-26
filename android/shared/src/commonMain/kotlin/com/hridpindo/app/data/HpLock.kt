package com.hridpindo.app.data

/**
 * Tiny multiplatform mutual-exclusion lock. Exists because @Synchronized is
 * JVM-only and the shared DSP/stats classes (LiveBeatDetector, HrSessionStats,
 * StudyGrid) are fed from camera/sensor/BLE threads while the UI thread reads —
 * on both platforms.
 */
expect class HpLock() {
    fun lock()
    fun unlock()
}

inline fun <T> HpLock.withLock(block: () -> T): T {
    lock()
    try {
        return block()
    } finally {
        unlock()
    }
}
