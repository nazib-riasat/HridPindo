package com.hridpindo.app.data.ble

import android.content.Context
import android.util.Log
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What happens when the strap appears and disappears — the policy behind
 * [StrapPresenceService] (Block 3.11).
 *
 * ### The whole point
 * Wearing the strap should be the only action. `HrBle` already knows how to
 * connect and `PmdCapture` already knows how to record; nothing here reimplements
 * either. This object exists to answer one question honestly — *may we, and
 * should we, start right now?* — and to make sure the answer is the same whether
 * the app was open, backgrounded, or dead when the strap powered up.
 *
 * ### Waking up is not permission to record
 * The system can bind us without the patient doing anything, which makes the
 * gates here more load-bearing than the ones on `DeviceScreen`, not less. Three
 * things must all hold before a single byte is captured:
 *
 * 1. **The patient turned automatic capture on.** Default off until they have
 *    consented once through the sheet, because a recording nobody asked for is
 *    the thing this feature could most easily become.
 * 2. **Consent is live.** [PatientRepo.hasConsent] fails **closed** — a network
 *    failure is not a yes. Auto-start cannot show the consent sheet (there may be
 *    no UI at all), so it declines and leaves a notification instead. That is the
 *    correct asymmetry: the automatic path may *stop* things without asking, and
 *    may never *start* recording without a consent already on record.
 * 3. **The strap is the one the patient associated.** Presence callbacks are
 *    per-association, but the check is repeated here so a future caller cannot
 *    bypass it.
 *
 * ### Idempotence is a correctness requirement, not tidiness
 * On API 36 the platform may deliver both the legacy `onDeviceAppeared` and the
 * new `onDeviceEvent` for one arrival, and a strap at the edge of range can
 * flap. A duplicate "appeared" must never open a second recording — that would
 * split one wear into two sessions and double-count adherence. [gate] serialises
 * everything and [started] makes a second start a no-op.
 */
object AutoWear {

    private const val TAG = "AutoWear"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()

    /** Address we currently believe we are recording for; null when idle. */
    @Volatile private var started: String? = null

    /** Set while a stop is in flight so a flap cannot restart mid-teardown. */
    @Volatile private var stopping = false

    fun isAutoSessionActive(): Boolean = started != null

    // ── strap arrived ──────────────────────────────────────────────────────

    fun onStrapAppeared(context: Context, address: String) {
        val app = context.applicationContext
        scope.launch {
            gate.withLock {
                if (stopping) { Log.i(TAG, "ignoring arrival during teardown"); return@withLock }
                if (started != null) { Log.i(TAG, "already recording — duplicate arrival ignored"); return@withLock }

                val store = SettingsStore(app)
                if (!store.autoWearFlow.first()) {
                    Log.i(TAG, "automatic capture is off — connecting only")
                    connectOnly(app, address, store)
                    return@withLock
                }

                // Fails closed. We cannot ask here — there may be no UI — so a
                // missing or unreadable consent means we connect but do not record.
                // Wait for the session before asking about consent. supabase-kt
                // restores it asynchronously, so on a cold start woken by the
                // strap `hasConsent()` answers false because there is no user
                // yet — not because consent is missing. Failing closed is the
                // right direction, but declining to record a wear over a race is
                // still a wear lost. Same defect as C23, different caller.
                if (!awaitSession()) {
                    Log.w(TAG, "no session yet — cannot check consent, not recording")
                    connectOnly(app, address, store)
                    return@withLock
                }
                if (!PatientRepo.hasConsent()) {
                    Log.w(TAG, "no consent on record — not recording")
                    connectOnly(app, address, store)
                    AutoWearNotices.needsConsent(app)
                    return@withLock
                }

                // Hold the link before recording: the foreground service is what
                // keeps the process alive, and the association's
                // START_FOREGROUND_SERVICES_FROM_BACKGROUND exemption is what
                // makes starting it from this callback legal on Android 12+.
                HrForegroundService.start(app, "auto")
                HrBle.attach(app)
                HrBle.connect(address)

                val pid = runCatching { PatientRepo.appUserId() }.getOrNull()
                // "Record everything" turns off the ECG duty cycle and captures at
                // full fidelity. That is ~25 MB per 18 h against ~0.84 MB, paid in
                // the patient's battery and storage, which is why it is their
                // explicit choice rather than a default.
                val everything = store.everythingFlow.first()
                val ok = PmdCapture.start(
                    context = app,
                    mode = if (everything) com.hridpindo.app.data.ble.CaptureMode.RESEARCH
                           else com.hridpindo.app.data.ble.CaptureMode.AMBULATORY,
                    patientId = pid,
                )
                if (ok) {
                    started = address
                    store.setLastAutoStartMs(System.currentTimeMillis())
                    Log.i(TAG, "automatic capture started for $address")
                } else {
                    // PmdCapture already published why (storage, usually). Keep the
                    // link so live HR still works and the patient can see the reason.
                    Log.w(TAG, "capture refused to start; staying connected")
                    AutoWearNotices.captureRefused(app, PmdCapture.state.value.error)
                }
            }
        }
    }

    /** Poll briefly for a restored session. False is the genuine signed-out
     *  case, where doing nothing is correct. */
    private suspend fun awaitSession(timeoutMs: Long = 8_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (runCatching { PatientRepo.appUserId() }.getOrNull() != null) return true
            kotlinx.coroutines.delay(250)
        }
        return runCatching { PatientRepo.appUserId() }.getOrNull() != null
    }

    /** Connect for live HR without recording — used whenever a gate says no, so
     *  the strap is still useful and the patient can see it is linked. */
    private suspend fun connectOnly(app: Context, address: String, store: SettingsStore) {
        if (!store.autoConnectFlow.first()) return
        HrForegroundService.start(app, "auto")
        HrBle.attach(app)
        HrBle.connect(address)
    }

    // ── strap removed ──────────────────────────────────────────────────────

    /**
     * Taking the strap off ends the wear: close the session, let the normal
     * summarise-and-sync path run, and release the radio and the service.
     *
     * The teardown deliberately reuses [PmdCapture.stop] and `HrSyncWorker`
     * rather than doing anything special. An automatic wear must be
     * indistinguishable downstream from one the patient started by hand — one
     * pipeline, not two, which is the same rule that made phoneless imports write
     * into the ordinary local buffer (BLOCK3 §3.8b).
     */
    fun onStrapDisappeared(context: Context, address: String) {
        val app = context.applicationContext
        scope.launch {
            stopping = true
            try {
                // Presence loss is NOT proof the strap came off (C43).
                //
                // CompanionDeviceManager presence is advertising-based, and the
                // H10 stops advertising the moment it is GATT-connected — so
                // connecting the strap is itself enough to raise "disappeared".
                // Acting on it directly made an automatic wear destroy itself:
                //   appeared -> capture started -> (6 s) -> disappeared ->
                //   capture stopped, 0 chunks -> appeared -> ...
                // observed repeating on device 2026-08-11.
                //
                // Heart-rate data still arriving is proof the strap IS on a body.
                // Wait past the staleness window so the C42 watchdog has had its
                // chance to null `latest`, then decide on the data rather than on
                // the advertisement.
                if (HrBle.latest.value != null) {
                    delay((Tuning.HR_STALE_AFTER_SEC + 3) * 1000L)
                    if (HrBle.latest.value != null) {
                        Log.i(TAG, "presence lost but heart-rate data is still arriving — " +
                            "the strap is still worn; ignoring the disappearance")
                        return@launch
                    }
                    Log.i(TAG, "presence lost and the data stopped — treating as a real removal")
                }
                gate.withLock {
                    if (started == null) {
                        // We did not start this wear. The comment here used to say
                        // "drop the link only if we were the ones holding it" while
                        // the code dropped it unconditionally — so every presence
                        // flap disconnected the strap out from under a manual
                        // recording (defect C40, found on the strap 2026-08-11).
                        //
                        // It matters because the H10 stops advertising once it is
                        // GATT-connected, and CompanionDeviceManager presence is
                        // advertising-based: connecting the strap is itself enough
                        // to make it "disappear". A capture the patient started by
                        // hand would then lose its link within seconds.
                        if (PmdCapture.state.value.active || HrRecorder.active.value != null) {
                            Log.i(TAG, "strap presence lost but a manual recording owns the link — leaving it alone")
                            return@withLock
                        }
                        HrBle.disconnect()
                        HrForegroundService.stop(app)
                        return@withLock
                    }
                    Log.i(TAG, "strap removed — closing automatic wear for $address")
                    PmdCapture.stop("strap_removed")
                    HrBle.disconnect()
                    started = null
                    // Summaries and upload are the sync worker's job; it is
                    // idempotent and retries, so a failure here costs nothing.
                    runCatching { HrSyncWorker.enqueueNow(app) }
                        .onFailure { Log.w(TAG, "could not enqueue sync", it) }
                    HrForegroundService.stop(app)
                }
            } finally {
                stopping = false
            }
        }
    }

    /**
     * Called from `HpApp` on every process start and from the boot receiver.
     * Associations survive a reboot but **presence observation does not**, so
     * without this a patient who restarts their phone silently stops being
     * monitored — and would have no way of knowing. Same failure shape as the
     * medication alarms Android drops on reboot.
     */
    fun reArm(context: Context) {
        val app = context.applicationContext
        runCatching { StrapPresence.reRegisterAll(app) }
            .onFailure { Log.w(TAG, "could not re-arm presence observation", it) }
        catchUpIfAlreadyPresent(app)
    }

    /**
     * Handle the strap being on ALREADY when we become able to notice it.
     *
     * The system binds [StrapPresenceService] on a *transition* — the device
     * appearing. If the device appears while the app cannot be bound, that
     * transition is spent and **the system does not retry**: the strap has to
     * leave and come back before anything wakes.
     *
     * That is not hypothetical. Observed 2026-08-07: the phone rebooted while
     * the strap was worn, the strap was detected within a minute, and the bind
     * failed with "eligible CompanionDeviceService not found" because the phone
     * had not been unlocked yet — before first unlock, credential-encrypted
     * storage is locked and non-directBootAware services are invisible to the
     * system. By the time the user unlocked, the strap had been present for
     * minutes and no further transition was coming.
     *
     * Making the service directBootAware would not fix it: it needs that same
     * encrypted storage for the session and the settings. So instead, whenever
     * we start for any reason, we ask whether the associated strap is connected
     * right now and treat that as an appearance we missed.
     */
    @android.annotation.SuppressLint("MissingPermission")
    private fun catchUpIfAlreadyPresent(app: Context) {
        scope.launch {
            runCatching {
                val addr = StrapPresence.associatedAddresses(app).firstOrNull() ?: return@launch
                val store = SettingsStore(app)
                if (!store.autoWearFlow.first()) return@launch
                if (started != null) return@launch

                // `BluetoothManager.getConnectedDevices(GATT)` reports this
                // process's own GATT clients, not the system's view, so on a
                // fresh start it is always empty and useless here. The only
                // reliable question is the direct one: try to connect, and see.
                // A strap that is not on simply never reaches STREAMING and the
                // attempt is dropped.
                HrBle.attach(app)
                HrBle.connect(addr)
                val present = withTimeoutOrNull(CATCH_UP_TIMEOUT_MS) {
                    HrBle.state.first { it == HrConnState.STREAMING }
                    true
                } ?: false

                if (present) {
                    Log.i(TAG, "strap $addr was already on at start — treating as an appearance")
                    onStrapAppeared(app, addr)
                } else {
                    Log.i(TAG, "no strap present at start")
                    HrBle.disconnect()
                }
            }.onFailure { Log.w(TAG, "catch-up check failed", it) }
        }
    }

    /** How long to wait for an already-worn strap to answer before giving up.
     *  Long enough for a GATT connect and service discovery, short enough that a
     *  launch with no strap is not held open. */
    private const val CATCH_UP_TIMEOUT_MS = 15_000L
}
