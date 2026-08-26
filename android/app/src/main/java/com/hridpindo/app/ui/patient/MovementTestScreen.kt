package com.hridpindo.app.ui.patient

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.ImuSensors
import com.hridpindo.app.data.Keypoint
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.PoseAnalyzer
import com.hridpindo.app.data.PoseCamera
import com.hridpindo.app.data.PoseFrame
import com.hridpindo.app.data.PoseLm
import com.hridpindo.app.data.SettingsStore
import com.hridpindo.app.data.StsDetector
import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.ValidationDefaults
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

enum class MovementKind { STS, TUG, GAIT }
enum class StsMethod { CAMERA, MOTION, MANUAL }
enum class MovePhase { PICK, METHOD, CONSENT, SETUP, RUNNING, RESULT }

// Pose rep-detection geometry now lives in the central Tuning object (IMPROVEMENTS E3).
// A "stand" = the knee extends past STAND_DEG after having flexed below SIT_DEG.
private const val STS_REPS = Tuning.STS_REPS
private const val SIT_DEG = Tuning.STS_SIT_DEG
private const val STAND_DEG = Tuning.STS_STAND_DEG

data class MovementResult(
    val kind: MovementKind,
    val method: StsMethod?,
    val primaryValue: Double,   // seconds (STS/TUG) or m/s (GAIT)
    val unit: String,
    val reps: Int?,
    val distanceM: Double?,
    val durationSec: Double,
)

data class MovementUi(
    val phase: MovePhase = MovePhase.PICK,
    val kind: MovementKind? = null,
    val stsMethod: StsMethod? = null,
    val poseConsent: Boolean = false,
    val countdown: Int = 0,
    val elapsedMs: Long = 0,
    val reps: Int = 0,
    val kneeAngle: Double? = null,
    val hasPose: Boolean = false,
    val posePoints: List<Keypoint> = emptyList(),
    val cameraFront: Boolean = true,
    val courseText: String = "4",
    val result: MovementResult? = null,
    val editableValue: String = "",
    val saving: Boolean = false,
    val saved: Boolean = false,
    val error: String? = null,
    val studyMode: Boolean = false,
    val goldText: String = "",
)

/**
 * Movement tests (Phase 1.5): sit-to-stand, timed-up-&-go, gait speed. The reliable phone
 * metric is the **timing** (Tier-1 in mobile_only_CR.md); pose/IMU only AUTOMATE the count.
 * STS offers three methods — camera/pose (auto rep count), phone-on-chest motion
 * ([StsDetector]), or manual self-count — so a patient who declines the camera (§4.6) still
 * has two non-camera options. No clinical verdict is shown; the result is just the number.
 */
class MovementTestViewModel(app: Application) : AndroidViewModel(app) {
    /** Heart rate during the test, when a strap happens to be on. Optional:
     *  the test works identically without one. */
    private val hrCapture = com.hridpindo.app.data.TestHrCapture(viewModelScope, app)

    private val store = SettingsStore(app)
    private val imu = ImuSensors(app)
    private val sts = StsDetector()
    private val _s = MutableStateFlow(MovementUi())
    val s = _s.asStateFlow()
    private var timer: Job? = null
    private var startMs = 0L
    private var stsArmed = false

    init {
        viewModelScope.launch { _s.value = _s.value.copy(poseConsent = store.poseConsentFlow.first()) }
        viewModelScope.launch {
            store.studyModeFlow.collect { sm -> _s.value = _s.value.copy(studyMode = sm) }
        }
    }

    fun pick(kind: MovementKind) {
        _s.value = _s.value.copy(
            kind = kind, stsMethod = null, result = null, error = null, saved = false,
            phase = if (kind == MovementKind.STS) MovePhase.METHOD else MovePhase.SETUP,
        )
    }

    fun chooseMethod(m: StsMethod) {
        _s.value = _s.value.copy(
            stsMethod = m,
            phase = if (m == StsMethod.CAMERA && !_s.value.poseConsent) MovePhase.CONSENT else MovePhase.SETUP,
        )
    }

    fun grantConsent() {
        viewModelScope.launch { store.setPoseConsent(true) }
        _s.value = _s.value.copy(poseConsent = true, phase = MovePhase.SETUP)
    }

    /** Declining the camera falls back to the phone-on-chest motion method (§4.6: may decline). */
    fun declineConsent() {
        _s.value = _s.value.copy(stsMethod = StsMethod.MOTION, phase = MovePhase.SETUP)
    }

    fun onCourse(v: String) { _s.value = _s.value.copy(courseText = v.filter { it.isDigit() || it == '.' }.take(5)) }

    fun toggleCamera() { _s.value = _s.value.copy(cameraFront = !_s.value.cameraFront) }

    fun start() {
        hrCapture.start()
        val st = _s.value
        // Solo camera STS: a short on-screen countdown so the patient can tap
        // Start, step back into frame, and be SEATED before counting begins.
        if (st.kind == MovementKind.STS && st.stsMethod == StsMethod.CAMERA) {
            timer?.cancel()
            timer = viewModelScope.launch {
                for (n in Tuning.STS_COUNTDOWN_S downTo 1) {
                    _s.value = _s.value.copy(countdown = n)
                    delay(1000)
                }
                _s.value = _s.value.copy(countdown = 0)
                beginRun()
            }
            return
        }
        beginRun()
    }

    private fun beginRun() {
        val st = _s.value
        val kind = st.kind ?: return
        timer?.cancel(); sts.reset(); stsArmed = false
        startMs = SystemClock.elapsedRealtime()
        _s.value = st.copy(
            phase = MovePhase.RUNNING, elapsedMs = 0, reps = 0, kneeAngle = null,
            hasPose = false, result = null, error = null, saved = false,
        )
        timer = viewModelScope.launch {
            while (isActive) {
                delay(100)
                _s.value = _s.value.copy(elapsedMs = SystemClock.elapsedRealtime() - startMs)
            }
        }
        if (kind == MovementKind.STS && st.stsMethod == StsMethod.MOTION) {
            imu.start(
                onAccel = { tn, x, y, z ->
                    sts.onAccel(tn, x, y, z)
                    val r = sts.reps
                    if (r != _s.value.reps) {
                        _s.value = _s.value.copy(reps = r)
                        if (r >= STS_REPS) finish()
                    }
                },
                onGyro = { _, _, _, _ -> },
            )
        }
    }

    /** Camera pose results (on a MediaPipe worker thread). Counts stands in RUNNING; live framing in SETUP. */
    fun onPose(frame: PoseFrame) {
        val st = _s.value
        if (st.stsMethod != StsMethod.CAMERA) return
        if (st.phase != MovePhase.RUNNING && st.phase != MovePhase.SETUP) return
        val knee = frame.kneeAngle()
        if (st.phase == MovePhase.RUNNING && knee != null) {
            if (knee <= SIT_DEG) stsArmed = true
            if (knee >= STAND_DEG && stsArmed) {
                stsArmed = false
                val r = st.reps + 1
                _s.value = _s.value.copy(reps = r, kneeAngle = knee, hasPose = frame.hasPose, posePoints = frame.points)
                if (r >= STS_REPS) finish()
                return
            }
        }
        _s.value = _s.value.copy(kneeAngle = knee, hasPose = frame.hasPose, posePoints = frame.points)
    }

    fun onPoseError(msg: String?) { _s.value = _s.value.copy(error = msg ?: "Pose error") }

    fun stop() { if (_s.value.phase == MovePhase.RUNNING) finish() }

    private fun finish() {
        timer?.cancel(); imu.stop()
        val st = _s.value
        val kind = st.kind ?: return
        val durSec = round1((SystemClock.elapsedRealtime() - startMs) / 1000.0)
        val r = when (kind) {
            MovementKind.STS -> {
                val reps = if (st.stsMethod == StsMethod.MANUAL) STS_REPS else st.reps
                MovementResult(kind, st.stsMethod, durSec, "s", reps, null, durSec)
            }
            MovementKind.TUG -> MovementResult(kind, null, durSec, "s", null, null, durSec)
            MovementKind.GAIT -> {
                val dist = st.courseText.trim().toDoubleOrNull() ?: 0.0
                val speed = if (durSec > 0) round2(dist / durSec) else 0.0
                MovementResult(kind, null, speed, "m/s", null, dist, durSec)
            }
        }
        _s.value = st.copy(phase = MovePhase.RESULT, result = r, editableValue = trimNum(r.primaryValue), error = null)
    }

    fun onEdit(v: String) { _s.value = _s.value.copy(editableValue = v.filter { it.isDigit() || it == '.' }.take(6), error = null) }
    fun onGold(v: String) { _s.value = _s.value.copy(goldText = v.filter { it.isDigit() || it == '.' }.take(6), error = null) }

    fun save() {
        val st = _s.value
        val r = st.result ?: return
        val v = st.editableValue.trim().toDoubleOrNull()
        if (v == null || v <= 0) { _s.value = st.copy(error = "Enter a valid number."); return }

        // Study mode: the reference is a partner's STOPWATCH SECONDS for all three tests;
        // for gait the gold speed is derived from the same measured course.
        val goldSec = st.goldText.trim().toDoubleOrNull()
        if (st.studyMode && st.goldText.isNotBlank() && (goldSec == null || goldSec <= 0)) {
            _s.value = st.copy(error = "Enter a valid reference time."); return
        }
        val goldValue = if (!st.studyMode || goldSec == null) null else when (r.kind) {
            MovementKind.GAIT -> {
                val dist = r.distanceM ?: 0.0
                if (dist > 0) round2(dist / goldSec) else null
            }
            else -> goldSec
        }

        val testType = when (r.kind) {
            MovementKind.STS -> ValidationDefaults.TEST_STS5
            MovementKind.TUG -> ValidationDefaults.TEST_TUG
            MovementKind.GAIT -> ValidationDefaults.TEST_GAIT
        }
        val method = when {
            r.kind != MovementKind.STS -> ValidationDefaults.METHOD_MANUAL
            r.method == StsMethod.CAMERA -> ValidationDefaults.METHOD_POSE
            r.method == StsMethod.MOTION -> ValidationDefaults.METHOD_MOTION
            else -> ValidationDefaults.METHOD_MANUAL
        }

        _s.value = st.copy(saving = true, error = null)
        viewModelScope.launch {
            try {
                hrCapture.stop()
                val strapHr = hrCapture.summary()
                val hr = hrCapture.result()
                PatientRepo.logMovementTest(
                    // Append the strap's view when one was worn; unchanged when not.
                    value = v, unit = r.unit,
                    note = noteFor(r, v) + if (strapHr.isNotBlank()) " · $strapHr" else "",
                    testType = testType, method = method,
                    durationSec = r.durationSec, reps = r.reps, distanceM = r.distanceM,
                    goldValue = goldValue,
                    goldMethod = if (goldValue != null) ValidationDefaults.GOLD_STOPWATCH else null,
                    peakHr = hr.peakHr, meanHr = hr.meanHr,
                    hrSessionId = hr.sessionId,
                )
                _s.value = _s.value.copy(saving = false, saved = true)
            } catch (e: Exception) {
                _s.value = _s.value.copy(saving = false, error = e.message ?: "Save failed.")
            }
        }
    }

    /** Re-run the same test/method. */
    fun again() {
        _s.value = _s.value.copy(
            phase = MovePhase.SETUP, result = null, error = null, saved = false,
            reps = 0, elapsedMs = 0, kneeAngle = null, hasPose = false, goldText = "", countdown = 0,
        )
    }

    /** Back to the test picker (also stops any running sensors). */
    fun back() {
        timer?.cancel(); imu.stop(); stsArmed = false
        _s.value = MovementUi(
            poseConsent = _s.value.poseConsent,
            courseText = _s.value.courseText,
            studyMode = _s.value.studyMode,
        )
    }

    override fun onCleared() { timer?.cancel(); imu.stop() }

    private fun noteFor(r: MovementResult, v: Double): String = when (r.kind) {
        MovementKind.STS -> {
            val m = when (r.method) {
                StsMethod.CAMERA -> "camera/pose"; StsMethod.MOTION -> "motion"; else -> "manual"
            }
            "5×STS (phone $m, wellness): ${r.reps} stands in ${trimNum(v)} s"
        }
        MovementKind.TUG -> "TUG (phone stopwatch, wellness): ${trimNum(v)} s"
        MovementKind.GAIT ->
            "Gait speed (phone, wellness): ${trimNum(r.distanceM ?: 0.0)} m in ${trimNum(r.durationSec)} s = ${trimNum(v)} m/s"
    }

    private fun round1(x: Double) = Math.round(x * 10) / 10.0
    private fun round2(x: Double) = Math.round(x * 100) / 100.0
}

private fun trimNum(x: Double): String = if (x % 1.0 == 0.0) x.toLong().toString() else x.toString()
private fun secStr(ms: Long): String = "%.1f".format(ms / 1000.0)

@Composable
fun MovementTestScreen(onBack: () -> Unit, vm: MovementTestViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCameraPerm = it }

    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val poseCamera = remember { PoseCamera(context) }
    var analyzer by remember { mutableStateOf<PoseAnalyzer?>(null) }

    val cameraActive = s.kind == MovementKind.STS && s.stsMethod == StsMethod.CAMERA &&
        (s.phase == MovePhase.SETUP || s.phase == MovePhase.RUNNING) && hasCameraPerm

    LaunchedEffect(cameraActive, s.cameraFront) {
        poseCamera.stop()
        analyzer?.close(); analyzer = null
        if (cameraActive) {
            val front = s.cameraFront
            val a = withContext(Dispatchers.Default) {
                PoseAnalyzer(context, mirror = front, onResult = { vm.onPose(it) }, onError = { vm.onPoseError(it) })
            }
            analyzer = a
            try {
                poseCamera.start(lifecycleOwner, previewView.surfaceProvider, a, front = front)
            } catch (e: Exception) {
                vm.onPoseError(e.message)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { poseCamera.shutdown(); analyzer?.close() } }
    KeepScreenOn(s.phase == MovePhase.RUNNING)

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        TextButton(onClick = { if (s.phase == MovePhase.PICK) onBack() else vm.back() }) {
            Text(
                "‹ ${if (s.phase == MovePhase.PICK) t.navExercise else t.movementTests}",
                color = c.accent, fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(t.movementTests, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.movementWellness, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(20.dp))

        when (s.phase) {
            MovePhase.PICK -> PickContent(t, vm::pick)
            MovePhase.METHOD -> MethodContent(t, c, vm::chooseMethod)
            MovePhase.CONSENT -> ConsentContent(t, c, vm::grantConsent, vm::declineConsent)
            MovePhase.SETUP -> SetupContent(
                t, c, s, hasCameraPerm, previewView,
                onGrant = { permLauncher.launch(Manifest.permission.CAMERA) },
                onCourse = vm::onCourse, onStart = vm::start, onSwitchCamera = vm::toggleCamera,
            )
            MovePhase.RUNNING -> RunningContent(t, c, s, previewView, vm::stop)
            MovePhase.RESULT -> ResultContent(t, c, s, vm::onEdit, vm::onGold, vm::save, vm::again, vm::back)
        }
    }
}

@Composable
private fun PickContent(t: Strings, onPick: (MovementKind) -> Unit) {
    // Shown before the choice, not after: a patient who wants heart rate in the
    // record still has time to fetch the strap.
    StrapStatusNote(com.hridpindo.app.data.ble.HrBle.state.collectAsStateWithLifecycle().value, t)
    Spacer(Modifier.height(12.dp))
    TestPickCard(t.stsTitle, t.stsDesc) { onPick(MovementKind.STS) }
    Spacer(Modifier.height(12.dp))
    TestPickCard(t.tugTitle, t.tugDesc) { onPick(MovementKind.TUG) }
    Spacer(Modifier.height(12.dp))
    TestPickCard(t.gaitTitle, t.gaitDesc) { onPick(MovementKind.GAIT) }
}

@Composable
private fun TestPickCard(title: String, desc: String, onClick: () -> Unit) {
    val c = HpTheme.colors
    HpCard(Modifier.clickable { onClick() }) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(desc, color = c.ink2, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun MethodContent(t: Strings, c: HpColors, onChoose: (StsMethod) -> Unit) {
    Text(t.chooseMethod, color = c.ink2, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(12.dp))
    HpButton(t.methodCamera, onClick = { onChoose(StsMethod.CAMERA) })
    Spacer(Modifier.height(10.dp))
    HpButton(t.methodMotion, onClick = { onChoose(StsMethod.MOTION) })
    Spacer(Modifier.height(10.dp))
    HpButton(t.methodManual, onClick = { onChoose(StsMethod.MANUAL) })
}

@Composable
private fun ConsentContent(t: Strings, c: HpColors, onAgree: () -> Unit, onDecline: () -> Unit) {
    HpCard {
        Text(t.poseConsentTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(8.dp))
        Text(t.poseConsentBody, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Text(t.poseConsentPdpo, color = c.ink3, style = MaterialTheme.typography.labelSmall)
    }
    Spacer(Modifier.height(16.dp))
    HpButton(t.poseConsentAgree, onClick = onAgree)
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = onDecline) { Text(t.poseConsentDecline, color = c.ink2) }
}

@Composable
private fun SetupContent(
    t: Strings, c: HpColors, s: MovementUi, hasCameraPerm: Boolean, previewView: PreviewView,
    onGrant: () -> Unit, onCourse: (String) -> Unit, onStart: () -> Unit, onSwitchCamera: () -> Unit,
) {
    when (s.kind) {
        MovementKind.STS -> when (s.stsMethod) {
            StsMethod.CAMERA -> {
                Text(t.frameGuide, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                if (!hasCameraPerm) {
                    Text(t.cameraNeeded, color = c.ink3, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(10.dp))
                    HpButton(t.grantPermission, onClick = onGrant)
                } else {
                    CameraBox(previewView, s.posePoints, c)
                    Spacer(Modifier.height(8.dp))
                    InFrameLine(t, c, s.hasPose)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (s.cameraFront) t.cameraFrontLabel else t.cameraBackLabel,
                            color = c.ink3, style = MaterialTheme.typography.labelMedium,
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = onSwitchCamera) {
                            Text(t.switchCamera, color = c.accent, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (s.countdown > 0) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "${s.countdown}",
                                style = MaterialTheme.typography.displayLarge,
                                fontWeight = FontWeight.Bold, color = c.accent,
                            )
                            Text(t.getReady, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        HpButton(t.start, onClick = onStart)
                    }
                }
            }
            StsMethod.MOTION -> SetupSimple(t.holdChestGuide, t.start, c, onStart)
            StsMethod.MANUAL -> SetupSimple(t.manualStsGuide, t.start, c, onStart)
            null -> {}
        }
        MovementKind.TUG -> SetupSimple(t.tugGuide, t.start, c, onStart)
        MovementKind.GAIT -> {
            HpTextField(s.courseText, onCourse, t.distanceMeters, keyboardType = KeyboardType.Number)
            Spacer(Modifier.height(10.dp))
            Text(t.gaitGuide, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(14.dp))
            HpButton(t.start, onClick = onStart)
        }
        null -> {}
    }
}

@Composable
private fun SetupSimple(guide: String, startLabel: String, c: HpColors, onStart: () -> Unit) {
    Text(guide, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(16.dp))
    HpButton(startLabel, onClick = onStart)
}

@Composable
private fun RunningContent(t: Strings, c: HpColors, s: MovementUi, previewView: PreviewView, onStop: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        val isCameraSts = s.kind == MovementKind.STS && s.stsMethod == StsMethod.CAMERA
        val isCountSts = s.kind == MovementKind.STS && s.stsMethod != StsMethod.MANUAL

        if (isCameraSts) {
            CameraBox(previewView, s.posePoints, c)
            Spacer(Modifier.height(8.dp))
            InFrameLine(t, c, s.hasPose)
            s.kneeAngle?.let {
                Spacer(Modifier.height(4.dp))
                Text("${t.kneeAngleLabel}: ${it.roundToInt()}°", color = c.ink2, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
        } else {
            val guide = when {
                s.kind == MovementKind.STS && s.stsMethod == StsMethod.MOTION -> t.holdChestGuide
                s.kind == MovementKind.STS -> t.manualStsGuide
                s.kind == MovementKind.TUG -> t.tugGuide
                else -> t.gaitGuide
            }
            Text(guide, color = c.ink3, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
        }

        if (isCountSts) {
            Text("${s.reps} / $STS_REPS", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = c.accent)
            Text(t.standsLabel, color = c.ink3, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(6.dp))
            Text("${secStr(s.elapsedMs)} s", color = c.ink2, style = MaterialTheme.typography.titleMedium)
        } else {
            Text("${secStr(s.elapsedMs)} s", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = c.accent)
        }
        Spacer(Modifier.height(22.dp))
        HpButton(t.stopBtn, onClick = onStop)
    }
}

@Composable
private fun ResultContent(
    t: Strings, c: HpColors, s: MovementUi,
    onEdit: (String) -> Unit, onGold: (String) -> Unit, onSave: () -> Unit, onAgain: () -> Unit, onDone: () -> Unit,
) {
    val r = s.result
    if (r == null) { EmptyCard(s.error ?: "—"); return }
    val fieldLabel = when (r.kind) {
        MovementKind.GAIT -> "${t.gaitSpeedLabel} (m/s)"
        else -> "${t.timeLabel} (s)"
    }
    HpCard {
        Text(t.confirmAdjust, color = c.warn, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        HpTextField(s.editableValue, onEdit, fieldLabel, keyboardType = KeyboardType.Number)
        val detail = when (r.kind) {
            MovementKind.STS -> "${r.reps} ${t.standsLabel.lowercase()} · ${trimNum(r.durationSec)} s"
            MovementKind.GAIT -> "${trimNum(r.distanceM ?: 0.0)} m · ${trimNum(r.durationSec)} s"
            MovementKind.TUG -> null
        }
        detail?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (s.studyMode && !s.saved) {
        Spacer(Modifier.height(12.dp))
        HpCard {
            HpTextField(s.goldText, onGold, t.refSecondsLabel, keyboardType = KeyboardType.Number)
            Spacer(Modifier.height(6.dp))
            Text(t.refOptionalHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
        }
    }
    if (s.error != null) {
        Spacer(Modifier.height(8.dp))
        Text(s.error, color = c.alert, style = MaterialTheme.typography.bodySmall)
    }
    Spacer(Modifier.height(20.dp))
    if (s.saved) {
        Text(t.savedLabel, color = c.good, fontWeight = FontWeight.Bold)
    } else {
        HpButton(t.saveToRecord, onClick = onSave, loading = s.saving)
    }
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onAgain) { Text(t.again, color = c.accent, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onDone) { Text(t.done, color = c.ink2) }
    }
}

@Composable
private fun CameraBox(previewView: PreviewView, points: List<Keypoint>, c: HpColors) {
    Box(
        Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(16.dp)).background(c.sunk),
    ) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        PoseOverlay(points, c.accent, Modifier.fillMaxSize())
    }
}

// A subset of BlazePose connections (torso + limbs) for the framing skeleton overlay.
private val POSE_BONES = listOf(
    11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
    11 to 23, 12 to 24, 23 to 24,
    23 to 25, 25 to 27, 27 to 29, 27 to 31,
    24 to 26, 26 to 28, 28 to 30, 28 to 32,
)

/**
 * Draws the detected skeleton over the preview. The analyzer already rotates upright + mirrors
 * the front camera, so landmarks map straight to the box. APPROXIMATE alignment — it can drift
 * if the preview crop differs; it's a framing aid + a live "is pose working" check, not a
 * measurement surface (the angles are computed from the raw landmarks, not from this).
 */
@Composable
private fun PoseOverlay(points: List<Keypoint>, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        if (points.size < PoseLm.COUNT) return@Canvas
        fun at(i: Int): Offset? {
            val k = points[i]
            if (k.visibility < PoseFrame.MIN_VISIBILITY) return null
            return Offset(k.x * size.width, k.y * size.height)
        }
        for ((a, b) in POSE_BONES) {
            val pa = at(a) ?: continue
            val pb = at(b) ?: continue
            drawLine(color, pa, pb, strokeWidth = 4f)
        }
        for (i in 0 until PoseLm.COUNT) {
            at(i)?.let { drawCircle(color, radius = 5f, center = it) }
        }
    }
}

@Composable
private fun InFrameLine(t: Strings, c: HpColors, hasPose: Boolean) {
    Text(
        if (hasPose) t.inFrameLabel else t.stepIntoView,
        color = if (hasPose) c.good else c.warn,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
    )
}
