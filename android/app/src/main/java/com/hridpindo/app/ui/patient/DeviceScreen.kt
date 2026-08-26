package com.hridpindo.app.ui.patient

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.SettingsStore
import com.hridpindo.app.data.ValidationDefaults
import com.hridpindo.app.data.ble.HrBle
import com.hridpindo.app.data.ble.HrConnState
import com.hridpindo.app.data.ble.HrRecorder
import com.hridpindo.app.data.ble.HrSyncWorker
import com.hridpindo.app.data.ble.CaptureMode
import com.hridpindo.app.data.ble.PhonelessImport
import com.hridpindo.app.data.ble.PmdCapture
import com.hridpindo.app.data.ble.PolarH10
import com.hridpindo.app.data.ble.RawUploadWorker
import com.hridpindo.app.data.ble.StorageGuard
import com.hridpindo.app.data.ble.StrapPresence
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpOutlineButton
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.IconChip
import com.hridpindo.app.ui.SectionTitle
import com.hridpindo.app.ui.theme.HpColors
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Runtime permissions the BLE strap needs (minSdk 31 ⇒ always the modern pair). */
val BLE_PERMS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

fun blePermsGranted(context: android.content.Context): Boolean =
    BLE_PERMS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

data class DeviceUi(
    val savedAddr: String? = null,
    // ── Automatic start when the strap is put on (Block 3.11) ──
    val autoWear: Boolean = false,
    val everything: Boolean = false,
    val associated: Boolean = false,
    val autoError: String? = null,
    /** True while the system pairing chooser is open. Suppresses auto-reconnect,
     *  because a CONNECTED strap stops advertising and the chooser can then never
     *  find it (found on hardware 2026-08-03 as a discovery_timeout every time). */
    val pairing: Boolean = false,
    val savedName: String? = null,
    val restingRunning: Boolean = false,
    val restingSecondsLeft: Int = 0,
    val restingResult: String = "",   // editable bpm once measured
    val goldText: String = "",
    val studyMode: Boolean = false,
    val saved: Boolean = false,
    val error: String? = null,
    val pendingSessions: Int = 0,     // offline buffer awaiting upload
    val pendingSamples: Int = 0,
    val bufferError: String? = null,  // couldn't even read the local buffer
    val askConsent: Boolean = false,  // PDPO consent sheet is open (Block 3.9)
    val pendingMode: CaptureMode? = null,
    /** WHICH card asked for consent. Without this, accepting always resumed the
     *  continuous path — so "Start recording on the strap" silently started a
     *  phone-side capture instead (found on device, IMPROVEMENTS C15). */
    val pendingPhoneless: Boolean = false,
    // ── Phoneless wear (Block 3.8b) ──
    val phRecording: Boolean = false,
    val phStored: List<PolarH10.StoredRecording> = emptyList(),
    val phBusy: Boolean = false,
    val phMessage: String? = null,
    /** Consent-flow failures. Rendered next to whichever card asked for consent —
     *  `error` is only shown inside the resting-HR card far down the screen, so
     *  routing it there made a refusal look like nothing happening at all (C11:
     *  never swallow the reason). */
    val consentError: String? = null,
)

class DeviceViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val _s = MutableStateFlow(DeviceUi())
    val s = _s.asStateFlow()
    private var restingJob: Job? = null

    init {
        HrBle.attach(app)
        // The Polar SDK runs alongside the generic GATT client (BLOCK3 §3.8b):
        // GATT keeps the validated live-streaming path, the SDK adds what the
        // standard cannot reach — the strap's own memory, its clock and its DIS.
        PolarH10.init(app)
        viewModelScope.launch { store.hrDeviceAddrFlow.collect { _s.value = _s.value.copy(savedAddr = it) } }
        viewModelScope.launch { store.hrDeviceNameFlow.collect { _s.value = _s.value.copy(savedName = it) } }
        viewModelScope.launch { store.studyModeFlow.collect { _s.value = _s.value.copy(studyMode = it) } }
        viewModelScope.launch { store.autoWearFlow.collect { _s.value = _s.value.copy(autoWear = it) } }
        viewModelScope.launch { store.everythingFlow.collect { _s.value = _s.value.copy(everything = it) } }
        refreshAssociation()
        refreshPending()
    }

    /** Whether the system is watching for this strap on our behalf. Read from the
     *  platform rather than cached, because the patient can revoke the
     *  association from Settings at any time and a stale "on" would be a lie. */
    fun refreshAssociation() {
        val ctx = getApplication<Application>()
        _s.value = _s.value.copy(associated = StrapPresence.associatedAddresses(ctx).isNotEmpty())
    }

    /**
     * Turn automatic capture on or off. Turning it ON requires an association —
     * without one the system will never wake us, so the toggle would silently
     * promise something it cannot deliver.
     */
    fun setAutoWear(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !_s.value.associated) {
                _s.value = _s.value.copy(autoError = "Pair the strap with your phone first.")
                return@launch
            }
            store.setAutoWear(enabled)
            _s.value = _s.value.copy(autoError = null)
        }
    }

    fun onAssociated(address: String, name: String?) {
        viewModelScope.launch {
            store.setHrDevice(address, name)
            StrapPresence.startObserving(getApplication(), address)
            refreshAssociation()
            // Pairing is an explicit act with one obvious intent; making them then
            // hunt for a switch would be the same friction in a new place.
            store.setAutoWear(true)
        }
    }

    fun forgetAssociation() {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            StrapPresence.associatedAddresses(ctx).forEach { StrapPresence.forget(ctx, it) }
            store.setAutoWear(false)
            refreshAssociation()
        }
    }

    fun setEverything(v: Boolean) { viewModelScope.launch { store.setEverything(v) } }

    fun setAutoError(msg: String?) { _s.value = _s.value.copy(autoError = msg) }

    /**
     * Prepare for the system pairing chooser.
     *
     * The strap must be **advertising** for the chooser to see it, and a Polar
     * H10 stops advertising the moment something connects to it. Since this
     * screen auto-reconnects to the saved strap on entry, tapping "pair" while
     * already connected produced a discovery timeout every single time, with no
     * indication why. Dropping the link first, and holding auto-reconnect off
     * until the chooser closes, is what makes pairing possible at all.
     */
    fun beginPairing() {
        _s.value = _s.value.copy(pairing = true, autoError = null)
        HrBle.disconnect()
    }

    /** Chooser closed, whatever the outcome. Let the strap be picked up again. */
    fun endPairing() {
        _s.value = _s.value.copy(pairing = false)
        val addr = _s.value.savedAddr ?: return
        viewModelScope.launch {
            // The strap needs a moment to resume advertising before a connect
            // attempt will succeed.
            kotlinx.coroutines.delay(1200)
            if (!_s.value.pairing) HrBle.connect(addr)
        }
    }

    /** Offline-buffer status (drives the "cloud sync" card + the §8 offline test).
     *  Guarded: an uncaught throw here used to take the whole screen down. */
    fun refreshPending() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { HrRecorder.store(getApplication()).pendingCounts() }
                .onSuccess { pc ->
                    _s.value = _s.value.copy(
                        pendingSessions = pc.sessions, pendingSamples = pc.samples, bufferError = null,
                    )
                }
                .onFailure { e ->
                    _s.value = _s.value.copy(bufferError = e.message ?: "Could not read the offline buffer")
                }
        }
    }

    /**
     * Starts a continuous wear. The patient id is resolved FIRST: without it the
     * heart-rate half of the wear has nobody to attribute to, and a recording that
     * cannot be attributed is a recording that never reaches a doctor.
     */
    fun startCapture(mode: CaptureMode) {
        viewModelScope.launch {
            val pid = PatientRepo.appUserId()
            if (pid == null) {
                _s.value = _s.value.copy(error = "Not signed in.")
                return@launch
            }
            // PDPO consent gate (BLOCK3 §6.5). hasConsent() fails CLOSED — a
            // network error blocks capture and re-asks rather than assuming
            // agreement, because the fail-open direction is the one that
            // collects data nobody agreed to.
            if (!PatientRepo.hasConsent()) {
                _s.value = _s.value.copy(askConsent = true, pendingMode = mode, pendingPhoneless = false)
                return@launch
            }
            // "Record everything" governs any capture, not only the automatic
            // one — otherwise the same switch would mean different things
            // depending on how recording happened to start.
            val effective = if (_s.value.everything) CaptureMode.RESEARCH else mode
            PmdCapture.start(getApplication(), effective, patientId = pid)
        }
    }

    fun declineConsent() {
        _s.value = _s.value.copy(askConsent = false, pendingMode = null, pendingPhoneless = false)
    }

    fun clearConsentError() { _s.value = _s.value.copy(consentError = null) }

    // ── Phoneless wear (Block 3.8b) ──────────────────────────────────────

    /** The strap is the only source of truth for whether it is recording — a
     *  recording survives app restarts, so a local flag would drift out of step. */
    fun refreshPhoneless() {
        viewModelScope.launch {
            val status = PolarH10.recordingStatus()
            val stored = PolarH10.listRecordings()
            _s.value = _s.value.copy(phRecording = status?.first == true, phStored = stored)
        }
    }

    fun startPhoneless() {
        viewModelScope.launch {
            if (!PatientRepo.hasConsent()) {
                // Recording on the strap is still continuous monitoring — the same
                // consent applies, and it is asked for the same way.
                _s.value = _s.value.copy(
                    askConsent = true, pendingMode = CaptureMode.AMBULATORY, pendingPhoneless = true,
                )
                return@launch
            }
            _s.value = _s.value.copy(phBusy = true, phMessage = null, consentError = null)
            // Sync the clock FIRST: the strap stamps the recording itself, so a
            // drifted clock slides the whole wear along the day.
            PolarH10.syncClock()
            val id = java.util.UUID.randomUUID().toString()
            val r = PolarH10.startPhonelessRecording(sessionId = id, recordRr = true)
            _s.value = _s.value.copy(
                phBusy = false,
                phMessage = r.exceptionOrNull()?.message,
            )
            refreshPhoneless()
        }
    }

    fun stopPhoneless() {
        viewModelScope.launch {
            _s.value = _s.value.copy(phBusy = true)
            val r = PolarH10.stopPhonelessRecording()
            _s.value = _s.value.copy(phBusy = false, phMessage = r.exceptionOrNull()?.message)
            refreshPhoneless()
        }
    }

    fun importPhoneless(rec: PolarH10.StoredRecording, importedLabel: String) {
        viewModelScope.launch {
            val pid = PatientRepo.appUserId() ?: return@launch
            _s.value = _s.value.copy(phBusy = true, phMessage = null)
            val drift = PolarH10.readClockDriftMs()
            val res = PhonelessImport.import(getApplication(), pid, rec, recordedRr = true, driftMs = drift)
            _s.value = _s.value.copy(
                phBusy = false,
                phMessage = res.error ?: listOfNotNull(importedLabel, res.clockWarning).joinToString(" "),
            )
            refreshPhoneless()
            refreshPending()
        }
    }

    /** Records WHICH wording was accepted, then starts. If the consent write
     *  fails we do not start: an unrecorded consent is, for audit purposes, no
     *  consent at all. */
    fun acceptConsent() {
        viewModelScope.launch {
            val mode = _s.value.pendingMode ?: CaptureMode.AMBULATORY
            val phoneless = _s.value.pendingPhoneless
            val ok = PatientRepo.grantConsent()
            _s.value = _s.value.copy(askConsent = false, pendingMode = null, pendingPhoneless = false)
            if (!ok) {
                _s.value = _s.value.copy(
                    consentError = "Could not save your permission, so recording did not start. " +
                        "Check your connection and try again.",
                )
                return@launch
            }
            val pid = PatientRepo.appUserId() ?: return@launch
            // Resume the action the patient actually asked for. Defaulting to the
            // continuous path made the phoneless button start the wrong recording.
            if (phoneless) startPhoneless() else PmdCapture.start(getApplication(), mode, patientId = pid)
        }
    }

    /** Manual push, then re-check a few times while the worker drains the buffer. */
    fun syncNow() {
        HrSyncWorker.enqueueNow(getApplication())
        // Also chase anything a doctor has asked for — "Sync now" should mean
        // everything, not just the summaries.
        RawUploadWorker.enqueueNow(getApplication())
        viewModelScope.launch {
            repeat(5) {
                delay(2000)
                refreshPending()
            }
        }
    }

    fun startScan() = HrBle.startScan()
    fun stopScan() = HrBle.stopScan()

    fun connect(address: String, name: String?) {
        HrBle.connect(address)
        // connectToDevice accepts a BT address as well as a Polar device id, so
        // the address we already scanned is enough — no second discovery pass.
        PolarH10.connect(address)
        viewModelScope.launch {
            store.setHrDevice(address, name)
            refreshPhoneless()
        }
    }

    fun disconnect() {
        HrBle.disconnect()
        PolarH10.disconnect()
    }

    fun forget() {
        HrBle.disconnect()
        viewModelScope.launch { store.clearHrDevice() }
    }

    /** 60-second seated average → editable value the patient confirms. */
    fun startResting() {
        if (_s.value.restingRunning) return
        _s.value = _s.value.copy(restingRunning = true, restingSecondsLeft = 60, restingResult = "", saved = false, error = null)
        restingJob = viewModelScope.launch {
            val hrs = mutableListOf<Int>()
            // Drop non-positive readings, exactly as TestHrCapture does. A single
            // hr = 0 dropout inside the 60-second window drags the mean down, and
            // this average is written to `vitals.heart_rate` — which is what the
            // server-side alert engine evaluates. Unfiltered, a radio glitch could
            // raise a bradycardia alert on a patient whose rate was fine (C65).
            val collector = launch { HrBle.samples.collect { if (it.hr > 0) hrs.add(it.hr) } }
            for (left in 60 downTo 1) {
                _s.value = _s.value.copy(restingSecondsLeft = left)
                delay(1000)
            }
            collector.cancel()
            val avg = if (hrs.isEmpty()) null else hrs.average()
            _s.value = _s.value.copy(
                restingRunning = false,
                restingResult = avg?.let { kotlin.math.round(it).toInt().toString() } ?: "",
                error = if (avg == null) "No signal received — check the strap." else null,
            )
        }
    }

    fun cancelResting() {
        restingJob?.cancel()
        restingJob = null
        _s.value = _s.value.copy(restingRunning = false, restingSecondsLeft = 0)
    }

    fun onEditResting(v: String) { _s.value = _s.value.copy(restingResult = v.filter { it.isDigit() }.take(3)) }
    fun onGold(v: String) { _s.value = _s.value.copy(goldText = v.filter { it.isDigit() }.take(3)) }

    /** Saves to vitals (fires the server alert engine) + structured test_results. */
    fun saveResting() {
        val bpm = _s.value.restingResult.toIntOrNull()
        if (bpm == null || bpm !in 25..250) { _s.value = _s.value.copy(error = "Enter a valid heart rate."); return }
        viewModelScope.launch {
            try {
                val pid = PatientRepo.appUserId() ?: throw IllegalStateException("Not signed in.")
                PatientRepo.logVital(
                    buildJsonObject {
                        put("patient_id", pid)
                        put("heart_rate", bpm)
                        put("device_source", "ble_strap")
                    },
                )
                PatientRepo.logTestResult(
                    testType = ValidationDefaults.TEST_RESTING_HR,
                    method = "ble_strap",
                    primaryValue = bpm.toDouble(),
                    unit = "bpm",
                    secondary = buildJsonObject {
                        put("device_name", HrBle.deviceName.value)
                        put("window_s", 60)
                    },
                    goldValue = _s.value.goldText.toIntOrNull()?.toDouble(),
                    goldMethod = if (_s.value.goldText.isNotBlank()) ValidationDefaults.GOLD_MANUAL_PULSE else null,
                )
                HrSyncWorker.enqueueNow(getApplication())
                _s.value = _s.value.copy(saved = true, goldText = "", error = null)
            } catch (e: Exception) {
                _s.value = _s.value.copy(error = e.message ?: "Save failed.")
            }
        }
    }

    override fun onCleared() {
        // Scanning is screen-scoped; an established link is app-scoped (sessions keep it).
        HrBle.stopScan()
    }
}

@Composable
fun DeviceScreen(onBack: () -> Unit, vm: DeviceViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    val context = LocalContext.current
    val connState by HrBle.state.collectAsStateWithLifecycle()
    val hits by HrBle.scanHits.collectAsStateWithLifecycle()
    val latest by HrBle.latest.collectAsStateWithLifecycle()
    // Readings are suppressed while the strap is off the body (C41), so `latest`
    // is null then — the warning has to come from this instead.
    val noSkinContact by HrBle.noSkinContact.collectAsStateWithLifecycle()
    val battery by HrBle.battery.collectAsStateWithLifecycle()
    val deviceName by HrBle.deviceName.collectAsStateWithLifecycle()

    var permsGranted by remember { mutableStateOf(blePermsGranted(context)) }
    // POST_NOTIFICATIONS (33+) rides along for the session foreground-service
    // notification but must NOT gate BLE — only the scan/connect pair does.
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        permsGranted = blePermsGranted(context)
    }

    // OEM battery killers are the single biggest background-BLE threat (plan
    // §4.1 mitigation #2): surface the exemption until it is granted.
    val powerManager = remember { context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager }
    var batteryExempt by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { _ ->
        batteryExempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }
    // The system device-chooser result. A launcher rather than
    // startIntentSenderForResult so the result lands back in this composable
    // instead of MainActivity.onActivityResult, which knows nothing about straps.
    val associateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val addr = StrapPresence.addressFromChooserResult(result.data)
        if (addr != null) vm.onAssociated(addr, deviceName ?: s.savedName)
        else vm.refreshAssociation()
        vm.endPairing()
    }

    val wantedPerms = remember {
        if (android.os.Build.VERSION.SDK_INT >= 33) BLE_PERMS + Manifest.permission.POST_NOTIFICATIONS else BLE_PERMS
    }

    // Auto-reconnect the saved strap when arriving with permissions in hand.
    LaunchedEffect(permsGranted, s.savedAddr, s.pairing) {
        if (!s.pairing && permsGranted && s.savedAddr != null && connState == HrConnState.DISCONNECTED && HrBle.bluetoothEnabled()) {
            vm.connect(s.savedAddr!!, s.savedName)
        }
    }

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        TextButton(onClick = onBack, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Text("‹ ${t.navVitals}", color = c.accent, fontWeight = FontWeight.Bold)
        }
        Text(t.deviceTitle, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.deviceIntro, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(14.dp))

        if (!permsGranted) {
            HpCard {
                Text(t.btPermNeeded, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                HpButton(t.btGrant, onClick = { permLauncher.launch(wantedPerms) })
            }
            return@Column
        }
        if (!HrBle.bluetoothEnabled()) {
            HpCard { Text(t.btOff, color = c.warn, style = MaterialTheme.typography.bodyMedium) }
            Spacer(Modifier.height(12.dp))
        }

        // ── Connection status ──
        HpCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconChip(Icons.Outlined.MonitorHeart, c.accentSoft, c.accentInk)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        deviceName ?: s.savedName ?: t.deviceTitle,
                        color = c.ink, style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        when (connState) {
                            HrConnState.STREAMING -> t.stateConnected
                            HrConnState.CONNECTING -> t.stateConnecting
                            HrConnState.RECONNECTING -> t.stateReconnecting
                            HrConnState.SCANNING -> t.scanningLabel
                            else -> t.stateDisconnected
                        },
                        color = if (connState == HrConnState.STREAMING) c.good else c.ink3,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (battery != null) {
                    androidx.compose.material3.Icon(
                        Icons.Outlined.BatteryStd, contentDescription = t.batteryLabel,
                        tint = c.ink3, modifier = Modifier.size(16.dp),
                    )
                    Text("$battery%", color = c.ink2, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (connState == HrConnState.STREAMING) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (latest?.sensorContact == false) c.warn else c.good))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        latest?.let { "${it.hr} ${t.bpmUnit}" } ?: "—",
                        style = MaterialTheme.typography.headlineMedium, color = c.ink, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(t.liveHr, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }
                if (noSkinContact) {
                    Spacer(Modifier.height(4.dp))
                    Text(t.strapContactLost, color = c.warn, style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(10.dp))
                Row {
                    HpOutlineButton(t.disconnect, onClick = { vm.disconnect() }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    HpOutlineButton(t.forgetDevice, onClick = { vm.forget() }, modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // ── Battery-optimisation exemption (needed for pocketed live sessions) ──
        // ── Automatic start (Block 3.11) ──
        // The point of the whole feature: after this is set up, wearing the
        // strap is the only action. Placed above the battery card because an
        // OEM battery killer defeats it, and the two are read together.
        HpCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconChip(Icons.Outlined.MonitorHeart, c.accentSoft, c.accentInk)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.autoTitle, color = c.ink, style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (s.associated) t.autoOnHint else t.autoPairHint,
                        color = c.ink2, style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (s.associated) {
                    androidx.compose.material3.Switch(
                        checked = s.autoWear,
                        onCheckedChange = { vm.setAutoWear(it) },
                    )
                }
            }
            s.autoError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = c.warn, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(10.dp))
            if (!s.associated) {
                HpButton(t.autoPairCta, onClick = {
                    vm.beginPairing()
                    StrapPresence.requestAssociation(
                        context = context,
                        executor = ContextCompat.getMainExecutor(context),
                        onLaunch = { sender ->
                            runCatching {
                                associateLauncher.launch(
                                    androidx.activity.result.IntentSenderRequest.Builder(sender).build(),
                                )
                            }.onFailure { e -> vm.setAutoError(e.message) }
                        },
                        // The platform reports failures as bare codes such as
                        // "discovery_timeout", which means nothing to a patient.
                        // Show our own wording and keep the code only in the log.
                        onFailure = { msg ->
                            android.util.Log.w("StrapPresence", "pairing failed: $msg")
                            vm.setAutoError(t.autoPairFailed)
                            vm.endPairing()
                        },
                    )
                })
            } else {
                Text(
                    t.autoExplain,
                    color = c.ink3, style = MaterialTheme.typography.labelSmall,
                )
                Spacer(Modifier.height(12.dp))
                EverythingToggle(s, vm, t, c)
                // "Stop doing this automatically" removed 2026-08-12: the
                // "Start on its own" switch above already turns auto-wear off,
                // and two controls for one setting is a way to make a patient
                // wonder which one really applied. The button additionally forgot
                // the pairing, which is still reachable — Android Settings can
                // revoke the association, and `refreshAssociation()` reads the
                // platform rather than a cache, so the switch cannot go stale.
            }
        }
        Spacer(Modifier.height(12.dp))

        // Shown whether or not the strap is paired: it governs manual capture as
        // well, and hiding it behind pairing made it unreachable until a strap
        // was worn.
        if (!s.associated) {
            HpCard { EverythingToggle(s, vm, t, c) }
            Spacer(Modifier.height(12.dp))
        }
        if (false) {
            HpCard {
                // Full fidelity, no ECG duty cycle. Deliberately shown with its
                // cost, because that cost lands on the patient's battery and
                // their paid mobile data, not on ours.
                EverythingToggle(s, vm, t, c)
            }
        }
        Spacer(Modifier.height(12.dp))

        if (!batteryExempt) {
            HpCard {
                Text(t.batteryOptTitle, color = c.ink, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(t.batteryOptBody, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                HpOutlineButton(t.batteryOptBtn, onClick = {
                    batteryLauncher.launch(
                        android.content.Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:${context.packageName}"),
                        ),
                    )
                })
            }
            Spacer(Modifier.height(14.dp))
        }

        // ── Offline buffer / cloud sync status (§8 offline-first check) ──
        HpCard {
            val syncErr by HrSyncWorker.lastError.collectAsStateWithLifecycle()
            Text(t.syncTitle, color = c.ink, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            val rawErr by RawUploadWorker.lastError.collectAsStateWithLifecycle()
            if (s.pendingSessions == 0 && s.pendingSamples == 0 && s.bufferError == null) {
                // NOT "all strap data is synced" — that was false while raw chunks
                // sat on the phone, because this card only ever knew about the HR
                // buffer. Say what is actually true, and say where the rest lives.
                Text(t.syncSummariesDone, color = c.good, style = MaterialTheme.typography.bodySmall)
                // A failure with an empty buffer still matters (e.g. the upload
                // succeeded but housekeeping threw) — don't hide it behind "all done".
                if (syncErr != null) {
                    Spacer(Modifier.height(6.dp))
                    Text("${t.syncFailed}: $syncErr", color = c.warn, style = MaterialTheme.typography.labelSmall)
                }
            } else {
                if (s.bufferError != null) {
                    Text("${t.syncFailed}: ${s.bufferError}", color = c.alert, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(
                        "${t.syncWaiting}: ${s.pendingSessions} ${t.syncSessionsWord} · ${s.pendingSamples} ${t.syncSamplesWord}",
                        color = c.warn, style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (syncErr != null) {
                    Spacer(Modifier.height(6.dp))
                    Text("${t.syncFailed}: $syncErr", color = c.alert, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(2.dp))
                    Text(t.syncRetryHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }
            }

            // Raw upload / doctor requests are a SEPARATE path from the summary
            // buffer, so their failures belong here too — otherwise the card can
            // read "synced" while a requested waveform is failing to upload.
            rawErr?.let {
                Spacer(Modifier.height(6.dp))
                Text("${t.syncFailed}: $it", color = c.warn, style = MaterialTheme.typography.labelSmall)
            }

            Spacer(Modifier.height(8.dp))
            Text(t.syncRawNote, color = c.ink3, style = MaterialTheme.typography.labelSmall)

            // ALWAYS offered. It used to appear only when the buffer had something
            // pending — i.e. hidden exactly when a doctor's request was the only
            // thing outstanding, leaving no way to make the phone go and look.
            Spacer(Modifier.height(10.dp))
            HpOutlineButton(t.syncCheckRequests, onClick = { vm.syncNow() })
        }
        Spacer(Modifier.height(14.dp))

        // ── Continuous capture (Block 3.2) ──
        // Only offered with a live strap: the card exists to start/stop a real
        // recording and to show what it is actually doing — chunks written,
        // dropped frames, storage state, and any refusal from the strap. Those
        // numbers are the on-device diagnostic for an 18-hour wear; without them
        // "it recorded" is an assumption rather than an observation.
        if (connState == HrConnState.STREAMING) {
            val cap by PmdCapture.state.collectAsStateWithLifecycle()
            val pmdOk by HrBle.pmdAvailable.collectAsStateWithLifecycle()
            val pmdErr by HrBle.pmdError.collectAsStateWithLifecycle()
            HpCard {
                Text(t.capTitle, color = c.ink, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(t.capBody, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))

                if (!pmdOk) {
                    Text(t.capNoPmd, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(8.dp))
                }
                if (cap.active) {
                    Text(
                        "${t.capRecording} · ${if (cap.ecgStreaming) t.capEcgOn else t.capEcgWaiting}",
                        color = c.good, style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${cap.chunksClosed} chunks · ${fmtMb(cap.bytesWritten)} ${t.capWritten}",
                        color = c.ink2, style = MaterialTheme.typography.labelSmall,
                    )
                    if (cap.droppedFrames > 0) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${cap.droppedFrames} ${t.capDropped}",
                            color = c.warn, style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                when (cap.storage) {
                    StorageGuard.Decision.LOW -> {
                        Spacer(Modifier.height(6.dp))
                        Text(t.capStorageLow, color = c.warn, style = MaterialTheme.typography.labelSmall)
                    }
                    StorageGuard.Decision.STOP -> {
                        Spacer(Modifier.height(6.dp))
                        Text(t.capStorageStop, color = c.alert, style = MaterialTheme.typography.labelSmall)
                    }
                    else -> Unit
                }
                cap.error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = c.alert, style = MaterialTheme.typography.labelSmall)
                }
                s.consentError?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = c.alert, style = MaterialTheme.typography.labelSmall)
                }
                // A strap that refused a command must say so — silence and "no ECG
                // yet" look identical otherwise (IMPROVEMENTS C12).
                pmdErr?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = c.alert, style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(10.dp))
                if (cap.active) {
                    HpOutlineButton(t.capStop, onClick = {
                        PmdCapture.stop("user")
                        // Summarise + upload now rather than waiting for the 6-hourly
                        // pass: the patient just finished, and this is when they are
                        // most likely to still have a connection.
                        HrSyncWorker.enqueueNow(context)
                    })
                } else {
                    HpOutlineButton(t.capStart, onClick = { vm.startCapture(CaptureMode.AMBULATORY) })
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        // ── Phoneless wear (Block 3.8b) ──
        // Shown whenever the strap is connected, because the setup (clock sync,
        // starting the recording) needs a live link even though the wear itself
        // does not. The list of stored recordings is read from the strap, never
        // cached — a recording survives app restarts and battery changes.
        if (connState == HrConnState.STREAMING) {
            val polarInfo by PolarH10.info.collectAsStateWithLifecycle()
            LaunchedEffect(connState) { vm.refreshPhoneless() }
            HpCard {
                Text(t.phTitle, color = c.ink, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(t.phBody, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))

                Text(
                    if (s.phRecording) t.phRecording else t.phIdle,
                    color = if (s.phRecording) c.good else c.ink3,
                    style = MaterialTheme.typography.bodySmall,
                )

                // Firmware is worth showing: it identifies the instrument that
                // produced the data, and the dataset datasheet records it.
                polarInfo.firmware?.let {
                    Spacer(Modifier.height(4.dp))
                    Text("${t.phFirmware} $it", color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }

                s.phMessage?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = c.warn, style = MaterialTheme.typography.labelSmall)
                }
                s.consentError?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = c.alert, style = MaterialTheme.typography.labelSmall)
                }

                Spacer(Modifier.height(10.dp))
                if (s.phRecording) {
                    HpOutlineButton(t.phStop, onClick = { vm.stopPhoneless() })
                } else {
                    HpOutlineButton(t.phStart, onClick = { vm.startPhoneless() })
                }

                if (s.phStored.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text(t.phStored, color = c.ink, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(6.dp))
                    s.phStored.forEach { rec ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault())
                                    .format(java.util.Date(rec.date)),
                                color = c.ink2, style = MaterialTheme.typography.bodySmall,
                            )
                            HpOutlineButton(
                                if (s.phBusy) t.phImporting else t.phImport,
                                onClick = { vm.importPhoneless(rec, t.phImported) },
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Text(t.phNone, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        // ── PDPO consent (Block 3.9) ──
        // Shown BEFORE the first recording, never after. The text states what is
        // recorded, where it lives, for how long, and what the patient can do —
        // §6.5 requires the disclosure to live on the artefact, not in terms
        // nobody reads.
        if (s.askConsent) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { vm.declineConsent() }) {
                androidx.compose.foundation.layout.Column(
                    Modifier.verticalScroll(rememberScrollState()),
                ) {
                    HpCard {
                        Text(t.consentTitle, color = c.ink, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(10.dp))
                        listOf(t.consentWhat, t.consentWhere, t.consentHow, t.consentRights).forEach { para ->
                            Text(para, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                        }
                        Text(t.consentNotDiagnostic, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(14.dp))
                        HpButton(t.consentAgree, onClick = { vm.acceptConsent() }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        HpOutlineButton(t.consentDecline, onClick = { vm.declineConsent() }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        // ── Scan / pick ──
        if (connState != HrConnState.STREAMING) {
            SectionTitle(t.scan)
            Spacer(Modifier.height(8.dp))
            HpCard {
                Text(t.strapWearHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(10.dp))
                if (connState == HrConnState.SCANNING) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                        Spacer(Modifier.width(8.dp))
                        Text(t.scanningLabel, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { vm.stopScan() }) { Text(t.cancel, color = c.accent) }
                    }
                } else {
                    HpButton(t.scan, onClick = { vm.startScan() })
                }
                if (hits.isEmpty() && connState == HrConnState.SCANNING) {
                    Spacer(Modifier.height(8.dp))
                    Text(t.noStrapsFound, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }
                hits.forEach { hit ->
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Icon(
                            Icons.Outlined.Bluetooth, contentDescription = null, tint = c.accentInk,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(hit.name ?: hit.address, color = c.ink, style = MaterialTheme.typography.bodyMedium)
                            Text("${hit.rssi} dBm", color = c.ink3, style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(onClick = { vm.connect(hit.address, hit.name) }) {
                            Text(t.connect, color = c.accent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        // ── Resting HR capture ──
        if (connState == HrConnState.STREAMING) {
            SectionTitle(t.strapRestingTitle)
            Spacer(Modifier.height(8.dp))
            HpCard {
                Text(t.strapRestingDesc, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                when {
                    s.restingRunning -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
                            Spacer(Modifier.width(10.dp))
                            Text("${t.strapRestingRunning} ${s.restingSecondsLeft}s", color = c.ink2)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { vm.cancelResting() }) { Text(t.cancel, color = c.accent) }
                        }
                    }
                    s.restingResult.isNotBlank() || s.saved -> {
                        RestingResult(t, s, vm)
                    }
                    else -> HpButton(t.strapRestingStart, onClick = { vm.startResting() })
                }
                if (s.error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(s.error!!, color = c.alert, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RestingResult(t: Strings, s: DeviceUi, vm: DeviceViewModel) {
    val c = HpTheme.colors
    if (s.saved) {
        Text(t.strapRestingSaved, color = c.good, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        HpOutlineButton(t.strapRestingStart, onClick = { vm.startResting() })
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        HpTextField(s.restingResult, vm::onEditResting, t.heartRate, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(t.bpmUnit, color = c.ink3)
    }
    if (s.studyMode) {
        Spacer(Modifier.height(8.dp))
        HpTextField(s.goldText, vm::onGold, "${t.strapRestingTitle} — gold (manual pulse)", modifier = Modifier.fillMaxWidth())
    }
    Spacer(Modifier.height(10.dp))
    HpButton(t.save, onClick = { vm.saveResting() })
}

/** Decimal MB, matching how every size in BLOCK3_CONTINUOUS is quoted. */
private fun fmtMb(bytes: Long): String {
    if (bytes < 1_000_000L) return "${bytes / 1000} KB"
    return "${bytes / 1_000_000L}.${(bytes % 1_000_000L) / 100_000L} MB"
}


/** "Record everything": full fidelity, no ECG duty cycle. Shown with its cost,
 *  because that cost is paid in the patient's battery and their mobile data. */
@Composable
private fun EverythingToggle(s: DeviceUi, vm: DeviceViewModel, t: Strings, c: HpColors) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t.everythingTitle, color = c.ink, style = MaterialTheme.typography.bodyMedium)
            Text(t.everythingHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
        }
        androidx.compose.material3.Switch(
            checked = s.everything,
            onCheckedChange = { vm.setEverything(it) },
        )
    }
}
