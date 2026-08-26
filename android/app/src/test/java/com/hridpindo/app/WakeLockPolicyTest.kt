package com.hridpindo.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Defect **C53** — the capture held no wake lock, so the CPU was free to sleep
 * between BLE frames while a wear was meant to be writing to disk.
 *
 * These are static checks on the manifest and the service, not behavioural tests:
 * a wake lock cannot be exercised on the JVM, and the failure being guarded
 * against is somebody removing the permission or the release path in a later
 * edit. Both are the kind of thing that fails silently — the app runs, the wear
 * captures less, and nothing errors.
 */
class WakeLockPolicyTest {

    private fun read(path: String): String {
        val f = File(path)
        return if (f.exists()) f.readText() else File("app/$path").readText()
    }

    @Test
    fun the_manifest_declares_wake_lock() {
        val m = read("src/main/AndroidManifest.xml")
        assertTrue("WAKE_LOCK must be declared or the acquire silently no-ops",
            m.contains("android.permission.WAKE_LOCK"))
    }

    @Test
    fun the_service_releases_on_destroy() {
        val s = read("src/main/java/com/hridpindo/app/data/ble/HrForegroundService.kt")
        val destroy = s.substringAfter("override fun onDestroy()").substringBefore("}")
        assertTrue("onDestroy must release the wake lock — a held lock outlives the wear " +
            "and drains the patient's phone", destroy.contains("releaseWakeLock"))
    }

    /**
     * The timeout is the safety net: if release is never reached — a crash, a kill
     * between acquire and stop — the lock must expire on its own. A leaked wake
     * lock is a worse failure than the one it prevents, because the patient sees
     * only a flat battery and has nothing to report.
     */
    @Test
    fun the_wake_lock_is_time_limited() {
        val s = read("src/main/java/com/hridpindo/app/data/ble/HrForegroundService.kt")
        assertTrue("acquire() must pass a timeout", s.contains("acquire(WAKE_LOCK_TIMEOUT_MS)"))
        val hours = Regex("WAKE_LOCK_TIMEOUT_MS = (\\d+)L").find(s)!!.groupValues[1].toLong()
        assertTrue("timeout should exceed a long wear but not be unbounded",
            hours in 4L..24L)
    }

    /** Reference counting off, so a second acquire cannot leave it held twice. */
    @Test
    fun the_lock_is_not_reference_counted() {
        val s = read("src/main/java/com/hridpindo/app/data/ble/HrForegroundService.kt")
        assertTrue(s.contains("setReferenceCounted(false)"))
    }
}
