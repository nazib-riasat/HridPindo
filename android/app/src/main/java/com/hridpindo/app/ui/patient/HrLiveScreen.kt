package com.hridpindo.app.ui.patient

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.RehabExercise
import com.hridpindo.app.data.ble.HrBle
import com.hridpindo.app.data.ble.HrConnState
import com.hridpindo.app.data.ble.HrRecorder
import com.hridpindo.app.data.ble.HrSessionStats
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpOutlineButton
import com.hridpindo.app.ui.KeepScreenOn
import com.hridpindo.app.ui.SectionTitle
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class LivePhase { SETUP, RUNNING, RECOVERY, SUMMARY, SAVED }

data class HrLiveUi(
    val phase: LivePhase = LivePhase.SETUP,
    val rxList: List<RehabExercise> = emptyList(),
    val rx: RehabExercise? = null,
    val elapsedSec: Int = 0,
    val recoveryLeft: Int = 0,
    val hrPeak: Int? = null,
    val hrAt1Min: Int? = null,
    val summary: HrSessionStats.Summary? = null,
    // symptom flags for the rehab-session log (STEP 4 parity)
    val chestPain: Boolean = false,
    val dizziness: Boolean = false,
    val palpitations: Boolean = false,
    val sob: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
)

class HrLiveViewModel(app: Application) : AndroidViewModel(app) {
    private val _s = MutableStateFlow(HrLiveUi())
    val s = _s.asStateFlow()
    private var timerJob: Job? = null

    init {
        HrBle.attach(app)
        viewModelScope.launch {
            runCatching { PatientRepo.prescribedExercises() }.getOrNull()?.let { list ->
                _s.value = _s.value.copy(rxList = list, rx = list.firstOrNull { it.target_hr_low_bpm != null })
            }
        }
    }

    fun pickRx(rx: RehabExercise?) { _s.value = _s.value.copy(rx = rx) }

    fun start() {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val pid = PatientRepo.appUserId() ?: run {
                _s.value = _s.value.copy(error = "Not signed in."); return@launch
            }
            val rx = _s.value.rx
            HrRecorder.start(
                app, pid, "exercise",
                targetLow = rx?.target_hr_low_bpm, targetHigh = rx?.target_hr_high_bpm,
            )
            _s.value = _s.value.copy(phase = LivePhase.RUNNING, elapsedSec = 0, error = null)
            timerJob = viewModelScope.launch {
                while (true) {
                    delay(1000)
                    _s.value = _s.value.copy(elapsedSec = _s.value.elapsedSec + 1)
                }
            }
        }
    }

    /** Stop exercising → 60 s seated recovery (HRR = peak − HR@1min, a number only). */
    fun stopToRecovery() {
        timerJob?.cancel()
        val peak = HrRecorder.statsFlow.value?.max
        _s.value = _s.value.copy(phase = LivePhase.RECOVERY, hrPeak = peak, recoveryLeft = 60)
        timerJob = viewModelScope.launch {
            for (left in 60 downTo 1) {
                _s.value = _s.value.copy(recoveryLeft = left)
                delay(1000)
            }
            val at1 = HrBle.latest.value?.hr
            finishSession(hrAt1Min = at1)
        }
    }

    fun skipRecovery() {
        timerJob?.cancel()
        finishSession(hrAt1Min = null)
    }

    private fun finishSession(hrAt1Min: Int?) {
        val app = getApplication<Application>()
        val peak = _s.value.hrPeak
        val hrr = if (peak != null && hrAt1Min != null && peak >= hrAt1Min) peak - hrAt1Min else null
        val summary = HrRecorder.stop(app, hrr1Min = hrr, notes = _s.value.rx?.exercises?.exercise_type)
        _s.value = _s.value.copy(
            phase = LivePhase.SUMMARY, summary = summary, hrAt1Min = hrAt1Min,
        )
    }

    fun onFlag(which: String, v: Boolean) {
        _s.value = when (which) {
            "cp" -> _s.value.copy(chestPain = v)
            "dz" -> _s.value.copy(dizziness = v)
            "pl" -> _s.value.copy(palpitations = v)
            else -> _s.value.copy(sob = v)
        }
    }

    /** Writes the STEP-4 exercise_sessions row (strap-sourced HR prefills, symptom
     *  flags fire the server alert engine) + the structured HRR test result. */
    fun logSession() {
        val st = _s.value
        val summary = st.summary
        _s.value = st.copy(saving = true, error = null)
        viewModelScope.launch {
            try {
                val pid = PatientRepo.appUserId() ?: throw IllegalStateException("Not signed in.")
                PatientRepo.logSession(
                    buildJsonObject {
                        put("patient_id", pid)
                        put("device_source", "ble_strap")
                        st.rx?.exercise_id?.let { put("exercise_id", it) }
                        st.rx?.id?.let { put("rehab_exercise_id", it) }
                        put("duration_min", (st.elapsedSec / 60).coerceAtLeast(1))
                        summary?.avg?.let { put("heart_rate_avg", kotlin.math.round(it).toInt()) }
                        summary?.max?.let { put("heart_rate_max", it) }
                        put("symptom_chest_pain", st.chestPain)
                        put("symptom_dizziness", st.dizziness)
                        put("symptom_palpitations", st.palpitations)
                        put("symptom_shortness_of_breath", st.sob)
                    },
                )
                val peak = st.hrPeak
                val at1 = st.hrAt1Min
                if (peak != null && at1 != null && peak >= at1) {
                    PatientRepo.logTestResult(
                        testType = "hrr_1min",
                        method = "ble_strap",
                        primaryValue = (peak - at1).toDouble(),
                        unit = "bpm",
                        secondary = buildJsonObject {
                            put("hr_peak", peak)
                            put("hr_at_1min", at1)
                            put("device_name", HrBle.deviceName.value)
                        },
                    )
                }
                _s.value = _s.value.copy(phase = LivePhase.SAVED, saving = false)
            } catch (e: Exception) {
                _s.value = _s.value.copy(saving = false, error = e.message ?: "Save failed.")
            }
        }
    }

    fun reset() { _s.value = HrLiveUi(rxList = _s.value.rxList, rx = _s.value.rx) }

    override fun onCleared() {
        // Leaving the screen mid-session: close and persist what we captured.
        if (HrRecorder.active.value != null) HrRecorder.stop(getApplication())
    }
}

@Composable
fun HrLiveScreen(onBack: () -> Unit, onOpenDevice: () -> Unit, vm: HrLiveViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    val connState by HrBle.state.collectAsStateWithLifecycle()
    val latest by HrBle.latest.collectAsStateWithLifecycle()
    // Readings are suppressed while the strap is off the body (C41), so `latest`
    // is null then — the warning has to come from this instead.
    val noSkinContact by HrBle.noSkinContact.collectAsStateWithLifecycle()
    val stats by HrRecorder.statsFlow.collectAsStateWithLifecycle()

    KeepScreenOn(s.phase == LivePhase.RUNNING || s.phase == LivePhase.RECOVERY)

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) {
            Text("‹ ${t.navExercise}", color = c.accent, fontWeight = FontWeight.Bold)
        }
        Text(t.hrLiveTitle, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.hrLiveDesc, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(14.dp))

        when (s.phase) {
            LivePhase.SETUP -> {
                if (connState != HrConnState.STREAMING) {
                    HpCard {
                        Text(t.strapNeeded, color = c.warn, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        HpButton(t.openDeviceManager, onClick = onOpenDevice)
                    }
                } else {
                    SectionTitle(t.pickExercise)
                    Spacer(Modifier.height(8.dp))
                    HpCard {
                        RxChoice(t.freeSession, s.rx == null) { vm.pickRx(null) }
                        s.rxList.forEach { rx ->
                            val name = rx.exercises?.exercise_type ?: "Exercise"
                            val zone = if (rx.target_hr_low_bpm != null && rx.target_hr_high_bpm != null) {
                                " · ${rx.target_hr_low_bpm}–${rx.target_hr_high_bpm} ${t.bpmUnit}"
                            } else ""
                            RxChoice("$name$zone", s.rx?.id == rx.id) { vm.pickRx(rx) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    HpCard {
                        val rx = s.rx
                        Text(
                            if (rx?.target_hr_low_bpm != null && rx.target_hr_high_bpm != null) {
                                "${t.targetZone}: ${rx.target_hr_low_bpm}–${rx.target_hr_high_bpm} ${t.bpmUnit}"
                            } else t.noTargetZone,
                            color = c.ink2, style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(10.dp))
                        HpButton(t.startSession, onClick = { vm.start() })
                    }
                }
            }

            LivePhase.RUNNING -> {
                val hr = latest?.hr
                val rx = s.rx
                // Locals: cross-module properties (the :shared DTO) can't smart-cast.
                val zoneLo = rx?.target_hr_low_bpm
                val zoneHi = rx?.target_hr_high_bpm
                val zoneColor = when {
                    hr == null || zoneLo == null || zoneHi == null -> c.accent
                    hr < zoneLo -> c.warn
                    hr > zoneHi -> c.alert
                    else -> c.good
                }
                HpCard {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            hr?.toString() ?: "—",
                            style = MaterialTheme.typography.displayMedium, color = zoneColor, fontWeight = FontWeight.Bold,
                        )
                        Text(t.bpmUnit, color = c.ink3)
                        if (zoneLo != null && zoneHi != null && hr != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                when {
                                    hr < zoneLo -> t.zoneBelow
                                    hr > zoneHi -> t.zoneAbove
                                    else -> t.zoneIn
                                },
                                color = zoneColor, fontWeight = FontWeight.Bold,
                            )
                        }
                        if (noSkinContact) {
                            Spacer(Modifier.height(4.dp))
                            Text(t.strapContactLost, color = c.warn, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                HpCard {
                    StatRow(t.elapsed, fmtMinSec(s.elapsedSec))
                    StatRow(t.avgHr, stats?.avg?.let { "${kotlin.math.round(it).toInt()} ${t.bpmUnit}" } ?: "—")
                    StatRow(t.maxHr, stats?.max?.let { "$it ${t.bpmUnit}" } ?: "—")
                    if (s.rx?.target_hr_low_bpm != null) {
                        StatRow(t.inZoneTime, fmtMinSec(stats?.inZoneSec ?: 0))
                    }
                }
                Spacer(Modifier.height(12.dp))
                HpButton(t.stopSession, onClick = { vm.stopToRecovery() })
            }

            LivePhase.RECOVERY -> {
                HpCard {
                    Text(t.recoveryTitle, style = MaterialTheme.typography.titleMedium, color = c.ink)
                    Spacer(Modifier.height(6.dp))
                    Text(t.recoveryDesc, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent)
                        Spacer(Modifier.width(10.dp))
                        Text("${s.recoveryLeft}s", style = MaterialTheme.typography.headlineSmall, color = c.ink)
                        Spacer(Modifier.width(12.dp))
                        Text(latest?.hr?.let { "${it} ${t.bpmUnit}" } ?: "—", color = c.ink2)
                    }
                    Spacer(Modifier.height(10.dp))
                    HpOutlineButton(t.recoverySkip, onClick = { vm.skipRecovery() })
                }
            }

            LivePhase.SUMMARY -> {
                HpCard {
                    StatRow(t.elapsed, fmtMinSec(s.elapsedSec))
                    StatRow(t.avgHr, s.summary?.avg?.let { "${kotlin.math.round(it).toInt()} ${t.bpmUnit}" } ?: "—")
                    StatRow(t.maxHr, s.summary?.max?.let { "$it ${t.bpmUnit}" } ?: "—")
                    if (s.rx?.target_hr_low_bpm != null) StatRow(t.inZoneTime, fmtMinSec(s.summary?.inZoneSec ?: 0))
                    val peak = s.hrPeak
                    val at1 = s.hrAt1Min
                    if (peak != null && at1 != null && peak >= at1) {
                        StatRow(t.hrrLabel, "${peak - at1} ${t.bpmUnit}")
                    }
                }
                Spacer(Modifier.height(10.dp))
                SectionTitle(t.anySymptoms)
                Spacer(Modifier.height(6.dp))
                HpCard {
                    FlagRow(t.symChestPain, s.chestPain) { vm.onFlag("cp", it) }
                    FlagRow(t.symDizziness, s.dizziness) { vm.onFlag("dz", it) }
                    FlagRow(t.symPalpitations, s.palpitations) { vm.onFlag("pl", it) }
                    FlagRow(t.symSob, s.sob) { vm.onFlag("sob", it) }
                }
                if (s.error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(s.error!!, color = c.alert, style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(12.dp))
                HpButton(t.logRehabSession, onClick = { vm.logSession() }, loading = s.saving)
            }

            LivePhase.SAVED -> {
                HpCard {
                    Text(t.strapSessionSaved, color = c.good, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    HpOutlineButton(t.startSession, onClick = { vm.reset() })
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RxChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = HpTheme.colors
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) c.accentSoft else c.surfaceAlt)
            .then(if (selected) Modifier.border(1.dp, c.accent, RoundedCornerShape(10.dp)) else Modifier)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = if (selected) c.accentInk else c.ink2,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    val c = HpTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        Text(value, color = c.ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FlagRow(label: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    val c = HpTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Checkbox(
            checked = checked, onCheckedChange = onChecked,
            colors = CheckboxDefaults.colors(checkedColor = c.accent),
        )
        Text(label, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun fmtMinSec(totalSec: Int): String = "%d:%02d".format(totalSec / 60, totalSec % 60)
