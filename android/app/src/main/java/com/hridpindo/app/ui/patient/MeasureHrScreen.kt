package com.hridpindo.app.ui.patient

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.hridpindo.app.data.Clinical
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.PpgCamera
import com.hridpindo.app.data.PpgProcessor
import com.hridpindo.app.data.PpgResult
import com.hridpindo.app.data.PpgSample
import com.hridpindo.app.data.SettingsStore
import com.hridpindo.app.data.ValidationDefaults
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.EmptyCard
import com.hridpindo.app.ui.HeartLogo
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.KeepScreenOn
import com.hridpindo.app.ui.theme.HpColors
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class PpgPhase { IDLE, CAPTURING, ANALYZING, RESULT, ERROR }

data class MeasureHrState(
    val phase: PpgPhase = PpgPhase.IDLE,
    val secondsLeft: Int = 0,
    val samples: Int = 0,
    val liveOk: Boolean = false,
    val waveform: List<Float> = emptyList(),
    val liveBpm: Int? = null,
    val beats: Int = 0,
    val result: PpgResult? = null,
    val editableBpm: String = "",
    val lowConfidence: Boolean = false,
    val error: String? = null,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val studyMode: Boolean = false,
    val goldText: String = "",
)

class MeasureHrViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val _s = MutableStateFlow(MeasureHrState())
    val s = _s.asStateFlow()

    init {
        viewModelScope.launch {
            store.studyModeFlow.collect { sm -> _s.value = _s.value.copy(studyMode = sm) }
        }
    }

    private val buffer = ArrayList<PpgSample>()
    private val recent = ArrayDeque<Double>()    // red, for coverage
    private val recentG = ArrayDeque<Double>()    // green, for coverage
    private val maBuf = ArrayDeque<Double>()       // red, for live baseline
    private val dispBuf = ArrayDeque<Float>()      // detrended, for waveform
    private val ibis = ArrayDeque<Double>()        // live inter-beat intervals (ms)
    private var p1v = 0.0; private var p1t = 0L; private var p2v = 0.0
    private var lastBeatT = 0L
    private var amp = 1.0
    private var beatCount = 0
    private val windowSec = 30

    fun onSample(tNanos: Long, red: Double, green: Double) {
        if (_s.value.phase != PpgPhase.CAPTURING) return
        buffer.add(PpgSample(tNanos, red))

        recent.addLast(red); while (recent.size > 45) recent.removeFirst()
        recentG.addLast(green); while (recentG.size > 45) recentG.removeFirst()
        val mr = recent.average(); val mg = recentG.average()
        val covered = mr > 60.0 && (mr - mg) > 25.0

        // Live detrend (subtract a short moving average) + adaptive amplitude.
        maBuf.addLast(red); while (maBuf.size > 45) maBuf.removeFirst()
        val detr = red - maBuf.average()
        amp = max(abs(detr), amp * 0.99); if (amp < 1e-6) amp = 1.0
        val thr = 0.35 * amp

        dispBuf.addLast(detr.toFloat()); while (dispBuf.size > 160) dispBuf.removeFirst()

        // Online peak detection: was the previous sample (p1) a local max above threshold?
        if (p2v < p1v && p1v >= detr && p1v > thr && (p1t - lastBeatT) > 330_000_000L) {
            if (lastBeatT > 0L) {
                val ibi = (p1t - lastBeatT) / 1e6
                if (ibi in 300.0..1500.0) { ibis.addLast(ibi); while (ibis.size > 8) ibis.removeFirst() }
            }
            lastBeatT = p1t
            beatCount++
        }
        p2v = p1v; p1v = detr; p1t = tNanos

        val bpm = if (ibis.size >= 3) (60000.0 / median(ibis.toList())).roundToInt() else null
        _s.value = _s.value.copy(
            samples = buffer.size, liveOk = covered,
            waveform = dispBuf.toList(), liveBpm = bpm, beats = beatCount,
        )
    }

    fun start() {
        buffer.clear(); recent.clear(); recentG.clear(); maBuf.clear(); dispBuf.clear(); ibis.clear()
        p1v = 0.0; p2v = 0.0; p1t = 0L; lastBeatT = 0L; amp = 1.0; beatCount = 0
        _s.value = MeasureHrState(phase = PpgPhase.CAPTURING, secondsLeft = windowSec)
        viewModelScope.launch {
            var left = windowSec
            while (left > 0 && _s.value.phase == PpgPhase.CAPTURING) {
                delay(1000); left--
                if (_s.value.phase == PpgPhase.CAPTURING) _s.value = _s.value.copy(secondsLeft = left)
            }
            if (_s.value.phase != PpgPhase.CAPTURING) return@launch
            if (buffer.isEmpty()) { _s.value = _s.value.copy(phase = PpgPhase.ERROR); return@launch }
            _s.value = _s.value.copy(phase = PpgPhase.ANALYZING)
            val batch = withContext(Dispatchers.Default) { PpgProcessor.analyze(buffer.toList()) }
            val live = ibis.toList()
            val goodBatch = batch != null && batch.quality >= 0.30
            // Pick the best reading; the live detector's median is "what it stabilised at".
            val best = when {
                goodBatch -> batch
                live.size >= 2 -> {
                    val hr = (60000.0 / median(live)).roundToInt()
                    PpgResult(hr, 0.0, live, Clinical.rmssd(live), hr, if (live.size >= 5 && cv(live) < 0.30) 0.6 else 0.4)
                }
                batch != null -> batch
                else -> null
            }
            // Never discard a completed capture — show the value and let the patient confirm/edit it.
            _s.value = _s.value.copy(
                phase = PpgPhase.RESULT,
                result = best,
                editableBpm = best?.hrBpm?.toString() ?: "",
                lowConfidence = !goodBatch,
            )
        }
    }

    fun cancel() { _s.value = MeasureHrState(studyMode = _s.value.studyMode) }
    fun onCameraError(msg: String?) { _s.value = _s.value.copy(phase = PpgPhase.ERROR, error = msg) }

    fun onEditBpm(v: String) { _s.value = _s.value.copy(editableBpm = v.filter { it.isDigit() }.take(3), error = null) }
    fun onGold(v: String) { _s.value = _s.value.copy(goldText = v.filter { it.isDigit() }.take(3), error = null) }

    fun save() {
        val st = _s.value
        val bpm = st.editableBpm.trim().toIntOrNull()
        if (bpm == null || bpm < 25 || bpm > 250) {
            _s.value = st.copy(error = "Enter a heart rate between 25 and 250."); return
        }
        // Study mode: an optional manually-counted reference pulse makes this a validation pair.
        val gold = st.goldText.trim().toIntOrNull()
        if (st.studyMode && st.goldText.isNotBlank() && (gold == null || gold < 25 || gold > 250)) {
            _s.value = st.copy(error = "Enter a reference pulse between 25 and 250."); return
        }
        _s.value = st.copy(saving = true, error = null)
        viewModelScope.launch {
            try {
                val id = PatientRepo.appUserId()
                if (id != null) {
                    PatientRepo.logVital(
                        buildJsonObject {
                            put("patient_id", id)
                            put("heart_rate", bpm)
                            put("device_source", "camera_ppg")
                        },
                    )
                }
                // Structured row for the validation harness. The MACHINE value is the
                // primary (validation must not be contaminated by the patient's manual
                // confirm/edit); the confirmed value rides along in secondary.
                val machine = st.result
                PatientRepo.logTestResult(
                    testType = ValidationDefaults.TEST_RESTING_HR,
                    method = ValidationDefaults.METHOD_CAMERA_PPG,
                    primaryValue = (machine?.hrBpm ?: bpm).toDouble(),
                    unit = "bpm",
                    secondary = buildJsonObject {
                        put("confirmed_bpm", bpm)
                        if (machine != null) {
                            put("machine_bpm", machine.hrBpm)
                            put("fft_bpm", machine.fftHrBpm)
                            put("quality", machine.quality)
                            put("fps", machine.fps)
                            machine.rmssdMs?.let { put("rmssd_ms", it) }
                        }
                        put("low_confidence", st.lowConfidence)
                    },
                    goldValue = if (st.studyMode) gold?.toDouble() else null,
                    goldMethod = if (st.studyMode && gold != null) ValidationDefaults.GOLD_MANUAL_PULSE else null,
                )
                _s.value = _s.value.copy(saving = false, saved = true)
            } catch (e: Exception) {
                _s.value = _s.value.copy(saving = false, error = e.message ?: "Save failed.")
            }
        }
    }

    private fun median(v: List<Double>): Double {
        if (v.isEmpty()) return 0.0
        val sorted = v.sorted(); val m = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[m] else (sorted[m - 1] + sorted[m]) / 2.0
    }

    private fun cv(v: List<Double>): Double {
        if (v.size < 2) return 1.0
        val mean = v.average(); if (mean == 0.0) return 1.0
        val sd = sqrt(v.sumOf { (it - mean) * (it - mean) } / (v.size - 1))
        return sd / mean
    }
}

@Composable
fun MeasureHrScreen(onBack: () -> Unit, vm: MeasureHrViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }

    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val camera = remember { PpgCamera(context) }
    LaunchedEffect(s.phase, hasPermission) {
        if (s.phase == PpgPhase.CAPTURING && hasPermission) {
            try {
                camera.start(lifecycleOwner, previewView.surfaceProvider) { tn, red, green -> vm.onSample(tn, red, green) }
            } catch (e: Exception) {
                vm.onCameraError(e.message)
            }
        } else {
            camera.stop()
        }
    }
    DisposableEffect(Unit) { onDispose { camera.shutdown() } }
    KeepScreenOn(s.phase == PpgPhase.CAPTURING)

    Column(Modifier.fillMaxSize().background(c.bg).padding(20.dp)) {
        TextButton(onClick = onBack) { Text("‹ ${t.navVitals}", color = c.accent, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(4.dp))
        Text(t.measureHr, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.wellnessHr, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when (s.phase) {
                PpgPhase.IDLE -> IdleView(t, c, hasPermission, { permLauncher.launch(Manifest.permission.CAMERA) }, vm::start)
                PpgPhase.CAPTURING -> CapturingView(t, c, s, previewView, vm::cancel)
                PpgPhase.ANALYZING -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = c.accent)
                    Spacer(Modifier.height(12.dp))
                    Text(t.analyzing, color = c.ink2)
                }
                PpgPhase.RESULT -> ResultView(t, c, s, vm::onEditBpm, vm::onGold, vm::save, vm::cancel)
                PpgPhase.ERROR -> ErrorView(t, c, s, vm::cancel)
            }
        }
    }
}

@Composable
private fun IdleView(t: Strings, c: HpColors, hasPermission: Boolean, onGrant: () -> Unit, onStart: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        HeartLogo(size = 64.dp)
        Spacer(Modifier.height(16.dp))
        Text(t.ppgGuide, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        if (!hasPermission) {
            Text(t.cameraNeeded, color = c.ink3, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(10.dp))
            HpButton(t.grantPermission, onClick = onGrant)
        } else {
            HpButton(t.start, onClick = onStart)
        }
    }
}

@Composable
private fun CapturingView(t: Strings, c: HpColors, s: MeasureHrState, previewView: PreviewView, onCancel: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
    ) {
        Text("${s.secondsLeft}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = c.accent)
        Spacer(Modifier.height(6.dp))
        Text(
            if (s.liveOk) t.signalGood else t.signalWeak,
            color = if (s.liveOk) c.good else c.warn,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(14.dp))

        Text(t.cameraView, color = c.ink3, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(6.dp))
        Box(Modifier.size(120.dp).clip(RoundedCornerShape(16.dp)).background(c.sunk)) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(16.dp))

        Text(t.livePulse, color = c.ink3, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(6.dp))
        Waveform(
            s.waveform, c.accent,
            Modifier.fillMaxWidth().height(80.dp).clip(RoundedCornerShape(12.dp)).background(c.surfaceAlt),
        )
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            BeatDot(s.beats, c.alert)
            Spacer(Modifier.width(10.dp))
            Text(s.liveBpm?.let { "$it bpm" } ?: "—", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = c.ink)
        }
        Spacer(Modifier.height(18.dp))
        TextButton(onClick = onCancel) { Text(t.cancel, color = c.ink2) }
    }
}

@Composable
private fun Waveform(points: List<Float>, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        if (points.size < 2) return@Canvas
        val mn = points.minOrNull() ?: 0f
        val mx = points.maxOrNull() ?: 1f
        val range = (mx - mn).coerceAtLeast(0.001f)
        val dx = size.width / (points.size - 1)
        val path = Path()
        points.forEachIndexed { i, v ->
            val x = i * dx
            val y = size.height - ((v - mn) / range) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 3f))
    }
}

@Composable
private fun BeatDot(beats: Int, color: Color) {
    var target by remember { mutableStateOf(1f) }
    val scale by animateFloatAsState(targetValue = target, animationSpec = tween(120), label = "beatdot")
    LaunchedEffect(beats) {
        if (beats > 0) { target = 1.6f; delay(120); target = 1f }
    }
    Box(Modifier.size(18.dp).scale(scale).clip(CircleShape).background(color))
}

@Composable
private fun ResultView(t: Strings, c: HpColors, s: MeasureHrState, onEdit: (String) -> Unit, onGold: (String) -> Unit, onSave: () -> Unit, onAgain: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        HpCard {
            if (s.lowConfidence) {
                Text(t.lowConfidence, color = c.warn, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
            }
            HpTextField(s.editableBpm, onEdit, t.heartRate + " (bpm)", keyboardType = KeyboardType.Number)
            s.result?.let { r ->
                Spacer(Modifier.height(8.dp))
                Text("${t.signalQuality}: ${(r.quality * 100).roundToInt()}%", color = c.ink3, style = MaterialTheme.typography.bodySmall)
                r.rmssdMs?.let {
                    Text("PRV (RMSSD, wellness): ${it.roundToInt()} ms", color = c.ink3, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (s.studyMode && !s.saved) {
            Spacer(Modifier.height(12.dp))
            HpCard {
                HpTextField(s.goldText, onGold, t.refPulseLabel, keyboardType = KeyboardType.Number)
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
            HpButton(t.saveToVitals, onClick = onSave, loading = s.saving)
        }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onAgain) { Text(t.measureAgain, color = c.accent, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun ErrorView(t: Strings, c: HpColors, s: MeasureHrState, onAgain: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyCard(s.error ?: t.poorSignal)
        Spacer(Modifier.height(16.dp))
        HpButton(t.measureAgain, onClick = onAgain)
    }
}
