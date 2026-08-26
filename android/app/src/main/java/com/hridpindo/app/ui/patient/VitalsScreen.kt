package com.hridpindo.app.ui.patient

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Bloodtype
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.Vital
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.ActionCard
import com.hridpindo.app.ui.EmptyCard
import com.hridpindo.app.ui.ErrorBox
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.IconChip
import com.hridpindo.app.ui.InfoCenter
import com.hridpindo.app.ui.fmtNum
import com.hridpindo.app.ui.isoToLocal
import com.hridpindo.app.ui.theme.HpTheme

/** One "current reading": the most recent value of a vital + when it was taken. */
private data class CurrentReading(
    val key: String,
    val label: String,
    val value: String,
    val unit: String,
    val at: String?,
)

/**
 * Per-vital latest values: for each vital type, walk the (newest-first) history
 * and take the FIRST record that actually contains it — so a vital missing from
 * the latest entry falls back to the most recent record that has it.
 */
private fun currentReadings(vitals: List<Vital>, t: Strings): List<CurrentReading> {
    fun first(pick: (Vital) -> String?): Pair<String, String?>? {
        for (v in vitals) {
            val s = pick(v)
            if (s != null) return s to v.recorded_at
        }
        return null
    }
    return buildList {
        first { v -> v.heart_rate?.toString() }
            ?.let { (s, at) -> add(CurrentReading("hr", t.heartRate, s, "bpm", at)) }
        first { v -> if (v.systolic_bp != null && v.diastolic_bp != null) "${v.systolic_bp}/${v.diastolic_bp}" else null }
            ?.let { (s, at) -> add(CurrentReading("bp", t.bloodPressure, s, "mmHg", at)) }
        first { v -> v.o2_saturation?.let(::fmtNum) }
            ?.let { (s, at) -> add(CurrentReading("spo2", t.spo2, s, "%", at)) }
        first { v -> v.respiratory_rate?.toString() }
            ?.let { (s, at) -> add(CurrentReading("rr", t.respRate, s, "/min", at)) }
        first { v -> v.blood_glucose?.let(::fmtNum) }
            ?.let { (s, at) -> add(CurrentReading("glucose", t.glucose, s, "mg/dL", at)) }
        first { v -> v.weight?.let(::fmtNum) }
            ?.let { (s, at) -> add(CurrentReading("weight", t.weightLabel, s, "kg", at)) }
        first { v -> v.temperature?.let(::fmtNum) }
            ?.let { (s, at) -> add(CurrentReading("temp", t.temperature, s, "°C", at)) }
        first { v -> v.hrv?.let(::fmtNum) }
            ?.let { (s, at) -> add(CurrentReading("hrv", t.hrv, s, "ms", at)) }
    }
}

private fun vitalIcon(key: String): ImageVector = when (key) {
    "hr" -> Icons.Outlined.MonitorHeart
    "bp" -> Icons.Outlined.WaterDrop
    "spo2" -> Icons.Outlined.Air
    "rr" -> Icons.Outlined.Air
    "glucose" -> Icons.Outlined.Bloodtype
    "weight" -> Icons.Outlined.MonitorWeight
    "hrv" -> Icons.Outlined.ShowChart
    else -> Icons.Outlined.DeviceThermostat
}

@Composable
fun VitalsScreen(onMeasure: () -> Unit = {}, onDevice: () -> Unit = {}, vm: VitalsViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    var showHistory by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(c.bg).padding(20.dp)) {
        Text(t.navVitals, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(14.dp))
        HpButton(t.logVitals, onClick = vm::openLog)
        Spacer(Modifier.height(10.dp))
        ActionCard(Icons.Outlined.PhotoCamera, t.measureWithCamera, t.wellnessHr, onClick = onMeasure)
        Spacer(Modifier.height(10.dp))
        ActionCard(Icons.Outlined.MonitorHeart, t.deviceTitle, t.strapRestingTitle, onClick = onDevice)
        Spacer(Modifier.height(14.dp))

        // Current | History segmented switch (web SegTabs treatment).
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).background(c.sunk).padding(4.dp),
        ) {
            SegTab(t.vitalsCurrent, active = !showHistory) { showHistory = false }
            SegTab(t.vitalsHistory, active = showHistory) { showHistory = true }
        }
        Spacer(Modifier.height(14.dp))

        when {
            s.loading -> InfoCenter(t.loading)
            s.error != null && s.vitals.isEmpty() -> ErrorBox(s.error!!, t.retry, vm::load)
            s.vitals.isEmpty() -> EmptyCard(t.noVitalsYet)
            showHistory -> LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(s.vitals) { v -> VitalRow(v, t) }
            }
            else -> {
                val readings = remember(s.vitals, t) { currentReadings(s.vitals, t) }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (row in readings.chunked(2)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (r in row) CurrentCard(r, Modifier.weight(1f))
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    if (s.showLog) {
        LogVitalsDialog(
            saving = s.saving, error = s.error, outOfRange = s.outOfRange, t = t,
            onDismiss = vm::closeLog,
            onSave = { fields, force -> vm.save(fields, force) },
        )
    }
}

/** Localized vital name for the plausibility warning (C3). */
private fun vitalFieldLabel(key: String, t: Strings): String = when (key) {
    "heart_rate" -> t.heartRate
    "systolic_bp", "diastolic_bp" -> t.bloodPressure
    "respiratory_rate" -> t.respRate
    "o2_saturation" -> t.spo2
    "weight" -> t.weightLabel
    "blood_glucose" -> t.glucose
    "temperature" -> t.temperature
    else -> key
}

@Composable
private fun SegTab(label: String, active: Boolean, onClick: () -> Unit) {
    val c = HpTheme.colors
    Text(
        label,
        color = if (active) c.ink else c.ink3,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) c.surface else androidx.compose.ui.graphics.Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 8.dp),
    )
}

@Composable
private fun CurrentCard(r: CurrentReading, modifier: Modifier = Modifier) {
    val c = HpTheme.colors
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(c.surface)
            .border(1.dp, c.border, RoundedCornerShape(16.dp)).padding(14.dp),
    ) {
        IconChip(vitalIcon(r.key), c.accentSoft, c.accentInk, size = 38.dp, corner = 11.dp)
        Spacer(Modifier.height(10.dp))
        Text(r.label, color = c.ink2, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(r.value, color = c.ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            Text(" ${r.unit}", color = c.ink3, style = MaterialTheme.typography.bodySmall)
        }
        r.at?.let {
            Spacer(Modifier.height(4.dp))
            Text(isoToLocal(it), color = c.ink3, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun VitalRow(v: Vital, t: Strings) {
    val c = HpTheme.colors
    HpCard {
        Text(
            v.recorded_at?.let(::isoToLocal) ?: "",
            color = c.ink3,
            style = MaterialTheme.typography.labelSmall,
        )
        Spacer(Modifier.height(6.dp))
        val parts = buildList {
            v.heart_rate?.let { add("${t.heartRate} $it bpm") }
            if (v.systolic_bp != null && v.diastolic_bp != null) add("${t.bloodPressure} ${v.systolic_bp}/${v.diastolic_bp}")
            v.o2_saturation?.let { add("${t.spo2} ${fmtNum(it)}%") }
            v.weight?.let { add("${t.weightLabel} ${fmtNum(it)} kg") }
            v.blood_glucose?.let { add("${t.glucose} ${fmtNum(it)}") }
            v.temperature?.let { add("${t.temperature} ${fmtNum(it)}°C") }
            v.respiratory_rate?.let { add("${t.respRate} $it") }
        }
        Text(
            if (parts.isEmpty()) "—" else parts.joinToString("   ·   "),
            color = c.ink,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun LogVitalsDialog(
    saving: Boolean,
    error: String?,
    outOfRange: List<String>,
    t: Strings,
    onDismiss: () -> Unit,
    onSave: (Map<String, String>, Boolean) -> Unit,
) {
    val c = HpTheme.colors
    var hr by remember { mutableStateOf("") }
    var sys by remember { mutableStateOf("") }
    var dia by remember { mutableStateOf("") }
    var spo2 by remember { mutableStateOf("") }
    var weight by remember { mutableStateOf("") }
    var glucose by remember { mutableStateOf("") }
    var temp by remember { mutableStateOf("") }
    var resp by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface)
                .padding(20.dp).verticalScroll(rememberScrollState()),
        ) {
            Text(t.logVitalsTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = c.ink)
            Spacer(Modifier.height(14.dp))
            HpTextField(hr, { hr = it }, t.heartRate, keyboardType = KeyboardType.Number)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HpTextField(sys, { sys = it }, "${t.bloodPressure} (sys)", modifier = Modifier.weight(1f), keyboardType = KeyboardType.Number)
                HpTextField(dia, { dia = it }, "(dia)", modifier = Modifier.weight(1f), keyboardType = KeyboardType.Number)
            }
            Spacer(Modifier.height(10.dp))
            HpTextField(spo2, { spo2 = it }, t.spo2, keyboardType = KeyboardType.Decimal)
            Spacer(Modifier.height(10.dp))
            HpTextField(weight, { weight = it }, t.weightLabel, keyboardType = KeyboardType.Decimal)
            Spacer(Modifier.height(10.dp))
            HpTextField(glucose, { glucose = it }, t.glucose, keyboardType = KeyboardType.Decimal)
            Spacer(Modifier.height(10.dp))
            HpTextField(temp, { temp = it }, t.temperature, keyboardType = KeyboardType.Decimal)
            Spacer(Modifier.height(10.dp))
            HpTextField(resp, { resp = it }, t.respRate, keyboardType = KeyboardType.Number)
            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Text(error, color = c.alert, style = MaterialTheme.typography.bodySmall)
            }
            val warned = outOfRange.isNotEmpty()
            if (warned) {
                Spacer(Modifier.height(10.dp))
                val names = outOfRange.distinct().joinToString(", ") { vitalFieldLabel(it, t) }
                Text("${t.unusualValueWarn} $names", color = c.warn, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
            HpButton(if (warned) t.saveAnyway else t.save, loading = saving, onClick = {
                onSave(
                    mapOf(
                        "heart_rate" to hr,
                        "systolic_bp" to sys,
                        "diastolic_bp" to dia,
                        "respiratory_rate" to resp,
                        "o2_saturation" to spo2,
                        "weight" to weight,
                        "blood_glucose" to glucose,
                        "temperature" to temp,
                    ),
                    warned,
                )
            })
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(t.cancel, color = c.ink2)
            }
        }
    }
}
