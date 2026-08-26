package com.hridpindo.app.ui.patient

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.BuildConfig
import com.hridpindo.app.data.ImuSensors
import com.hridpindo.app.data.LiveBeatDetector
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.PpgCamera
import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.PpgRawRow
import com.hridpindo.app.data.StepCounter
import com.hridpindo.app.data.StudyFiles
import com.hridpindo.app.data.StudyGrid
import com.hridpindo.app.data.StudyMeta
import com.hridpindo.app.data.StudyPhase
import com.hridpindo.app.data.ble.HrBle
import com.hridpindo.app.data.ble.HrConnState
import com.hridpindo.app.data.ble.HrRecorder
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpOutlineButton
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.KeepScreenOn
import com.hridpindo.app.ui.SectionTitle
import com.hridpindo.app.ui.theme.HpTheme
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.sqrt

enum class StudyUiPhase { FORM, RUNNING, DONE }

data class StudyUi(
    val phase: StudyUiPhase = StudyUiPhase.FORM,
    // intake form (§6 step 1)
    val code: String = "",
    val cohort: String = "healthy",
    val age: String = "",
    val sex: String = "",
    val fitzpatrick: String = "",
    val betaBlocker: Boolean = false,
    val restingHr: String = "",
    val restMin: String = "3",
    val walkMin: String = "6",
    val recoveryMin: String = "3",
    // live session
    val runPhase: StudyPhase = StudyPhase.REST,
    val phaseSecondsLeft: Int = 0,
    val gridRows: Int = 0,
    val ppgBpm: Int? = null,
    /** Camera is running but no pulse is readable — almost always the finger. */
    val ppgWeak: Boolean = false,
    val savedFiles: List<String> = emptyList(),
    val files: List<File> = emptyList(),
    val error: String? = null,
)

class StudyCaptureViewModel(app: Application) : AndroidViewModel(app) {
    private val _s = MutableStateFlow(StudyUi())
    val s = _s.asStateFlow()

    private val ppgCamera = PpgCamera(app)
    private val imu = ImuSensors(app)
    private val steps = StepCounter(app)
    private var grid: StudyGrid? = null
    // Appended on the camera-analysis thread, snapshotted at finish → lock both sides.
    private val ppgLock = Any()
    private var ppgRaw = ArrayList<PpgRawRow>()
    private var beatDetector = LiveBeatDetector()
    @Volatile private var ppgRedLive: Double = 0.0
    private var phaseJob: Job? = null
    private var h10Job: Job? = null

    val studyDir: File get() = File(getApplication<Application>().filesDir, "study")

    init {
        HrBle.attach(app)
        refreshFiles()
    }

    fun onField(field: String, v: String) {
        _s.value = when (field) {
            "code" -> _s.value.copy(code = v.take(24))
            "age" -> _s.value.copy(age = v.filter { it.isDigit() }.take(3))
            "fitz" -> _s.value.copy(fitzpatrick = v.take(3))
            "rhr" -> _s.value.copy(restingHr = v.filter { it.isDigit() }.take(3))
            "rest" -> _s.value.copy(restMin = v.filter { it.isDigit() }.take(2))
            "walk" -> _s.value.copy(walkMin = v.filter { it.isDigit() }.take(2))
            "rec" -> _s.value.copy(recoveryMin = v.filter { it.isDigit() }.take(2))
            else -> _s.value
        }
    }

    fun setCohort(v: String) { _s.value = _s.value.copy(cohort = v) }
    fun setSex(v: String) { _s.value = _s.value.copy(sex = v) }
    fun setBetaBlocker(v: Boolean) { _s.value = _s.value.copy(betaBlocker = v) }

    private fun meta() = StudyMeta(
        subjectCode = _s.value.code.trim(),
        cohort = _s.value.cohort,
        age = _s.value.age.toIntOrNull(),
        sex = _s.value.sex.ifBlank { null },
        fitzpatrick = _s.value.fitzpatrick.ifBlank { null },
        betaBlocker = _s.value.betaBlocker,
        restingHr = _s.value.restingHr.toIntOrNull(),
        deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
        appVersion = BuildConfig.VERSION_NAME,
    )

    fun begin(owner: LifecycleOwner, strings: com.hridpindo.app.i18n.Strings) {
        val st = _s.value
        if (st.code.isBlank()) { _s.value = st.copy(error = strings.subjectCodeRequired); return }
        if (HrBle.state.value != HrConnState.STREAMING) { _s.value = st.copy(error = strings.studyStrapFirst); return }
        _s.value = st.copy(error = null)

        val g = StudyGrid()
        grid = g
        synchronized(ppgLock) { ppgRaw = ArrayList(40_000) }
        beatDetector = LiveBeatDetector()

        // H10 → grid (label stream). Also record to hr_sessions ('study' context)
        // for cloud redundancy + the connectedDevice FGS that survives pocketing.
        viewModelScope.launch {
            val pid = PatientRepo.appUserId()
            if (pid != null) HrRecorder.start(getApplication(), pid, "study")
        }
        h10Job = viewModelScope.launch {
            HrBle.samples.collect { sample -> g.addH10(sample.tMs, sample.hr, sample.rrMs) }
        }
        // IMU magnitude (all phases).
        imu.start(
            onAccel = { _, x, y, z -> g.addAccelMag(System.currentTimeMillis(), sqrt(x * x + y * y + z * z)) },
            onGyro = { _, _, _, _ -> },
        )
        // Steps (cadence during walk).
        steps.start { cum -> g.addSteps(System.currentTimeMillis(), cum) }

        _s.value = _s.value.copy(phase = StudyUiPhase.RUNNING, gridRows = 0)
        runPhases(owner)
    }

    private fun phaseSec(p: StudyPhase): Int = when (p) {
        StudyPhase.REST -> (_s.value.restMin.toIntOrNull() ?: 3) * 60
        StudyPhase.WALK -> (_s.value.walkMin.toIntOrNull() ?: 6) * 60
        StudyPhase.RECOVERY -> (_s.value.recoveryMin.toIntOrNull() ?: 3) * 60
        StudyPhase.DONE -> 0
    }

    private fun runPhases(owner: LifecycleOwner) =
        runFrom(owner, listOf(StudyPhase.REST, StudyPhase.WALK, StudyPhase.RECOVERY))

    private fun runFrom(owner: LifecycleOwner, phases: List<StudyPhase>) {
        phaseJob = viewModelScope.launch {
            for (p in phases) {
                enterPhase(owner, p)
                var left = phaseSec(p)
                while (left > 0) {
                    _s.value = _s.value.copy(
                        phaseSecondsLeft = left, gridRows = grid?.size ?: 0,
                        ppgBpm = beatDetector.bpm,
                        // Only meaningful in the seated phases; during the walk
                        // the camera is deliberately off.
                        ppgWeak = (_s.value.runPhase == StudyPhase.REST || _s.value.runPhase == StudyPhase.RECOVERY) &&
                            beatDetector.bpm == null && ppgRedLive < Tuning.PPG_FINGER_MIN_RED,
                    )
                    delay(1000)
                    left--
                }
            }
            finish()
        }
    }

    private suspend fun enterPhase(owner: LifecycleOwner, p: StudyPhase) {
        grid?.phase = p
        grid?.mark(System.currentTimeMillis()) // phase-boundary sync marker (§6)
        _s.value = _s.value.copy(runPhase = p, phaseSecondsLeft = phaseSec(p))
        // Camera-PPG runs in the seated phases only (finger on lens; §3 scope layering).
        if (p == StudyPhase.REST || p == StudyPhase.RECOVERY) {
            runCatching {
                ppgCamera.start(owner, null) { _, red, _ ->
                    val tMs = System.currentTimeMillis()
                    val g = grid ?: return@start
                    val beat = beatDetector.feed(tMs, red)
                    g.addPpg(tMs, red, beat, beatDetector.bpm)
                    // Signal quality, shown live. Both study sessions on
                    // 2026-07-24 recorded ppg_bpm_live at 0% and nothing on
                    // screen said so — a finger off the lens looked identical to
                    // a finger on it. A fingertip over a lit torch reads as a
                    // bright, saturated red; anything darker is not skin.
                    ppgRedLive = red
                    synchronized(ppgLock) {
                        ppgRaw.add(PpgRawRow(tMs, red, g.phase.name.lowercase(java.util.Locale.US)))
                    }
                }
            }.onFailure { _s.value = _s.value.copy(error = it.message) }
        } else {
            ppgCamera.stop()
        }
    }

    /** Manual advance (e.g. the walk course is done early). */
    fun nextPhase(owner: LifecycleOwner) {
        phaseJob?.cancel()
        when (_s.value.runPhase) {
            StudyPhase.REST -> runFrom(owner, listOf(StudyPhase.WALK, StudyPhase.RECOVERY))
            StudyPhase.WALK -> runFrom(owner, listOf(StudyPhase.RECOVERY))
            else -> finish()
        }
    }

    fun mark() { grid?.mark(System.currentTimeMillis()) }

    /** Ends capture and writes the CSVs. Called at natural loop end (inside
     *  phaseJob — no self-cancel) or after an explicit cancel (abort/next). */
    private fun finish() {
        h10Job?.cancel()
        ppgCamera.stop()
        imu.stop()
        steps.stop()
        HrRecorder.stop(getApplication())
        val g = grid ?: return
        _s.value = _s.value.copy(runPhase = StudyPhase.DONE)
        val ppgCopy = synchronized(ppgLock) { ArrayList(ppgRaw) }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val files = StudyFiles.write(studyDir, meta(), g.snapshot(), ppgCopy)
                _s.value = _s.value.copy(
                    phase = StudyUiPhase.DONE,
                    savedFiles = files.map { it.name },
                )
                refreshFiles()
            } catch (e: Exception) {
                _s.value = _s.value.copy(error = e.message ?: "Could not write session files.")
            }
        }
    }

    fun abort() {
        phaseJob?.cancel()
        finish()
    }

    fun refreshFiles() {
        val list = studyDir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
        _s.value = _s.value.copy(files = list)
    }

    fun deleteFile(f: File) {
        f.delete()
        refreshFiles()
    }

    fun resetForm() { _s.value = _s.value.copy(phase = StudyUiPhase.FORM, savedFiles = emptyList()) }

    override fun onCleared() {
        phaseJob?.cancel()
        h10Job?.cancel()
        ppgCamera.shutdown()
        imu.stop()
        steps.stop()
        if (HrRecorder.active.value != null) HrRecorder.stop(getApplication())
    }
}

@Composable
fun StudyCaptureScreen(onBack: () -> Unit, onOpenDevice: () -> Unit, vm: StudyCaptureViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val connState by HrBle.state.collectAsStateWithLifecycle()
    val latest by HrBle.latest.collectAsStateWithLifecycle()

    // Camera (PPG) + activity recognition (steps) permissions for the capture.
    var camGranted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        camGranted = res[Manifest.permission.CAMERA] ?: camGranted
    }

    KeepScreenOn(s.phase == StudyUiPhase.RUNNING)

    fun shareFiles(files: List<File>) {
        val uris = files.map {
            FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", it)
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, t.shareFiles))
    }

    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(16.dp)) {
        TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) {
            Text("‹ ${t.navProfile}", color = c.accent, fontWeight = FontWeight.Bold)
        }
        Text(t.studyCaptureTitle, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.studyCaptureIntro, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(14.dp))

        when (s.phase) {
            StudyUiPhase.FORM -> {
                if (connState != HrConnState.STREAMING) {
                    HpCard {
                        Text(t.strapNeeded, color = c.warn, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        HpButton(t.openDeviceManager, onClick = onOpenDevice)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (!camGranted) {
                    HpCard {
                        Text(t.fingerOnCamera, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        HpOutlineButton(
                            t.btGrant,
                            onClick = {
                                permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACTIVITY_RECOGNITION))
                            },
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
                HpCard {
                    HpTextField(s.code, { vm.onField("code", it) }, t.subjectCode)
                    Spacer(Modifier.height(8.dp))
                    Text(t.cohortLabel, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                    Row {
                        Choice(t.cohortHealthy, s.cohort == "healthy") { vm.setCohort("healthy") }
                        Spacer(Modifier.width(8.dp))
                        Choice(t.cohortCardiac, s.cohort == "cardiac") { vm.setCohort("cardiac") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        HpTextField(s.age, { vm.onField("age", it) }, t.ageLabel, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        HpTextField(s.fitzpatrick, { vm.onField("fitz", it) }, t.fitzpatrickLabel, modifier = Modifier.weight(1.4f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(t.sexLabel, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                    Row {
                        Choice(t.sexM, s.sex == "m") { vm.setSex("m") }
                        Spacer(Modifier.width(8.dp))
                        Choice(t.sexF, s.sex == "f") { vm.setSex("f") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = s.betaBlocker, onCheckedChange = { vm.setBetaBlocker(it) },
                            colors = CheckboxDefaults.colors(checkedColor = c.accent),
                        )
                        Text(t.betaBlockerLabel, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                    }
                    HpTextField(s.restingHr, { vm.onField("rhr", it) }, t.restingHrOptional)
                    Spacer(Modifier.height(10.dp))
                    Text(t.phaseDurations, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(4.dp))
                    Row {
                        HpTextField(s.restMin, { vm.onField("rest", it) }, t.restMinLabel, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        HpTextField(s.walkMin, { vm.onField("walk", it) }, t.walkMinLabel, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        HpTextField(s.recoveryMin, { vm.onField("rec", it) }, t.recoveryMinLabel, modifier = Modifier.weight(1f))
                    }
                    if (s.error != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(s.error!!, color = c.alert, style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.height(12.dp))
                    HpButton(
                        t.beginStudySession,
                        onClick = { vm.begin(owner, t) },
                        enabled = camGranted && connState == HrConnState.STREAMING,
                    )
                }
                Spacer(Modifier.height(16.dp))
                FilesSection(s, t, onShare = { shareFiles(listOf(it)) }, onDelete = { vm.deleteFile(it) })
            }

            StudyUiPhase.RUNNING -> {
                val phaseLabel = when (s.runPhase) {
                    StudyPhase.REST -> t.phaseRest
                    StudyPhase.WALK -> t.phaseWalk
                    StudyPhase.RECOVERY -> t.phaseRecovery
                    StudyPhase.DONE -> t.phaseDone
                }
                HpCard {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text(phaseLabel, style = MaterialTheme.typography.titleMedium, color = c.accentInk, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "%d:%02d".format(s.phaseSecondsLeft / 60, s.phaseSecondsLeft % 60),
                            style = MaterialTheme.typography.displayMedium, color = c.ink, fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (s.runPhase == StudyPhase.WALK) t.pocketPhone else t.fingerOnCamera,
                            color = c.ink2, style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            MiniStat("H10", latest?.hr?.let { "$it" } ?: "—", c.good)
                            if (s.runPhase != StudyPhase.WALK) {
                                MiniStat("PPG", s.ppgBpm?.let { "$it" } ?: "…",
                                    if (s.ppgWeak) c.warn else c.accent)
                            }
                            MiniStat(t.gridRowsLabel, "${s.gridRows}", c.ink2)
                        }
                        // A colour change alone is not a cue: it fails for anyone
                        // who cannot distinguish it, and this is the one message
                        // that says "this is not working". Both study sessions on
                        // 2026-07-24 produced ppg_bpm_live at 0% with nothing on
                        // screen to say so.
                        if (s.ppgWeak) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                t.ppgWeakHint, color = c.warn,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row {
                    HpOutlineButton(t.tapMarker, onClick = { vm.mark() }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    HpOutlineButton(t.nextPhase, onClick = { vm.nextPhase(owner) }, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                HpButton(t.stopSession, onClick = { vm.abort() })
            }

            StudyUiPhase.DONE -> {
                HpCard {
                    Text(t.studySaved, color = c.good, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    s.savedFiles.forEach { Text(it, color = c.ink2, style = MaterialTheme.typography.labelSmall) }
                    Spacer(Modifier.height(10.dp))
                    Row {
                        HpButton(
                            t.shareFiles,
                            onClick = { shareFiles(s.files.filter { it.name in s.savedFiles }) },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        HpOutlineButton(t.beginStudySession, onClick = { vm.resetForm() }, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(16.dp))
                FilesSection(s, t, onShare = { shareFiles(listOf(it)) }, onDelete = { vm.deleteFile(it) })
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun FilesSection(
    s: StudyUi,
    t: com.hridpindo.app.i18n.Strings,
    onShare: (File) -> Unit,
    onDelete: (File) -> Unit,
) {
    val c = HpTheme.colors
    if (s.files.isEmpty()) return
    SectionTitle(t.sessionFiles)
    Spacer(Modifier.height(8.dp))
    HpCard {
        s.files.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, color = c.ink, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    Text("${f.length() / 1024} KB", color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = { onShare(f) }) { Text(t.shareFiles, color = c.accent) }
                TextButton(onClick = { onDelete(f) }) { Text(t.deleteFile, color = c.alert) }
            }
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = HpTheme.colors
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) c.accentSoft else c.surfaceAlt)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            color = if (selected) c.accentInk else c.ink2,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    val c = HpTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = color, fontWeight = FontWeight.Bold)
        Text(label, color = c.ink3, style = MaterialTheme.typography.labelSmall)
    }
}
