package com.hridpindo.app

import android.app.Application
import com.hridpindo.app.data.AppInfo
import com.hridpindo.app.data.Supa
import com.hridpindo.app.data.ble.AutoWear
import com.hridpindo.app.data.ble.PmdCapture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Process-wide init for the KMP :shared data layer. The shared module cannot
 * see this app's BuildConfig, so the Supabase URL/anon key and the app version
 * are injected here — BEFORE any Activity, ViewModel, or WorkManager worker
 * (HrSyncWorker/PassiveWalkWorker can fire without MainActivity ever running)
 * touches Supa.client.
 */
class HpApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Supa.init(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY)
        AppInfo.appVersion = BuildConfig.VERSION_NAME

        // Repair any wear the process died in the middle of (Block 3.2). Off the
        // main thread and fire-and-forget: it only touches sessions that never
        // closed, and it must never delay app start — but it has to happen BEFORE
        // a new session opens, or a half-written wear could be confused with the
        // live one. Disk I/O, so failures are swallowed inside recoverOnStartup
        // and reported through its return value rather than crashing launch.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            PmdCapture.recoverOnStartup(this@HpApp)
        }

        // Re-arm strap presence observation (Block 3.11). The ASSOCIATION
        // survives a reboot but the OBSERVATION does not, so without this a
        // patient who restarts their phone silently stops being monitored and
        // has no way of knowing — the same failure shape as the medication
        // alarms Android drops on reboot. Idempotent and cheap.
        AutoWear.reArm(this)
    }
}
