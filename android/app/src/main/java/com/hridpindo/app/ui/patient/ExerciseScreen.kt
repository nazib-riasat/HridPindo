package com.hridpindo.app.ui.patient

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.MonitorHeart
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.AssignedTest
import androidx.compose.foundation.layout.width
import com.hridpindo.app.data.DetectedSession
import com.hridpindo.app.data.ExerciseSessionRow
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.ui.isoToLocal
import com.hridpindo.app.data.RehabExercise
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.ActionCard
import com.hridpindo.app.ui.EmptyCard
import com.hridpindo.app.ui.ErrorBox
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.InfoCenter
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ExerciseState(
    val loading: Boolean = true,
    val error: String? = null,
    val items: List<RehabExercise> = emptyList(),
    val assignedTests: List<AssignedTest> = emptyList(),
    val detected: List<DetectedSession> = emptyList(),
    /** Sessions already recorded — hand-logged, from a live strap session, or
     *  from a confirmed detection. Until 2026-08-19 nothing read these back,
     *  so confirming a detection made it disappear from the patient's view. */
    val recent: List<ExerciseSessionRow> = emptyList(),
    val logFor: RehabExercise? = null,
    val saving: Boolean = false,
    val saveError: String? = null,
)

class ExerciseViewModel : ViewModel() {
    // Detections the patient has not looked at yet (Block 3.11). Kept separate
    // from `items` because a detection is NOT a prescribed exercise — it is a
    // question about something the strap noticed.
    private val _s = MutableStateFlow(ExerciseState())
    val s = _s.asStateFlow()

    init { load() }

    fun load() {
        _s.value = _s.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                _s.value = _s.value.copy(
                    loading = false,
                    items = PatientRepo.prescribedExercises(),
                    assignedTests = PatientRepo.assignedTests(),
                    detected = PatientRepo.detectedSessions(onlyNew = true),
                    recent = PatientRepo.recentSessions(),
                )
            } catch (e: Exception) {
                _s.value = _s.value.copy(loading = false, error = e.message ?: "Failed to load.")
            }
        }
    }

    /**
     * Answer the "was this your rehab session?" question.
     *
     * Removed from the list immediately so the tap feels like it registered —
     * but **put back if the write failed**. A review that silently did nothing is
     * the worst outcome available here: the patient walks away believing they
     * answered, and the detection sits unreviewed forever. The card returning
     * with a message is worth more than the smoother animation.
     */
    fun review(d: DetectedSession, confirmed: Boolean) {
        val before = _s.value.detected
        _s.value = _s.value.copy(detected = before.filterNot { it.id == d.id }, saveError = null)
        viewModelScope.launch {
            if (!PatientRepo.reviewDetection(d, confirmed)) {
                _s.value = _s.value.copy(
                    detected = before,
                    saveError = "Could not save your answer. Please try again.",
                )
            } else if (confirmed) {
                // Confirming creates an `exercise_sessions` row server-side, so
                // re-read the list. Without this the card disappears and nothing
                // takes its place until the screen is reopened — which is exactly
                // how a confirmed session came to look like it had been discarded.
                _s.value = _s.value.copy(recent = PatientRepo.recentSessions())
            }
        }
    }

    fun openLog(rx: RehabExercise) { _s.value = _s.value.copy(logFor = rx, saveError = null) }
    fun closeLog() { _s.value = _s.value.copy(logFor = null) }

    fun logSession(
        rx: RehabExercise,
        durationMin: String,
        avgHr: String,
        maxHr: String,
        chestPain: Boolean,
        dizziness: Boolean,
        palpitations: Boolean,
        sob: Boolean,
    ) {
        viewModelScope.launch {
            val pid = PatientRepo.appUserId()
            if (pid == null) {
                _s.value = _s.value.copy(saveError = "Not signed in."); return@launch
            }
            val dur = durationMin.trim().toIntOrNull()
            if (dur == null || dur <= 0) {
                _s.value = _s.value.copy(saveError = "Enter a valid duration."); return@launch
            }
            val obj = buildJsonObject {
                put("patient_id", pid)
                put("device_source", "manual")
                rx.exercise_id?.let { put("exercise_id", it) }
                rx.id?.let { put("rehab_exercise_id", it) }
                put("duration_min", dur)
                avgHr.trim().toIntOrNull()?.let { put("heart_rate_avg", it) }
                maxHr.trim().toIntOrNull()?.let { put("heart_rate_max", it) }
                put("symptom_chest_pain", chestPain)
                put("symptom_dizziness", dizziness)
                put("symptom_palpitations", palpitations)
                put("symptom_shortness_of_breath", sob)
            }
            _s.value = _s.value.copy(saving = true, saveError = null)
            try {
                PatientRepo.logSession(obj)
                _s.value = _s.value.copy(saving = false, logFor = null)
            } catch (e: Exception) {
                _s.value = _s.value.copy(saving = false, saveError = e.message ?: "Save failed.")
            }
        }
    }
}

@Composable
fun ExerciseScreen(
    onWalkTest: () -> Unit = {},
    onMovementTests: () -> Unit = {},
    onLiveSession: () -> Unit = {},
    vm: ExerciseViewModel = viewModel(),
) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors

    Column(Modifier.fillMaxSize().background(c.bg).padding(20.dp)) {
        Text(t.navExercise, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(14.dp))
        ActionCard(
            Icons.AutoMirrored.Outlined.DirectionsWalk, t.walkTests,
            "${t.sixMinWalk} · ${t.twoMinWalk}", onClick = onWalkTest,
        )
        Spacer(Modifier.height(10.dp))
        ActionCard(
            Icons.Outlined.Accessibility, t.movementTests,
            "${t.stsTitle} · ${t.tugTitle} · ${t.gaitTitle}", onClick = onMovementTests,
        )
        Spacer(Modifier.height(10.dp))
        ActionCard(Icons.Outlined.MonitorHeart, t.hrLiveTitle, t.hrLiveDesc, onClick = onLiveSession)
        Spacer(Modifier.height(16.dp))

        // ── "We noticed some activity" (Block 3.11) ──
        // Placed above the assigned tests because it is a question waiting on the
        // patient, and questions outrank reminders. Shown only when there IS
        // something to answer — an empty state here would be a permanent
        // reminder that the feature exists, which is not worth a card.
        if (s.detected.isNotEmpty()) {
            HpCard {
                Text(
                    t.detectedTitle, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = c.ink,
                )
                Spacer(Modifier.height(2.dp))
                Text(t.detectedHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                s.saveError?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = c.warn, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(10.dp))
                s.detected.forEach { d ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(
                            "${isoToLocal(d.started_at)} · ${d.duration_min} ${t.minutesShort}",
                            color = c.ink, style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        // Descriptive only — an average, a peak, and how far the
                        // rate came back down. Nothing here interprets anything.
                        val bits = buildList {
                            d.hr_mean?.let { add("${t.avgLabel} $it ${t.bpmUnit}") }
                            d.hr_peak?.let { add("${t.peakLabel} $it ${t.bpmUnit}") }
                            // Null means the recovery window was unusable, NOT
                            // that recovery was poor — so it renders as nothing
                            // at all rather than as a zero or a dash.
                            d.hrr_bpm?.let { add("${t.recoveryLabel} −$it ${t.bpmUnit}") }
                        }
                        if (bits.isNotEmpty()) {
                            Text(
                                bits.joinToString(" · "), color = c.ink2,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        // The rule that produced the detection. The patient is
                        // being asked to judge our guess, so they are owed the
                        // reason we guessed (BLOCK3 §6).
                        Spacer(Modifier.height(4.dp))
                        Text(d.rule, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HpButton(
                                t.detectedConfirm, onClick = { vm.review(d, true) },
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = { vm.review(d, false) }) {
                                Text(t.detectedReject, color = c.ink2, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // ── what the patient has actually done ────────────────────────────
        // Descriptive only: when, how long, and the rate if a strap was worn.
        // No verdict, no band, no "good/poor" — grading a session is a clinical
        // judgement, and `activity_class` is deliberately not shown here either
        // (the label is for a clinician reading a wear, not for the patient).
        if (!s.loading) {
            HpCard {
                Text(
                    t.recentTitle, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = c.ink,
                )
                Spacer(Modifier.height(8.dp))
                if (s.recent.isEmpty()) {
                    Text(t.recentEmpty, color = c.ink3, style = MaterialTheme.typography.labelMedium)
                } else {
                    s.recent.forEach { r ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            val head = buildString {
                                append(isoToLocal(r.recorded_at))
                                r.duration_min?.let { append(" · $it ${t.minutesShort}") }
                            }
                            Text(
                                head, color = c.ink, style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            val bits = buildList {
                                r.heart_rate_avg?.let { add("${t.avgLabel} $it ${t.bpmUnit}") }
                                r.heart_rate_max?.let { add("${t.peakLabel} $it ${t.bpmUnit}") }
                                r.rpe?.let { add("RPE $it") }
                                // Where the numbers came from, because a strap
                                // reading and a remembered one are not the same
                                // measurement and must not look alike.
                                // Map to words. The else branch used to print the
                                // raw column value, so a confirmed detection showed
                                // the patient the literal token "auto_detected".
                                // An unrecognised source now adds nothing at all:
                                // a database enum is not a sentence.
                                when (r.device_source) {
                                    "ble_strap" -> add(t.srcStrap)
                                    "auto_detected" -> add(t.srcAuto)
                                    "manual", null -> add(t.srcManual)
                                    else -> {}
                                }
                            }
                            if (bits.isNotEmpty()) {
                                Text(
                                    bits.joinToString(" · "), color = c.ink2,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        if (s.assignedTests.isNotEmpty()) {
            HpCard {
                Text(t.assignedTestsTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.ink)
                Spacer(Modifier.height(2.dp))
                Text(t.assignedTestsHint, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(8.dp))
                s.assignedTests.forEach { a ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(a.functional_tests?.test_type ?: "#${a.test_id}", color = c.ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        a.functional_tests?.category?.let {
                            Text(it, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        when {
            s.loading -> InfoCenter(t.loading)
            s.error != null -> ErrorBox(s.error!!, t.retry, vm::load)
            s.items.isEmpty() -> EmptyCard(t.noExercises)
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(s.items) { rx -> ExerciseCard(rx, t) { vm.openLog(rx) } }
            }
        }
    }

    s.logFor?.let { rx ->
        LogSessionDialog(rx, s.saving, s.saveError, t, vm::closeLog) { dur, avg, max, cp, dz, pl, sb ->
            vm.logSession(rx, dur, avg, max, cp, dz, pl, sb)
        }
    }
}

@Composable
private fun ExerciseCard(rx: RehabExercise, t: Strings, onLog: () -> Unit) {
    val c = HpTheme.colors
    HpCard {
        Text(rx.exercises?.exercise_type ?: t.navExercise, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.ink)
        rx.exercises?.category?.let {
            Spacer(Modifier.height(2.dp))
            Text(it, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        val meta = buildList {
            rx.target_duration_min?.let { add("${t.target}: $it ${t.minUnit}") }
            if (rx.target_hr_low_bpm != null && rx.target_hr_high_bpm != null) {
                add("${t.targetHr}: ${rx.target_hr_low_bpm}–${rx.target_hr_high_bpm} bpm")
            }
        }
        if (meta.isNotEmpty()) {
            Text(meta.joinToString("   ·   "), color = c.ink2, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
        }
        HpButton(t.logSession, onClick = onLog)
    }
}

@Composable
private fun LogSessionDialog(
    rx: RehabExercise,
    saving: Boolean,
    error: String?,
    t: Strings,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Boolean, Boolean, Boolean, Boolean) -> Unit,
) {
    val c = HpTheme.colors
    var duration by remember(rx.id) { mutableStateOf(rx.target_duration_min?.toString() ?: "") }
    var avg by remember(rx.id) { mutableStateOf("") }
    var max by remember(rx.id) { mutableStateOf("") }
    var chestPain by remember(rx.id) { mutableStateOf(false) }
    var dizziness by remember(rx.id) { mutableStateOf(false) }
    var palpitations by remember(rx.id) { mutableStateOf(false) }
    var sob by remember(rx.id) { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface)
                .padding(20.dp).verticalScroll(rememberScrollState()),
        ) {
            Text(t.sessionTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = c.ink)
            Spacer(Modifier.height(14.dp))
            HpTextField(duration, { duration = it }, t.durationMin, keyboardType = KeyboardType.Number)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HpTextField(avg, { avg = it }, t.avgHr, modifier = Modifier.weight(1f), keyboardType = KeyboardType.Number)
                HpTextField(max, { max = it }, t.maxHr, modifier = Modifier.weight(1f), keyboardType = KeyboardType.Number)
            }
            Spacer(Modifier.height(14.dp))
            Text(t.anySymptoms, color = c.ink2, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            CheckRow(t.symChestPain, chestPain) { chestPain = it }
            CheckRow(t.symDizziness, dizziness) { dizziness = it }
            CheckRow(t.symPalpitations, palpitations) { palpitations = it }
            CheckRow(t.symSob, sob) { sob = it }
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error, color = c.alert, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(16.dp))
            HpButton(t.save, loading = saving, onClick = {
                onSave(duration, avg, max, chestPain, dizziness, palpitations, sob)
            })
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(t.cancel, color = c.ink2)
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = HpTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onChange,
            colors = CheckboxDefaults.colors(checkedColor = c.accent),
        )
        Text(label, color = c.ink, style = MaterialTheme.typography.bodyMedium)
    }
}
