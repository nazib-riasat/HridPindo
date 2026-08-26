package com.hridpindo.app.ui.patient

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.HcStatus
import com.hridpindo.app.data.HealthConnectManager
import com.hridpindo.app.data.PassiveWalkWorker
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.SettingsStore
import com.hridpindo.app.data.StepCounter
import com.hridpindo.app.data.TestHrCapture
import com.hridpindo.app.data.ble.HrBle
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.EmptyCard
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.KeepScreenOn
import com.hridpindo.app.ui.StrapStatusNote
import com.hridpindo.app.ui.theme.HpColors
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class WalkPhase { IDLE, RUNNING, RESULT }
enum class RunKind { CALIBRATE, SIXMWT, TWOMWT }

data class WalkResult(
    val kind: RunKind,
    val steps: Int,
    val durationSec: Int,
    val distanceM: Double?,
    val stepLengthM: Double?,
)

data class WalkUi(
    val phase: WalkPhase = WalkPhase.IDLE,
    val stepLengthM: Double? = null,
    val courseLengthText: String = "30",
    val kind: RunKind? = null,
    val running: Boolean = false,
    val secondsLeft: Int = 0,
    val elapsedSec: Int = 0,
    val steps: Int = 0,
    val result: WalkResult? = null,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val error: String? = null,
    val studyMode: Boolean = false,
    val goldText: String = "",
    // passive walk monitor (Health Connect)
    val hcStatus: HcStatus = HcStatus.UNKNOWN,
    val passiveSteps: Int = 0,
    val passiveDistanceM: Double? = null,
    val passiveLoading: Boolean = false,
)

class WalkTestViewModel(app: Application) : AndroidViewModel(app) {
    /** Heart rate during the walk, when a strap happens to be on. Optional by
     *  design: the test must work identically without one. */
    private val hrCapture = TestHrCapture(viewModelScope, app)

    private val store = SettingsStore(app)
    private val hc = HealthConnectManager(app)
    private val _s = MutableStateFlow(WalkUi())
    val s = _s.asStateFlow()
    private var timer: Job? = null

    init {
        viewModelScope.launch { _s.value = _s.value.copy(stepLengthM = store.stepLengthFlow.first()) }
        viewModelScope.launch {
            store.studyModeFlow.collect { sm -> _s.value = _s.value.copy(studyMode = sm) }
        }
    }

    /** The Health Connect read permissions the passive monitor needs (for the request launcher). */
    fun hcPermissions(): Set<String> = hc.permissions

    /** Re-read Health Connect status, recompute today's best 6-min walk, and auto-save it once a
     *  day (or when a later read beats the earlier peak). Safe to call on every screen entry. */
    fun refreshPassive() {
        viewModelScope.launch {
            val status = hc.status()
            _s.value = _s.value.copy(hcStatus = status)
            if (status != HcStatus.READY) return@launch
            // Best-effort background recompute now that we know HC is granted.
            PassiveWalkWorker.schedule(getApplication())
            _s.value = _s.value.copy(passiveLoading = true)
            try {
                val zone = ZoneId.systemDefault()
                val now = Instant.now()
                val startOfDay = LocalDate.now(zone).atStartOfDay(zone).toInstant()
                val peak = hc.peakWalk(startOfDay, now, 6)
                if (peak != null) {
                    val l = _s.value.stepLengthM
                    val dist = if (l != null) peak.steps * l else null
                    _s.value = _s.value.copy(passiveSteps = peak.steps, passiveDistanceM = dist)
                    val today = LocalDate.now(zone).toString()
                    val lastDate = store.passiveWalkDateFlow.first()
                    val lastSteps = store.passiveWalkStepsFlow.first()
                    if (today != lastDate || peak.steps > lastSteps) {
                        PatientRepo.logPassiveWalk(peak.steps, dist, l, peak.windowStart.toString())
                        store.setPassiveWalkLast(today, peak.steps)
                    }
                } else {
                    _s.value = _s.value.copy(passiveSteps = 0, passiveDistanceM = null)
                }
            } catch (_: Exception) {
                // wellness-grade & best-effort — a failed read just leaves the card empty
            } finally {
                _s.value = _s.value.copy(passiveLoading = false)
            }
        }
    }

    /** Called after the permission dialog returns; recompute regardless of the boolean (status() is
     *  authoritative — a partial grant still resolves to NEEDS_PERMISSION). */
    fun onHcPermissionResult() = refreshPassive()

    fun onCourseLength(v: String) { _s.value = _s.value.copy(courseLengthText = v) }
    fun onGold(v: String) { _s.value = _s.value.copy(goldText = v.filter { it.isDigit() || it == '.' }.take(6), error = null) }
    fun onSteps(n: Int) { if (_s.value.running) _s.value = _s.value.copy(steps = n) }

    fun startCalibrate() {
        timer?.cancel()
        _s.value = _s.value.copy(
            phase = WalkPhase.RUNNING, kind = RunKind.CALIBRATE, running = true,
            steps = 0, elapsedSec = 0, secondsLeft = 0, result = null, error = null, saved = false,
        )
        timer = viewModelScope.launch {
            while (isActive) { delay(1000); _s.value = _s.value.copy(elapsedSec = _s.value.elapsedSec + 1) }
        }
    }

    fun startTest(kind: RunKind) {
        hrCapture.start()
        val dur = if (kind == RunKind.SIXMWT) 360 else 120
        timer?.cancel()
        _s.value = _s.value.copy(
            phase = WalkPhase.RUNNING, kind = kind, running = true,
            steps = 0, elapsedSec = 0, secondsLeft = dur, result = null, error = null, saved = false,
        )
        timer = viewModelScope.launch {
            var left = dur
            while (left > 0 && isActive) {
                delay(1000); left--
                _s.value = _s.value.copy(secondsLeft = left, elapsedSec = dur - left)
            }
            if (isActive) finish()
        }
    }

    fun stop() { finish() }

    private fun finish() {
        timer?.cancel()
        val st = _s.value
        val kind = st.kind ?: return
        val steps = st.steps
        val dur = st.elapsedSec
        if (kind == RunKind.CALIBRATE) {
            val course = st.courseLengthText.trim().toDoubleOrNull()
            if (course == null || course <= 0 || steps <= 0) {
                _s.value = st.copy(phase = WalkPhase.RESULT, running = false, result = null, error = "Walk a positive distance with steps detected.")
                return
            }
            val l = course / steps
            viewModelScope.launch { store.setStepLength(l) }
            _s.value = st.copy(phase = WalkPhase.RESULT, running = false, stepLengthM = l, error = null, result = WalkResult(kind, steps, dur, course, l))
        } else {
            val l = st.stepLengthM
            val dist = if (l != null) steps * l else null
            _s.value = st.copy(phase = WalkPhase.RESULT, running = false, result = WalkResult(kind, steps, dur, dist, l))
        }
    }

    fun reset() {
        _s.value = _s.value.copy(
            phase = WalkPhase.IDLE, kind = null, running = false, result = null,
            error = null, saved = false, steps = 0, secondsLeft = 0, elapsedSec = 0, goldText = "",
        )
    }

    fun save(strideNotCalibratedMsg: String) {
        val st = _s.value
        val r = st.result ?: return
        if (r.kind == RunKind.CALIBRATE) return // stored locally; nothing to persist
        // Study mode: an optional taped-course distance makes this a validation pair.
        val gold = st.goldText.trim().toDoubleOrNull()
        if (st.studyMode && st.goldText.isNotBlank() && (gold == null || gold <= 0)) {
            _s.value = st.copy(error = "Enter a valid reference distance."); return
        }
        // Uncalibrated → the result is a step COUNT, which cannot be compared against a
        // reference distance in metres. Refuse the pairing loudly rather than storing a
        // mismatched-unit row into the validation study.
        if (st.studyMode && st.goldText.isNotBlank() && r.distanceM == null) {
            _s.value = st.copy(error = strideNotCalibratedMsg); return
        }
        _s.value = st.copy(saving = true, error = null)
        viewModelScope.launch {
            try {
                val type = if (r.kind == RunKind.SIXMWT) "6MWT" else "2MWT"
                hrCapture.stop()
                // The distance says how far they got; the heart-rate response
                // says what it cost them, and that is the half a clinician
                // reasons with. Absent without a strap rather than zeroed.
                val hr = hrCapture.result()
                PatientRepo.logWalkTest(
                    type, r.steps, r.durationSec, r.distanceM, r.stepLengthM,
                    goldDistanceM = if (st.studyMode) gold else null,
                    peakHr = hr.peakHr, meanHr = hr.meanHr,
                    hrNote = hrCapture.summary().ifBlank { null },
                    hrSessionId = hr.sessionId,
                )
                _s.value = _s.value.copy(saving = false, saved = true)
            } catch (e: Exception) {
                _s.value = _s.value.copy(saving = false, error = e.message ?: "Save failed.")
            }
        }
    }
}

private fun mmss(sec: Int): String = "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"

@Composable
fun WalkTestScreen(onBack: () -> Unit, vm: WalkTestViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    val context = LocalContext.current

    val stepCounter = remember { StepCounter(context) }
    var hasPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPerm = it }

    // Health Connect permission request (passive walk monitor). The contract input/output is a
    // Set<String> of health permissions; status() re-checks what was actually granted.
    val hcLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { vm.onHcPermissionResult() }

    LaunchedEffect(s.running, hasPerm) {
        if (s.running && hasPerm) stepCounter.start { n -> vm.onSteps(n) } else stepCounter.stop()
    }
    LaunchedEffect(Unit) { vm.refreshPassive() }
    DisposableEffect(Unit) { onDispose { stepCounter.stop() } }
    KeepScreenOn(s.running)

    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(20.dp)) {
        TextButton(onClick = onBack) { Text("‹ ${t.navExercise}", color = c.accent, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(4.dp))
        Text(t.walkTests, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.walkWellness, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(20.dp))

        when (s.phase) {
            WalkPhase.IDLE -> {
                PassiveWalkCard(t, c, s, onConnect = { hcLauncher.launch(vm.hcPermissions()) })
                Spacer(Modifier.height(16.dp))
                IdleWalk(
                    t, c, s, hasPerm, stepCounter.available,
                    onGrant = { permLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION) },
                    onCourse = vm::onCourseLength, onCalibrate = vm::startCalibrate, onTest = vm::startTest,
                )
            }
            WalkPhase.RUNNING -> RunningWalk(t, c, s, vm::stop)
            WalkPhase.RESULT -> ResultWalk(t, c, s, vm::onGold, { vm.save(t.strideNotCalibrated) }, vm::reset)
        }
    }
}

@Composable
private fun PassiveWalkCard(t: Strings, c: HpColors, s: WalkUi, onConnect: () -> Unit) {
    // Hidden entirely until we know HC's state, and when the device has no Health Connect at all.
    if (s.hcStatus == HcStatus.UNKNOWN || s.hcStatus == HcStatus.UNAVAILABLE) return
    HpCard {
        Text(t.passiveWalkTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.passiveWalkDesc, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        when (s.hcStatus) {
            HcStatus.NEEDS_PERMISSION -> HpButton(t.passiveConnect, onClick = onConnect)
            HcStatus.READY -> {
                if (s.passiveSteps > 0) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${s.passiveSteps}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = c.ink)
                        Text(" ${t.stepsLabel.lowercase()}", color = c.ink2, style = MaterialTheme.typography.titleMedium)
                    }
                    val dist = s.passiveDistanceM
                    if (dist != null) {
                        Text("≈ ${"%.0f".format(dist)} m", color = c.ink2, style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(t.needCalibration, color = c.ink3, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(t.passiveBestToday, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                } else {
                    Text(t.passiveNoneYet, color = c.ink3, style = MaterialTheme.typography.bodySmall)
                }
            }
            else -> {}
        }
    }
}

@Composable
private fun IdleWalk(
    t: Strings, c: HpColors, s: WalkUi, hasPerm: Boolean, available: Boolean,
    onGrant: () -> Unit, onCourse: (String) -> Unit, onCalibrate: () -> Unit, onTest: (RunKind) -> Unit,
) {
    if (!available) { EmptyCard(t.stepCounterUnavailable); return }
    if (!hasPerm) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t.activityPermNeeded, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            HpButton(t.grantPermission, onClick = onGrant)
        }
        return
    }
    HpCard {
        Text(t.calibrate, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(
            s.stepLengthM?.let { "${t.stepLength}: ${"%.2f".format(it)} m" } ?: t.notCalibrated,
            color = if (s.stepLengthM != null) c.good else c.ink3,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(10.dp))
        Text(t.calibrateDesc, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))
        HpTextField(s.courseLengthText, onCourse, t.courseLengthM, keyboardType = KeyboardType.Number)
        Spacer(Modifier.height(10.dp))
        HpButton(t.startCalibration, onClick = onCalibrate)
    }
    Spacer(Modifier.height(16.dp))
    // Before the test, not after: knowing the strap is off is only useful while
    // there is still time to go and put it on.
    StrapStatusNote(HrBle.state.collectAsStateWithLifecycle().value, t)
    Spacer(Modifier.height(12.dp))
    HpButton(t.sixMinWalk, onClick = { onTest(RunKind.SIXMWT) })
    Spacer(Modifier.height(10.dp))
    HpButton(t.twoMinWalk, onClick = { onTest(RunKind.TWOMWT) })
    if (s.stepLengthM == null) {
        Spacer(Modifier.height(8.dp))
        Text(t.needCalibration, color = c.ink3, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun RunningWalk(t: Strings, c: HpColors, s: WalkUi, onStop: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        val big = if (s.kind == RunKind.CALIBRATE) "${s.elapsedSec}s" else mmss(s.secondsLeft)
        Text(big, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = c.accent)
        Spacer(Modifier.height(8.dp))
        Text("${t.stepsLabel}: ${s.steps}", style = MaterialTheme.typography.titleMedium, color = c.ink)
        val l = s.stepLengthM
        if (s.kind != RunKind.CALIBRATE && l != null) {
            Text("${t.distance}: ${"%.0f".format(s.steps * l)} m", color = c.ink2)
        }
        Spacer(Modifier.height(4.dp))
        Text(t.walkGuide, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(22.dp))
        HpButton(t.stopBtn, onClick = onStop)
    }
}

@Composable
private fun ResultWalk(t: Strings, c: HpColors, s: WalkUi, onGold: (String) -> Unit, onSave: () -> Unit, onDone: () -> Unit) {
    val r = s.result
    if (r == null) {
        EmptyCard(s.error ?: "—")
        Spacer(Modifier.height(12.dp))
        HpButton(t.done, onClick = onDone)
        return
    }
    HpCard {
        if (r.kind == RunKind.CALIBRATE) {
            Text("${t.stepLength}: ${"%.2f".format(r.stepLengthM ?: 0.0)} m", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = c.ink)
            Spacer(Modifier.height(4.dp))
            Text("${r.steps} ${t.stepsLabel} · ${"%.0f".format(r.distanceM ?: 0.0)} m", color = c.ink2, style = MaterialTheme.typography.bodySmall)
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${r.steps}", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = c.ink)
                Text(" ${t.stepsLabel.lowercase()}", color = c.ink2, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(4.dp))
            val dist = r.distanceM
            if (dist != null) {
                Text("${t.distance}: ${"%.0f".format(dist)} m", color = c.ink2, style = MaterialTheme.typography.titleMedium)
            } else {
                Text(t.needCalibration, color = c.ink3, style = MaterialTheme.typography.bodySmall)
            }
            Text("${r.durationSec} s", color = c.ink3, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (s.studyMode && r.kind != RunKind.CALIBRATE && !s.saved) {
        Spacer(Modifier.height(12.dp))
        HpCard {
            HpTextField(s.goldText, onGold, t.refDistanceLabel, keyboardType = KeyboardType.Number)
            Spacer(Modifier.height(6.dp))
            Text(t.refOptionalHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
        }
    }
    if (s.error != null && s.result != null) {
        Spacer(Modifier.height(8.dp))
        Text(s.error, color = c.alert, style = MaterialTheme.typography.bodySmall)
    }
    Spacer(Modifier.height(16.dp))
    if (r.kind != RunKind.CALIBRATE) {
        if (s.saved) {
            Text(t.savedLabel, color = c.good, fontWeight = FontWeight.Bold)
        } else {
            HpButton(t.saveToRecord, onClick = onSave, loading = s.saving)
        }
        Spacer(Modifier.height(10.dp))
    }
    TextButton(onClick = onDone) { Text(t.done, color = c.accent, fontWeight = FontWeight.Bold) }
}
