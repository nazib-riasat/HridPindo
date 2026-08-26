package com.hridpindo.app.data.ble

import android.content.Context
import android.util.Log
import com.hridpindo.app.data.Tuning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Block 3 stage 3.2 — the continuous-capture controller.
 *
 * Owns the path from BLE callback to disk and the policy around it: the ECG duty
 * cycle, the 60-minute session split, back-pressure, and the storage guard.
 *
 * ### Why a channel and a single writer, rather than writing on the BLE thread
 * PMD frames arrive on binder threads. Doing file I/O there would block the
 * Bluetooth stack — dropping frames from *every* characteristic including the
 * heart rate the Block 2 features depend on — and an SD-card stall would surface
 * as a BLE fault, which is close to undiagnosable. So frames are handed to a
 * bounded [Channel] with [Channel.trySend] (never suspends, safe from a binder
 * thread) and one coroutine on [Dispatchers.IO] does all the writing.
 *
 * ### Why dropped frames are counted, not just tolerated
 * If the disk falls behind, the bounded channel fills and frames are dropped —
 * that is the correct back-pressure behaviour (better to lose samples than to
 * stall the radio or exhaust memory). But a silent drop is a lie about the
 * recording, so [state] publishes the count and the doctor-facing artefact can
 * later report the wear's real coverage. C11's lesson exactly: never swallow it.
 */
object PmdCapture {

    private const val TAG = "PmdCapture"

    /**
     * Bounded on purpose. ~256 frames at 130 Hz is a couple of seconds of ECG —
     * enough to ride out a GC pause or a slow flush, small enough that a genuinely
     * stuck disk shows up as dropped frames within seconds instead of an
     * ever-growing heap that eventually kills the process mid-wear.
     */
    private const val QUEUE_CAPACITY = 256

    data class State(
        val active: Boolean = false,
        val mode: CaptureMode = CaptureMode.AMBULATORY,
        val sessionId: String? = null,
        val startedMs: Long = 0L,
        val ecgStreaming: Boolean = false,
        val chunksClosed: Int = 0,
        val bytesWritten: Long = 0L,
        val droppedFrames: Int = 0,
        val storage: StorageGuard.Decision = StorageGuard.Decision.OK,
        val freeBytes: Long = 0L,
        /** Non-null whenever capture stopped for a reason the patient should see. */
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var store: RawChunkStore? = null
    private var session: RawChunkStore.Session? = null

    /**
     * Per-minute activity counts for the session in progress (defect C35).
     * Folded frame-by-frame rather than buffered: an 18-hour wear is 1.6 M
     * accelerometer samples and only 1 080 minutes.
     */
    private var activity = ActivityCounts.Accumulator()

    /** Watches for the link coming back so PMD streams can be re-requested (C44). */
    private var resumeJob: Job? = null
    private var queue: Channel<PmdFrame>? = null
    private var writerJob: Job? = null
    private var collectJob: Job? = null
    private var dutyJob: Job? = null
    private var idleJob: Job? = null
    @Volatile private var patientId: Int? = null

    /** Fixed for the whole wear at start(), so an hourly split cannot change
     *  what device the wear came from or whether it counts as research data. */
    @Volatile private var wearDeviceName: String? = null
    @Volatile private var wearIsResearch: Boolean = false
    @Volatile private var appContext: Context? = null

    fun store(context: Context): RawChunkStore =
        store ?: RawChunkStore(context).also { store = it }

    /**
     * Repairs anything a previous crash left behind. Call once at app start —
     * before a new session opens, so a half-written wear is indexed rather than
     * being mistaken for the current one.
     */
    fun recoverOnStartup(context: Context): Int = runCatching {
        store(context).recoverInterruptedSessions()
    }.getOrDefault(0)

    /**
     * Begins capturing. Returns false — with a reason in [state] — when the phone
     * cannot afford the wear; refusing up front is the honest failure, because
     * discovering it 14 hours in loses the whole recording.
     */
    fun start(
        context: Context,
        mode: CaptureMode,
        plannedHours: Double = 18.0,
        deviceName: String? = HrBle.deviceName.value,
        isResearch: Boolean = ResearchDevice.isResearchDevice(HrBle.deviceName.value, null),
        /** null = capture raw only; the HR/R-R stream needs a patient to attribute to. */
        patientId: Int? = null,
    ): Boolean {
        stop("restarted")
        this.patientId = patientId
        this.appContext = context.applicationContext
        val st = store(context)
        val free = st.freeBytes()
        val planned = CapturePlan.estimateWearBytes(mode, plannedHours)
        val decision = StorageGuard.evaluate(free, planned)
        if (decision == StorageGuard.Decision.STOP) {
            _state.value = State(
                storage = decision,
                freeBytes = free,
                error = "Not enough free space for a ${plannedHours.toInt()}-hour recording " +
                    "(${planned / 1_000_000} MB needed). Free some space and try again.",
            )
            return false
        }

        val id = UUID.randomUUID().toString()
        val startedMs = System.currentTimeMillis()
        wearDeviceName = deviceName
        wearIsResearch = isResearch
        session = st.openSession(id, startedMs, mode, deviceName, isResearch)

        // Record heart rate / R-R under the SAME session id. The raw waveform and
        // the tachogram are two views of one wear; separate ids would make them two
        // unrelated recordings and the doctor's report could not put them on one
        // time axis. Marked continuous so the sync layer summarises into per-minute
        // rollups instead of uploading 64 800 per-second rows (BLOCK3 §3.5).
        if (patientId != null) {
            HrRecorder.start(
                context, patientId, mode.name.lowercase(),
                sessionId = id, continuous = true,
            )
        }
        val ch = Channel<PmdFrame>(QUEUE_CAPACITY)
        queue = ch

        _state.value = State(
            active = true, mode = mode, sessionId = id, startedMs = startedMs,
            storage = decision, freeBytes = free,
        )

        // BLE thread → channel. trySend never suspends, so a slow disk can never
        // block the Bluetooth stack; it drops, and the drop is counted.
        collectJob = scope.launch {
            HrBle.pmdFrames.collect { frame ->
                if (ch.trySend(frame).isFailure) {
                    // update{} not `value = value.copy()`: the BLE collector, the
                    // writer and the duty-cycle loop all publish concurrently, and
                    // a lost read-modify-write here would under-report exactly the
                    // drops we added this counter to make visible.
                    _state.update { it.copy(droppedFrames = it.droppedFrames + 1) }
                }
            }
        }

        // The single writer.
        writerJob = scope.launch {
            for (frame in ch) {
                val s = session ?: continue
                val now = System.currentTimeMillis()
                if (CapturePlan.shouldSplitSession(_state.value.startedMs, now)) {
                    rollSession(context, now)
                }
                if (!(session ?: s).write(frame, now)) {
                    _state.update { it.copy(error = "Could not write to storage — capture stopped.") }
                    stop("write_failed")
                    return@launch
                }
                // Reduce the accelerometer to per-minute counts as it streams. Without
                // this the strap's movement data reached storage and never reached
                // `WearInsights`, so bout detection ran on rate alone and automatic
                // recovery could not fire at all (C35).
                if (frame.channel == RawChunkFormat.CHANNEL_ACC) {
                    activity.add(
                        RawChunkFormat.decodeAcc(frame.payload),
                        frame.firstSampleUnixNs / 1_000_000L,
                        frame.sampleRateHz,
                    )
                }
                publishProgress()
            }
        }

        // Each capture takes its own phone-clock anchor for PMD sample times (C18).
        HrBle.resetPmdClockAnchor()
        // Also correct the strap's own clock. It costs one BLE write and it is what
        // makes the strap's INTERNAL recordings (phoneless wears) carry real times;
        // the anchor above protects this session regardless of whether it succeeds.
        scope.launch { runCatching { PolarH10.syncClock() } }

        dutyJob = scope.launch { runDutyCycle(mode, startedMs) }
        HrBle.startAcc(Tuning.ACC_RATE_HZ)

        // ── resume PMD after a reconnect (defect C44) ──────────────────────
        //
        // A dropped link does not end the wear — HrBle reconnects by itself and
        // the session stays open. But the PMD streams do NOT survive: the strap
        // forgets them, and `disconnectInternal` clears `_pmdStreaming`, the
        // command queue and the setup flags. Nothing re-requested them, so the
        // capture went on looking active while writing nothing.
        //
        // Measured on device 2026-08-11: a 31-minute wear reconnected at 11:26
        // and produced its last chunk at 11:25. **18 of 31 minutes were silently
        // empty**, with the UI still showing a recording in progress.
        //
        // ECG needs the extra nudge because `runDutyCycle` only acts when the
        // desired state differs from `ecgStreaming` — which still said `true`
        // across the reconnect, so the duty cycle saw nothing to do. Clearing it
        // makes the next tick re-assert the stream.
        resumeJob = scope.launch {
            var wasStreaming = true
            HrBle.state.collect { st ->
                val streaming = st == HrConnState.STREAMING
                if (streaming && !wasStreaming && _state.value.active) {
                    Log.i(TAG, "link restored — re-requesting PMD streams")
                    HrBle.startAcc(Tuning.ACC_RATE_HZ)
                    _state.update { it.copy(ecgStreaming = false) }
                }
                wasStreaming = streaming
            }
        }
        // ── end the wear when the strap stops being on a body (C58) ────────
        // Presence cannot be relied on: the H10 stops advertising once we hold a
        // GATT connection, so CompanionDeviceManager sees nothing while we are
        // recording. And PMD keeps streaming ECG and ACC whether or not the
        // strap is on skin, so the link staying up proves nothing either. The
        // only honest signal is the absence of a usable heart rate, which
        // `HrBle.signalLost` now reports (it used to be torn down by the
        // no-contact guard, which is what made this unobservable).
        //
        // A wear that never closes is worse than a truncated one: the summary
        // pipeline requires `closed = 1`, so an open session yields no rollups,
        // no bouts, no HRV, no recovery and no rhythm screening — the recording
        // is kept in full and reported on not at all.
        idleJob = scope.launch {
            var quietSince: Long? = null
            while (_state.value.active) {
                delay(30_000)
                if (HrBle.signalLost.value) {
                    val since = quietSince ?: System.currentTimeMillis().also { quietSince = it }
                    val quietMin = (System.currentTimeMillis() - since) / 60_000L
                    if (quietMin >= Tuning.WEAR_END_AFTER_QUIET_MIN) {
                        Log.i(
                            TAG,
                            "no usable heart rate for ${quietMin}min — ending the wear " +
                                "(strap is off the body); ECG/ACC were still streaming",
                        )
                        stop("strap_off_body")
                        return@launch
                    }
                } else {
                    quietSince = null
                }
            }
        }
        return true
    }

    /**
     * Drives the ECG duty cycle and re-checks storage as the wear proceeds.
     * Sleeps to the next transition rather than polling — an 18-hour poll loop is
     * pure battery cost for a schedule we can compute exactly.
     */
    private suspend fun runDutyCycle(mode: CaptureMode, startedMs: Long) {
        while (scope.isActive && _state.value.active) {
            val elapsed = System.currentTimeMillis() - startedMs
            val shouldStream = CapturePlan.ecgActive(mode, elapsed)
            if (shouldStream != _state.value.ecgStreaming) {
                if (shouldStream) HrBle.startEcg() else HrBle.stopPmd(PmdProtocol.TYPE_ECG)
                _state.update { it.copy(ecgStreaming = shouldStream) }
            }
            checkStorage()
            // Persist activity counts as we go, not only at stop (C45).
            //
            // The accumulator lives in memory, and until this line the counts were
            // written exactly once — on stop or on a session roll. A process kill
            // therefore lost every count for the wear while the raw chunks
            // survived, which is the worst possible split: the derived value that
            // `WearInsights` needs disappears and the bytes that could rebuild it
            // remain. Three sessions on 2026-08-11 closed as
            // `recovered_after_restart`, so this is not hypothetical.
            //
            // The write is one short line per minute of wear and this loop ticks
            // at most every STORAGE_CHECK_MS, so the cost is negligible and at
            // most one tick of counts can now be lost.
            flushActivityCounts()
            val wait = CapturePlan.msUntilEcgTransition(mode, elapsed)
                .coerceAtMost(STORAGE_CHECK_MS)
                .coerceAtLeast(1_000L)
            delay(wait)
        }
    }

    private fun checkStorage() {
        val st = store ?: return
        val free = st.freeBytes()
        val decision = StorageGuard.evaluate(free, 0L)
        if (decision != _state.value.storage || free != _state.value.freeBytes) {
            _state.update { it.copy(storage = decision, freeBytes = free) }
        }
        if (decision == StorageGuard.Decision.STOP) {
            // Loudly, per §3.5 — stopping quietly would leave the patient believing
            // they are being monitored when they are not.
            _state.update {
                it.copy(error = "Storage is full — recording stopped. Your data so far is safe on this phone.")
            }
            stop("storage_exhausted")
        }
    }

    /** 60-minute ceiling: close the current session and open the next (§1.7). */
    private fun rollSession(context: Context, nowMs: Long) {
        val st = store ?: return
        // Flush counts for the segment that is ending: each segment is summarised
        // under its own session id, so they must not spill into the next one.
        _state.value.sessionId?.let { st.writeActivityCounts(it, activity.snapshot()) }
        activity = ActivityCounts.Accumulator()
        session?.close(nowMs, "session_ceiling")
        val id = UUID.randomUUID().toString()
        // Carry the wear's identity across the split rather than re-deciding it.
        // This argument used to be a hard-coded `false`, so every hour of a
        // continuous wear after the first silently lost its research label even
        // with the gated strap still connected — a 3.5-hour wear on 2026-08-06
        // came out 1/4 labelled (IMPROVEMENTS C24). Recomputing from
        // HrBle.deviceName would be almost as bad: the value can be momentarily
        // null across a reconnect, and one wear must have one label.
        session = st.openSession(id, nowMs, _state.value.mode, wearDeviceName, wearIsResearch)
        // The HR recorder rolls with it, so the two halves of a wear stay paired
        // across the split — one session id per segment, on both sides.
        val pid = patientId
        if (pid != null) {
            HrRecorder.stop(context)
            HrRecorder.start(context, pid, _state.value.mode.name.lowercase(), sessionId = id, continuous = true)
        }
        _state.update { it.copy(sessionId = id, startedMs = nowMs) }
    }

    /** Write the counts accumulated so far for the session in progress. */
    private fun flushActivityCounts() {
        val st = store ?: return
        val sid = _state.value.sessionId ?: return
        runCatching { st.writeActivityCounts(sid, activity.snapshot()) }
            .onFailure { Log.w(TAG, "could not flush activity counts: ${it.message}") }
    }

    private fun publishProgress() {
        val s = session ?: return
        _state.update { it.copy(bytesWritten = s.bytesWritten, chunksClosed = s.chunksClosed) }
    }

    fun stop(reason: String = "user") {
        val hadSession = session
        collectJob?.cancel(); collectJob = null
        dutyJob?.cancel(); dutyJob = null
        idleJob?.cancel(); idleJob = null
        resumeJob?.cancel(); resumeJob = null
        queue?.close(); queue = null
        writerJob?.cancel(); writerJob = null
        if (hadSession != null) {
            runCatching { HrBle.stopAllPmd() }
            // Persist counts before the session closes; the summary pass may not
            // run until long after this process is gone.
            val sid = _state.value.sessionId
            if (sid != null) runCatching { store?.writeActivityCounts(sid, activity.snapshot()) }
            activity = ActivityCounts.Accumulator()
            // Close the paired HR recording too, so the summary pass has a closed
            // session to work from rather than one that looks still-running.
            appContext?.let { runCatching { HrRecorder.stop(it) } }
            hadSession.close(System.currentTimeMillis(), reason)
            Log.i(TAG, "capture stopped ($reason): ${hadSession.chunksClosed} chunks, ${hadSession.bytesWritten} B")
        }
        session = null
        _state.update { it.copy(active = false, ecgStreaming = false) }
    }

    private const val STORAGE_CHECK_MS = 60_000L
}
