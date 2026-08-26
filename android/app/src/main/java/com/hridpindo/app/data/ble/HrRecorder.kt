package com.hridpindo.app.data.ble

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Process-wide strap-session recorder: subscribes to [HrBle.samples], persists
 * every notification to the offline [HrSampleStore] immediately (offline-first
 * — plan §4.1), and keeps running stats for the UI. One session at a time.
 * Screens observe [active]/[stats]; the foreground service keeps the process
 * alive while a session runs.
 */
object HrRecorder {
    data class ActiveSession(
        val uuid: String,
        val context: String,
        val startedMs: Long,
        val targetLow: Int?,
        val targetHigh: Int?,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var store: HrSampleStore? = null
    private var collectJob: Job? = null
    private var stats: HrSessionStats? = null
    private var seq = 0

    private val _active = MutableStateFlow<ActiveSession?>(null)
    val active = _active.asStateFlow()

    private val _statsFlow = MutableStateFlow<HrSessionStats.Summary?>(null)
    val statsFlow = _statsFlow.asStateFlow()

    fun store(context: Context): HrSampleStore =
        store ?: HrSampleStore(context).also { store = it }

    /**
     * Starts recording (the strap must already be streaming). Returns the session uuid.
     *
     * [sessionId] lets a caller supply its own id so a continuous wear's raw chunks
     * and its heart-rate stream carry the SAME id — without that they would be two
     * unrelated recordings of one wear, and the doctor's report could not put the
     * waveform and the tachogram on one time axis.
     *
     * [continuous] marks the session as an all-day wear: it is summarised into
     * per-minute rollups instead of uploading 64 800 row-per-second samples
     * (BLOCK3_CONTINUOUS §3.5). The exercise path passes false and is unchanged.
     */
    fun start(
        context: Context, patientId: Int, sessionContext: String,
        targetLow: Int? = null, targetHigh: Int? = null,
        sessionId: String? = null, continuous: Boolean = false,
    ): String {
        stop(discardStats = true) // safety: never two open sessions
        val s = store(context)
        val uuid = sessionId ?: UUID.randomUUID().toString()
        val startedMs = System.currentTimeMillis()
        val st = HrSessionStats(targetLow, targetHigh)
        stats = st
        seq = 0
        scope.launch {
            s.openSession(
                uuid, patientId, sessionContext,
                HrBle.deviceName.value, "ble_strap", startedMs, targetLow, targetHigh,
                continuous = continuous,
            )
        }
        collectJob = scope.launch {
            HrBle.samples.collect { sample ->
                val n = seq++
                st.add(sample.tMs, sample.hr, sample.rrMs.size)
                _statsFlow.value = st.summary()
                val rrJson = if (sample.rrMs.isEmpty()) null
                else sample.rrMs.joinToString(",", "[", "]") { String.format(java.util.Locale.US, "%.1f", it) }
                s.appendSample(uuid, n, sample.tMs, sample.hr, rrJson)
            }
        }
        _active.value = ActiveSession(uuid, sessionContext, startedMs, targetLow, targetHigh)
        HrForegroundService.start(context, sessionContext)
        return uuid
    }

    /** Stops recording and closes the local session row; sync uploads it later.
     *  [hrr1Min] / [notes] land on the session summary when provided. */
    fun stop(
        context: Context? = null,
        hrr1Min: Int? = null,
        notes: String? = null,
        discardStats: Boolean = false,
    ): HrSessionStats.Summary? {
        val session = _active.value
        collectJob?.cancel()
        collectJob = null
        val summary = if (discardStats) null else stats?.summary()
        if (session != null) {
            val s = store ?: return summary
            scope.launch {
                s.closeSession(
                    session.uuid, System.currentTimeMillis(), summary, hrr1Min,
                    summary?.inZoneSec.takeIf { session.targetLow != null }, notes,
                )
                context?.let { HrSyncWorker.enqueueNow(it) }
            }
        }
        _active.value = null
        stats = null
        _statsFlow.value = null
        context?.let { HrForegroundService.stop(it) }
        return summary
    }
}
