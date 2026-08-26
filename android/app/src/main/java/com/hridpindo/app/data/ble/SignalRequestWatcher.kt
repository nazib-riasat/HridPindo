package com.hridpindo.app.data.ble

import android.content.Context
import android.util.Log
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.Supa
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Block 3.4b — answers a doctor's pull-on-demand request **the moment it is made**,
 * for as long as this process is alive.
 *
 * ### What this can and cannot do, stated plainly
 * A Supabase Realtime subscription is a websocket held by *this process*. So:
 *
 *  - **App open, or a wear in progress** (the `connectedDevice` foreground service
 *    keeps the process alive) → the request arrives in about a second and the
 *    upload starts immediately. This is the case that matters most: a clinician
 *    asking about a recording while the patient is actually wearing the strap.
 *  - **App closed and no wear running** → Android has killed the process, and
 *    nothing short of a **push message (FCM)** can wake it. That is a platform
 *    rule, not a gap in this class. Until push exists, the fallbacks are the
 *    15-minute WorkManager poll and the sync on next app open.
 *
 * The class is deliberately cheap: one channel, one filter on this patient's own
 * rows, and it hands off to [RawUploadWorker] rather than uploading inline — so a
 * request that arrives during a wear cannot compete with the capture path for the
 * BLE or disk it needs.
 */
object SignalRequestWatcher {

    private const val TAG = "SignalRequestWatcher"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var running = false

    /**
     * Idempotent — safe to call from every `onResume` and from the foreground
     * service. A second call while already subscribed does nothing.
     */
    fun start(context: Context) {
        if (running) return
        running = true
        val app = context.applicationContext
        job = scope.launch {
            runCatching {
                val pid = PatientRepo.appUserId() ?: run {
                    running = false
                    return@launch
                }
                val channel = Supa.client.realtime.channel("signal-requests-$pid")
                val changes = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
                    table = "signal_requests"
                    filter("patient_id", io.github.jan.supabase.postgrest.query.filter.FilterOperator.EQ, pid)
                }
                channel.subscribe()
                changes.collect {
                    // Hand straight to the worker: it already knows how to pick the
                    // matching chunks, respect the governor and mark the request
                    // fulfilled or unavailable. Doing it here would duplicate that
                    // and would run on a socket callback.
                    Log.i(TAG, "doctor requested a signal slice — starting upload now")
                    RawUploadWorker.enqueueNow(app)
                }
            }.onFailure {
                // Realtime is an accelerator, never the mechanism of record. If the
                // socket cannot be established the 15-minute poll and the app-open
                // sync still deliver; log it and stop rather than retry-spinning.
                Log.w(TAG, "realtime watch unavailable; falling back to polling", it)
                running = false
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        running = false
    }
}
