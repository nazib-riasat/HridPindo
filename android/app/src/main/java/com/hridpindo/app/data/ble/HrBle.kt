package com.hridpindo.app.data.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.hridpindo.app.data.Tuning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Connection lifecycle of the strap. RECONNECTING = link lost, auto-reacquire pending. */
enum class HrConnState { DISCONNECTED, SCANNING, CONNECTING, STREAMING, RECONNECTING }

/** One advertised heart-rate device found during a scan. */
data class HrScanHit(val address: String, val name: String?, val rssi: Int)

/** One timestamped HR notification from the strap (phone clock, ms epoch). */
data class HrSample(
    val tMs: Long,
    val hr: Int,
    val rrMs: List<Double>,
    val sensorContact: Boolean?,
)

/**
 * One PMD data frame, already split into whole samples (Block 3.2).
 *
 * [payload] is the frame's sample bytes **passed through untouched** — the wire
 * encoding and our archive encoding are deliberately the same (see
 * [RawChunkFormat]), so nothing is re-encoded here. That keeps the BLE callback
 * thread free of per-sample work at 130 Hz and makes the archived bytes
 * byte-identical to what the hardware produced.
 *
 * [firstSampleUnixNs] is back-dated from the frame header, which stamps the
 * **last** sample (Polar's convention) — getting that backwards would skew every
 * alignment against the phone's PPG in the research grid.
 */
data class PmdFrame(
    val channel: Int,
    val firstSampleUnixNs: Long,
    val sampleCount: Int,
    val sampleRateHz: Int,
    val payload: ByteArray,
) {
    // ByteArray in a data class: identity comparison is the sane choice for a
    // transient frame, and equals/hashCode are never used on these.
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

/**
 * Vendor-neutral BLE heart-rate client (plan §4.1's generic-GATT path).
 * Scans for the standard Heart Rate Service, connects, subscribes to HR
 * Measurement notifications, reads battery, and auto-reconnects while a
 * session wants the link. Works with the Polar H10, Movesense HR+, or any
 * compliant strap — a vendor SDK adapter (e.g. Polar PMD raw-ECG) can slot in
 * beside this later without touching callers.
 *
 * Threading: GATT/scan callbacks arrive on binder threads; results are pushed
 * into flows (tryEmit / value) that are safe from any thread.
 *
 * Permissions (minSdk 31): BLUETOOTH_SCAN + BLUETOOTH_CONNECT are runtime
 * permissions — the UI requests them BEFORE calling into this object; calls
 * are annotated away with @SuppressLint("MissingPermission").
 */
@SuppressLint("MissingPermission")
object HrBle {
    private const val TAG = "HrBle"

    /**
     * ATT MTU requested on every connection.
     *
     * 517 is the ceiling Android will accept; the peer grants what it can and the
     * granted value is reported to [onMtuChanged]. Requesting the maximum and
     * accepting less is the correct pattern — there is no benefit to asking for a
     * smaller number, and the raw-ECG path needs every byte it can get.
     */
    private const val DESIRED_MTU = 517

    /** BLE's default, before any negotiation: 23 bytes, of which 20 are payload. */
    private const val DEFAULT_ATT_MTU = 23

    /**
     * The MTU actually granted for the current link.
     *
     * Read by the raw-capture path so it can decline a stream the link cannot carry
     * instead of letting the strap reject it with a bare "invalid MTU".
     */
    @Volatile
    var negotiatedMtu: Int = DEFAULT_ATT_MTU
        internal set

    /**
     * True once MTU negotiation has *concluded* for this link — whatever it granted.
     *
     * Distinct from [canStreamRaw], which asks whether the granted size is workable.
     * PMD commands are held until this is true, because a command issued mid-
     * negotiation is judged against the pre-negotiation MTU and rejected. That race
     * is real: on hardware, startEcg() arrived 26 ms before negotiation completed.
     */
    @Volatile
    private var mtuSettled: Boolean = false

    /** Usable payload per notification: the MTU less the 3-byte ATT header. */
    val attPayloadBytes: Int get() = negotiatedMtu - 3

    val HR_SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    private val HR_MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
    private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

    private val _state = MutableStateFlow(HrConnState.DISCONNECTED)
    val state = _state.asStateFlow()

    private val _scanHits = MutableStateFlow<List<HrScanHit>>(emptyList())
    val scanHits = _scanHits.asStateFlow()

    /** Latest sample (null until streaming) — for simple UI binding. */
    /**
     * Watchdog for a link that stays up while the signal stops (C42).
     *
     * The H10's pod holds the battery and the radio; the belt is only electrodes.
     * Detaching the pod leaves the connection alive with nothing to measure, so
     * notifications simply stop — no disconnect, no error. Without this, the last
     * sample stayed in [latest] forever and the UI painted a real heart rate,
     * frozen at the moment of detachment, for as long as anyone looked at it.
     */
    private val staleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var staleJob: Job? = null

    private val _noSkinContact = MutableStateFlow(false)

    /**
     * The strap is connected but reports no skin contact (C41).
     *
     * Readings in this state are **suppressed entirely** — not displayed and not
     * recorded — by explicit decision of the project owner (2026-08-11), after
     * the pod was taken off the belt and the app went on showing and storing a
     * rate. An off-body reading is not a measurement of anyone.
     *
     * The UI must read THIS rather than `latest?.sensorContact`, because `latest`
     * is now null whenever contact is lost, so the old condition could never
     * become true.
     *
     * Trade-off, recorded because it is real: contact detection fails in the
     * unhelpful direction. A dry or loosely fitted strap can report no contact
     * while genuinely on a patient's chest, so this suppression can discard real
     * data from exactly the patients whose skin contact is worst. That is why
     * [suppressedNoContact] counts what was dropped instead of discarding it
     * silently — a wear that produces nothing but a large count is a strap
     * problem, and it should be possible to see that.
     */
    val noSkinContact = _noSkinContact.asStateFlow()

    /** Readings dropped because the strap reported no skin contact, this connection. */
    @Volatile
    var suppressedNoContact: Int = 0
        private set

    private val _signalLost = MutableStateFlow(false)

    /** True when the link is up but no reading has arrived for
     *  [Tuning.HR_STALE_AFTER_SEC]. Surfaces as "no signal", not as a rate. */
    val signalLost = _signalLost.asStateFlow()

    private val _latest = MutableStateFlow<HrSample?>(null)
    val latest = _latest.asStateFlow()

    /** Every sample, for recorders. Buffered so slow collectors don't drop beats. */
    private val _samples = MutableSharedFlow<HrSample>(replay = 0, extraBufferCapacity = 256)
    val samples = _samples.asSharedFlow()

    private val _battery = MutableStateFlow<Int?>(null)
    val battery = _battery.asStateFlow()

    private val _deviceName = MutableStateFlow<String?>(null)
    val deviceName = _deviceName.asStateFlow()

    // ── PMD (Block 3.2) — raw ECG / accelerometer ────────────────────────────
    private val PMD_SERVICE: UUID = UUID.fromString(PmdProtocol.SERVICE_UUID.lowercase())
    private val PMD_CONTROL: UUID = UUID.fromString(PmdProtocol.CONTROL_UUID.lowercase())
    private val PMD_DATA: UUID = UUID.fromString(PmdProtocol.DATA_UUID.lowercase())

    /** True when the connected strap exposes PMD at all (the H10 does; a generic
     *  GATT strap does not — and must keep working exactly as before). */
    private val _pmdAvailable = MutableStateFlow(false)
    val pmdAvailable = _pmdAvailable.asStateFlow()

    private val _pmdStreaming = MutableStateFlow<Set<Int>>(emptySet())
    val pmdStreaming = _pmdStreaming.asStateFlow()

    /** Last control-point rejection, in words. Surfaced rather than swallowed —
     *  a refused START is otherwise indistinguishable from a quiet strap (C11/C12). */
    private val _pmdError = MutableStateFlow<String?>(null)
    val pmdError = _pmdError.asStateFlow()

    /** Delta-compressed frames we skipped. Counted, never silently dropped: a
     *  firmware that switches encoding must show up as a number, not as a gap. */
    private val _pmdCompressedSkipped = MutableStateFlow(0)
    val pmdCompressedSkipped = _pmdCompressedSkipped.asStateFlow()

    private val _pmdFrames = MutableSharedFlow<PmdFrame>(replay = 0, extraBufferCapacity = 256)
    val pmdFrames = _pmdFrames.asSharedFlow()

    /** Commands waiting for the previous GATT write to complete — the stack
     *  accepts exactly one outstanding operation at a time. */
    private val pmdQueue = ArrayDeque<ByteArray>()
    @Volatile private var pmdSetupDone = false

    /**
     * Whether we have actually LOOKED for the PMD service yet.
     *
     * [_pmdAvailable] alone cannot answer "does this strap have PMD" because it
     * starts false and so conflates *absent* with *not discovered yet*. A capture
     * started in that window was told "this strap does not expose PMD" — a claim
     * about the hardware — when the truth was "ask again in a moment", and the
     * command was dropped rather than queued. Same defect shape as the MTU race
     * above: a transient not-ready state reported as a permanent capability.
     */
    @Volatile private var pmdProbed = false
    /** One control-point write may be outstanding at a time (see drainPmdQueue). */
    @Volatile private var pmdWriteInFlight = false
    @Volatile private var accRateHz = Tuning.ACC_RATE_HZ

    /** Phone-clock anchor for PMD sample times, taken from the first frame of a
     *  streaming session (see [PmdClockAnchor] — the strap's own clock can be
     *  years out). Null until the first frame; reset whenever streaming restarts. */
    @Volatile private var pmdClockOffsetNs: Long? = null

    /** Strap-clock error in seconds, when it is large enough to matter. Published
     *  so a wrong strap clock is visible rather than silently corrected away. */
    private val _pmdClockDriftSec = MutableStateFlow<Long?>(null)
    val pmdClockDriftSec = _pmdClockDriftSec.asStateFlow()

    /** Called when a capture session begins so each session takes its own anchor. */
    fun resetPmdClockAnchor() {
        pmdClockOffsetNs = null
        _pmdClockDriftSec.value = null
    }

    private var appContext: Context? = null
    private var gatt: BluetoothGatt? = null
    private var scanCb: ScanCallback? = null
    /** True while the app wants the link up — drives the auto-reconnect loop. */
    @Volatile private var wantConnection = false
    @Volatile private var currentAddress: String? = null

    fun attach(context: Context) { appContext = context.applicationContext }

    private fun adapter() = (appContext?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun bluetoothEnabled(): Boolean = adapter()?.isEnabled == true

    // ── Scanning ────────────────────────────────────────────────────────────
    /** Filtered scan (HR service only — required for background scans anyway). */
    fun startScan() {
        val scanner = adapter()?.bluetoothLeScanner ?: return
        stopScan()
        _scanHits.value = emptyList()
        _state.value = HrConnState.SCANNING
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val hit = HrScanHit(result.device.address, result.device.name, result.rssi)
                val cur = _scanHits.value
                _scanHits.value = (cur.filter { it.address != hit.address } + hit).sortedByDescending { it.rssi }
            }
            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "scan failed: $errorCode")
                _state.value = HrConnState.DISCONNECTED
            }
        }
        scanCb = cb
        scanner.startScan(
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(HR_SERVICE)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            cb,
        )
    }

    fun stopScan() {
        val cb = scanCb ?: return
        scanCb = null
        runCatching { adapter()?.bluetoothLeScanner?.stopScan(cb) }
        if (_state.value == HrConnState.SCANNING) _state.value = HrConnState.DISCONNECTED
    }

    // ── Connection ──────────────────────────────────────────────────────────
    fun connect(address: String) {
        val ctx = appContext ?: return
        // Re-entry guard (C49). Two callers can ask for the same strap at once —
        // AutoWear on a presence event and the device screen on resume — and each
        // `connectGatt` registers another client against the SAME callback object.
        // Observed on device 2026-08-11 as duplicate callbacks at identical
        // millisecond timestamps from different threads, which double-fires every
        // PMD command and arms the staleness watchdog twice. Harmless in effect,
        // confusing in the log, and a second client is a real handle leak.
        if (wantConnection && currentAddress == address &&
            (_state.value == HrConnState.CONNECTING || _state.value == HrConnState.STREAMING)
        ) {
            Log.i(TAG, "already connecting/connected to $address — ignoring duplicate request")
            return
        }
        val device = runCatching { adapter()?.getRemoteDevice(address) }.getOrNull() ?: return
        stopScan()
        disconnectInternal()
        wantConnection = true
        currentAddress = address
        _state.value = HrConnState.CONNECTING
        gatt = device.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        wantConnection = false
        currentAddress = null
        disconnectInternal()
        _state.value = HrConnState.DISCONNECTED
        _latest.value = null
        _battery.value = null
        _deviceName.value = null
        staleJob?.cancel(); staleJob = null
        _signalLost.value = false
        _noSkinContact.value = false
        suppressedNoContact = 0
    }

    /**
     * Expire [latest] if nothing arrives within [Tuning.HR_STALE_AFTER_SEC].
     *
     * The value is cleared rather than flagged so that every existing consumer
     * gets the right behaviour for free: they all already handle a null sample
     * (it is the state before the first reading), whereas a new "is it fresh"
     * flag would have to be threaded through six call sites and any one of them
     * missing it would keep showing the stale number.
     */
    private fun armStaleWatchdog() {
        staleJob?.cancel()
        staleJob = staleScope.launch {
            delay(Tuning.HR_STALE_AFTER_SEC * 1000L)
            if (_latest.value != null) {
                Log.w(TAG, "no heart-rate reading for ${Tuning.HR_STALE_AFTER_SEC}s — " +
                    "link is up but the signal is gone (pod off the belt?)")
                _latest.value = null
                _signalLost.value = true
            }
        }
    }

    private fun disconnectInternal() {
        gatt?.let { g ->
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
        gatt = null
        // PMD subscriptions do not survive the link. Clearing this is what makes a
        // reconnect re-run the subscribe chain instead of writing commands into a
        // dead GATT and waiting forever for data that can never arrive.
        pmdSetupDone = false
        pmdWriteInFlight = false
        pmdClockOffsetNs = null
        synchronized(pmdQueue) { pmdQueue.clear() }
        _pmdStreaming.value = emptySet()
        _pmdAvailable.value = false
        pmdProbed = false
    }

    /** Background re-acquisition: close the dead client, then reconnect with
     *  autoConnect=true so the stack completes it whenever the strap reappears. */
    private fun scheduleReconnect() {
        val ctx = appContext ?: return
        val addr = currentAddress ?: return
        if (!wantConnection) return
        _state.value = HrConnState.RECONNECTING
        disconnectInternal()
        val device = runCatching { adapter()?.getRemoteDevice(addr) }.getOrNull() ?: return
        gatt = device.connectGatt(ctx, true, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    // ── GATT plumbing ───────────────────────────────────────────────────────
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _deviceName.value = runCatching { g.device.name }.getOrNull()
                    // MTU FIRST, before service discovery.
                    //
                    // The default ATT MTU is 23 bytes — 20 of payload. A PMD raw-ECG
                    // frame is a 10-byte header plus 3 bytes per sample, so at 130 Hz
                    // it is far larger than 20. The H10 validates the negotiated MTU
                    // when a stream is requested and rejects it with control-point
                    // error 10, "invalid MTU" — which is what the strap was reporting.
                    // Standard HR notifications fit in the default MTU, which is why
                    // this only ever surfaced on the raw path.
                    //
                    // Service discovery is chained from onMtuChanged so the two never
                    // overlap; this file's rule is one GATT operation at a time.
                    if (!g.requestMtu(DESIRED_MTU)) {
                        Log.w(TAG, "requestMtu was refused outright; continuing at the default MTU")
                        g.discoverServices()
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    // The MTU belongs to the link, not the device: a reconnect
                    // renegotiates from scratch. Leaving a stale value here would let
                    // the guard below pass on a link that has not been negotiated yet.
                    negotiatedMtu = DEFAULT_ATT_MTU
                    mtuSettled = false
                    if (wantConnection) scheduleReconnect()
                    else _state.value = HrConnState.DISCONNECTED
                }
            }
        }

        /**
         * The negotiated MTU, then discovery.
         *
         * Whatever the peer grants is authoritative — [DESIRED_MTU] is only a request.
         * The value is retained so the raw-capture path can refuse to ask for a stream
         * the link cannot carry, rather than letting the strap reject it and surfacing
         * a bare "invalid MTU" to the user.
         */
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            negotiatedMtu = if (status == BluetoothGatt.GATT_SUCCESS) mtu else DEFAULT_ATT_MTU
            mtuSettled = true
            Log.i(TAG, "MTU negotiated: $negotiatedMtu (payload $attPayloadBytes B, " +
                "status=$status, requested=$DESIRED_MTU)")
            // Release any PMD command that arrived while negotiation was in flight.
            if (pmdSetupDone) drainPmdQueue(g)
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { scheduleReconnect(); return }
            // PMD availability is a property of the discovered GATT table, not of
            // whether we have finished subscribing. Deciding it here means a
            // capture started mid-setup waits instead of being told the strap
            // cannot do something it can.
            val hasPmd = g.getService(PMD_SERVICE)?.getCharacteristic(PMD_DATA) != null
            _pmdAvailable.value = hasPmd
            pmdProbed = true
            if (!hasPmd) Log.w(TAG, "no PMD service on this strap — raw capture unavailable")
            // GATT ops must run one at a time: read battery first, then (in its
            // callback) enable HR notifications.
            val batteryChar = g.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)
            if (batteryChar != null) {
                if (!g.readCharacteristic(batteryChar)) enableHrNotifications(g)
            } else {
                enableHrNotifications(g)
            }
        }

        // API 33+ race-free read callback; the legacy override below covers 31/32.
        override fun onCharacteristicRead(
            g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) { handleRead(g, characteristic.uuid, value, status) }

        @Deprecated("Legacy pre-33 callback")
        override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                handleRead(g, characteristic.uuid, characteristic.value ?: ByteArray(0), status)
            }
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray,
        ) { handleNotify(characteristic.uuid, value) }

        @Deprecated("Legacy pre-33 callback")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                handleNotify(characteristic.uuid, characteristic.value ?: ByteArray(0))
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            // One GATT operation at a time: each completion starts the next step
            // of the subscribe chain. HR first — it is the Block 2 path and must
            // come up whether or not this strap has PMD at all.
            when (descriptor.characteristic.uuid) {
                HR_MEASUREMENT -> {
                    if (status == BluetoothGatt.GATT_SUCCESS) _state.value = HrConnState.STREAMING
                    subscribePmdData(g)
                }
                PMD_DATA -> subscribePmdControl(g)
                PMD_CONTROL -> {
                    pmdSetupDone = true
                    drainPmdQueue(g)
                }
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int,
        ) {
            if (characteristic.uuid == PMD_CONTROL) {
                pmdWriteInFlight = false
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    _pmdError.value = "control-point write failed (status $status)"
                }
                drainPmdQueue(g)
            }
        }
    }

    private fun handleRead(g: BluetoothGatt, uuid: UUID, value: ByteArray, status: Int) {
        if (uuid == BATTERY_LEVEL && status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) {
            _battery.value = value[0].toInt() and 0xFF
        }
        // Battery read (success or not) is the first op — chain the HR subscribe next.
        enableHrNotifications(g)
    }

    private fun handleNotify(uuid: UUID, value: ByteArray) {
        when (uuid) {
            HR_MEASUREMENT -> {
                val m = HrParser.parse(value) ?: return
                if (m.sensorContact == false) {
                    // Off the body: show nothing, record nothing (C41). Deliberately
                    // before _latest and _samples, so neither the UI nor the
                    // recorder ever sees the value.
                    if (!_noSkinContact.value) {
                        Log.i(TAG, "strap reports no skin contact — suppressing readings")
                    }
                    suppressedNoContact++
                    _noSkinContact.value = true
                    _latest.value = null
                    // Do NOT cancel the stale watchdog here (C58). Cancelling it
                    // was the reason taking the strap off never registered as
                    // removal: `_latest` went null, the watchdog that would have
                    // set `signalLost` was torn down, PMD kept streaming so the
                    // link stayed up, and — because the H10 stops advertising
                    // while connected — CompanionDeviceManager could not see the
                    // strap disappear either. The wear then ran forever and the
                    // whole summary pipeline stayed blocked behind `closed = 0`.
                    // Leaving it armed lets it fire HR_STALE_AFTER_SEC after the
                    // last ACCEPTED reading, which is exactly what "off the body"
                    // means. It is not re-armed per no-contact packet, so a strap
                    // reporting no contact at 1 Hz still trips it on schedule.
                    return
                }
                if (_noSkinContact.value) {
                    Log.i(TAG, "skin contact restored after $suppressedNoContact suppressed readings")
                }
                _noSkinContact.value = false
                val sample = HrSample(System.currentTimeMillis(), m.hr, m.rrMs, m.sensorContact)
                _latest.value = sample
                _signalLost.value = false
                armStaleWatchdog()
                _samples.tryEmit(sample)
            }
            PMD_CONTROL -> handlePmdControlResponse(value)
            PMD_DATA -> handlePmdData(value)
        }
    }

    // ── PMD ─────────────────────────────────────────────────────────────────

    /** Ask for raw ECG at 130 Hz. No-op on a strap without PMD. */
    /**
     * Minimum payload a raw PMD stream is worth attempting.
     *
     * A frame is a 10-byte header plus 3 bytes per sample. At the default 20-byte
     * payload only three samples fit, and the H10 rejects the request outright with
     * control-point error 10, "invalid MTU". This floor is deliberately modest: it
     * catches the un-negotiated case without second-guessing what the strap will
     * accept, which is the strap's decision to make.
     */
    /** PMD control-point code 6: the strap is already in the requested state. */
    private const val PMD_ALREADY_IN_STATE = 6

    private const val MIN_RAW_PAYLOAD_BYTES = 64

    /**
     * True when the link can carry raw PMD frames. False means the MTU was never
     * negotiated or the peer granted too little.
     */
    val canStreamRaw: Boolean get() = attPayloadBytes >= MIN_RAW_PAYLOAD_BYTES

    fun startEcg() {
        // Do NOT drop the request when the MTU is not yet known — enqueuePmd holds
        // commands until the link is ready, and dropping turns a 26 ms startup race
        // into a permanently missing ECG stream.
        //
        // Only refuse once negotiation has actually concluded and the result is
        // genuinely too small, which is a real fault worth reporting rather than a
        // race worth waiting out.
        if (mtuSettled && !canStreamRaw) {
            val msg = "link cannot carry raw ECG: $attPayloadBytes B payload, need >= $MIN_RAW_PAYLOAD_BYTES"
            Log.w(TAG, msg)
            _pmdError.value = msg
            return
        }
        enqueuePmd(PmdProtocol.startEcgCommand())
    }

    /** Ask for accelerometer at [rateHz]; the rate is remembered so incoming
     *  frames can be timestamped per sample. */
    fun startAcc(rateHz: Int = Tuning.ACC_RATE_HZ) {
        accRateHz = rateHz
        enqueuePmd(PmdProtocol.startAccCommand(sampleRateHz = rateHz))
    }

    fun stopPmd(measurementType: Int) = enqueuePmd(PmdProtocol.stopCommand(measurementType))

    fun stopAllPmd() {
        _pmdStreaming.value.forEach { stopPmd(it) }
    }

    private fun enqueuePmd(command: ByteArray) {
        val g = gatt ?: return
        if (pmdProbed && !_pmdAvailable.value) {
            // Discovery completed and the service genuinely is not there.
            _pmdError.value = "this strap does not expose PMD (raw ECG/accelerometer)"
            return
        }
        // Not probed yet: the link is still coming up. Queue it — drainPmdQueue is
        // re-entered from onMtuChanged and from the PMD_CONTROL subscribe, so
        // whichever finishes last releases the command.
        synchronized(pmdQueue) { pmdQueue.addLast(command) }
        // Both gates matter: PMD notifications subscribed, AND the MTU settled.
        // onMtuChanged and the PMD setup callback each re-drain, so whichever
        // completes last releases the queue.
        if (pmdSetupDone && mtuSettled) drainPmdQueue(g)
    }

    /**
     * The BLE stack accepts exactly ONE outstanding write, so the queue serialises
     * them — but serialising is not enough on its own.
     *
     * ⚠️ Found on hardware 2026-07-26 (IMPROVEMENTS C14): this used to pop the
     * command and then write it, ignoring the write's return value, and it was
     * called immediately on enqueue even while a write was already in flight. So
     * the ACC start went out, the duty cycle enqueued the ECG start a moment
     * later, `writeCharacteristic` refused it because the stack was busy — and the
     * popped command was **gone**. The strap never started ECG, and 30 s later
     * answered our stop with "already in state". Nothing in the logs said a
     * command had been dropped, because nothing had looked.
     *
     * Two rules now, and both are load-bearing:
     *  1. **Never more than one write in flight** — `onCharacteristicWrite` is what
     *     releases the next one.
     *  2. **Peek, write, and only remove once the stack accepted it.** A refused
     *     write leaves the command at the head of the queue for the next drain, so
     *     a busy radio delays a command instead of losing it.
     */
    private fun drainPmdQueue(g: BluetoothGatt) {
        val ctrl = g.getService(PMD_SERVICE)?.getCharacteristic(PMD_CONTROL) ?: return
        val next = synchronized(pmdQueue) {
            if (pmdWriteInFlight) return          // a write is outstanding; wait for its callback
            pmdQueue.firstOrNull() ?: return
        }
        val accepted = if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ctrl, next, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                ctrl.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ctrl.value = next
                g.writeCharacteristic(ctrl)
            }
        }
        if (accepted) {
            synchronized(pmdQueue) {
                pmdQueue.removeFirstOrNull()
                pmdWriteInFlight = true
            }
        } else {
            // Stays queued. The in-flight write's callback will drain again.
            Log.w(TAG, "PMD control write refused by the stack; command kept queued")
        }
    }

    private fun subscribePmdData(g: BluetoothGatt) {
        val ch = g.getService(PMD_SERVICE)?.getCharacteristic(PMD_DATA)
        if (ch == null) { _pmdAvailable.value = false; return }
        _pmdAvailable.value = true
        enableNotify(g, ch, indication = false)
    }

    private fun subscribePmdControl(g: BluetoothGatt) {
        val ch = g.getService(PMD_SERVICE)?.getCharacteristic(PMD_CONTROL) ?: return
        // The control point INDICATES (acknowledged) rather than notifies — that
        // acknowledgement is how we learn a command was rejected.
        enableNotify(g, ch, indication = true)
    }

    private fun enableNotify(g: BluetoothGatt, ch: BluetoothGattCharacteristic, indication: Boolean) {
        g.setCharacteristicNotification(ch, true)
        val cccd = ch.getDescriptor(CCCD) ?: return
        val value = if (indication) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(cccd, value)
        } else {
            @Suppress("DEPRECATION")
            run { cccd.value = value; g.writeDescriptor(cccd) }
        }
    }

    private fun handlePmdControlResponse(value: ByteArray) {
        val r = PmdProtocol.parseControlResponse(value) ?: return
        if (r.isSuccess) {
            _pmdError.value = null
            when (r.opcode) {
                0x02 -> _pmdStreaming.value = _pmdStreaming.value + r.measurementType
                0x03 -> _pmdStreaming.value = _pmdStreaming.value - r.measurementType
            }
        } else if (r.errorCode == PMD_ALREADY_IN_STATE) {
            // NOT a refusal (C46). "Already in state" means the strap is already
            // doing what we asked: after a START the stream IS running, after a
            // STOP it is already stopped. The old code reported "strap refused
            // ECG" and then recorded the OPPOSITE of the truth —
            // `_pmdStreaming - measurementType` — so the app believed a live
            // stream was off. The duty cycle then re-requested it, got the same
            // response, and looped, which is what filled the log on 2026-08-11.
            //
            // It became reachable constantly once C44 started re-requesting
            // streams after a reconnect, where the strap has often kept them.
            _pmdError.value = null
            _pmdStreaming.value = when (r.opcode) {
                0x02 -> _pmdStreaming.value + r.measurementType
                0x03 -> _pmdStreaming.value - r.measurementType
                else -> _pmdStreaming.value
            }
            Log.i(TAG, "PMD already in the requested state: op=${r.opcode} type=${r.measurementType}")
        } else {
            // Loudly. A refused START is otherwise just… no data (C12's shape).
            val what = if (r.measurementType == PmdProtocol.TYPE_ECG) "ECG" else "accelerometer"
            _pmdError.value = "strap refused $what: ${r.message}"
            Log.w(TAG, "PMD control error: op=${r.opcode} type=${r.measurementType} ${r.message}")
            _pmdStreaming.value = _pmdStreaming.value - r.measurementType
        }
    }

    private fun handlePmdData(value: ByteArray) {
        val h = PmdProtocol.parseHeader(value) ?: return
        if (h.isCompressed) {
            _pmdCompressedSkipped.value = _pmdCompressedSkipped.value + 1
            return
        }
        val bytesPerSample = when (h.measurementType) {
            PmdProtocol.TYPE_ECG -> RawChunkFormat.ECG_BYTES_PER_SAMPLE
            PmdProtocol.TYPE_ACC -> RawChunkFormat.ACC_BYTES_PER_SAMPLE
            else -> return
        }
        val body = value.size - 10
        val count = body / bytesPerSample
        if (count <= 0) return
        val rate = if (h.measurementType == PmdProtocol.TYPE_ECG) ECG_RATE_HZ else accRateHz
        // Trim any partial trailing sample rather than archiving a torn value.
        val payload = value.copyOfRange(10, 10 + count * bytesPerSample)
        val periodNs = 1_000_000_000L / rate

        // Anchor the strap's clock to the phone's, once per streaming session
        // (C18). Without this a strap whose clock is wrong writes chunk times
        // years out, and a doctor's request for "this morning" matches nothing.
        val phoneNowNs = System.currentTimeMillis() * 1_000_000L
        val offset = pmdClockOffsetNs ?: PmdClockAnchor.offsetNs(h.unixNs, phoneNowNs).also {
            pmdClockOffsetNs = it
            if (PmdClockAnchor.isImplausible(h.unixNs, phoneNowNs)) {
                val drift = PmdClockAnchor.driftSeconds(h.unixNs, phoneNowNs)
                _pmdClockDriftSec.value = drift
                Log.w(TAG, "strap clock is ${drift}s off the phone; anchoring PMD samples to the phone clock")
            }
        }
        val anchoredLastSampleNs = PmdClockAnchor.correct(h.unixNs, offset)
        _pmdFrames.tryEmit(
            PmdFrame(
                channel = if (h.measurementType == PmdProtocol.TYPE_ACC) RawChunkFormat.CHANNEL_ACC
                else RawChunkFormat.CHANNEL_ECG,
                firstSampleUnixNs = anchoredLastSampleNs - (count - 1) * periodNs,
                sampleCount = count,
                sampleRateHz = rate,
                payload = payload,
            ),
        )
    }

    private const val ECG_RATE_HZ = 130

    private fun enableHrNotifications(g: BluetoothGatt) {
        val hrChar = g.getService(HR_SERVICE)?.getCharacteristic(HR_MEASUREMENT) ?: run {
            Log.w(TAG, "no HR service on device"); return
        }
        g.setCharacteristicNotification(hrChar, true)
        val cccd = hrChar.getDescriptor(CCCD) ?: return
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        } else {
            @Suppress("DEPRECATION")
            run {
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(cccd)
            }
        }
    }
}
