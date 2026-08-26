package com.hridpindo.app.ui.patient

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.AgreementStats
import com.hridpindo.app.data.PairSample
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.SettingsStore
import com.hridpindo.app.data.TestResultRow
import com.hridpindo.app.data.ValidationDefaults
import com.hridpindo.app.data.ValidationStats
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.EmptyCard
import com.hridpindo.app.ui.ErrorBox
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpTextField
import com.hridpindo.app.ui.InfoCenter
import com.hridpindo.app.ui.theme.HpColors
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Validation harness results (study-mode only; plan §3.5.5). Groups the gold-paired
 * rows of test_results by (test_type, method, unit), computes the agreement statistics
 * in pure Kotlin ([ValidationStats]) and benchmarks them against the CONFIGURABLE MCID
 * (cited defaults, editable, pending clinician sign-off — rule #1). The CSV export is
 * the cohort dataset for the capstone analysis (per-pair rows incl. subject + device).
 */
data class ValidationGroup(
    val testType: String,
    val method: String?,
    val unit: String,
    val nPairs: Int,
    val stats: AgreementStats?,   // null when < MIN_PAIRS
)

data class ValidationUi(
    val loading: Boolean = true,
    val error: String? = null,
    val groups: List<ValidationGroup> = emptyList(),
    val totalResults: Int = 0,
    val mcids: Map<String, Double?> = emptyMap(),
    val mcidEdits: Map<String, String> = emptyMap(),
)

class ValidationViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val _s = MutableStateFlow(ValidationUi())
    val s = _s.asStateFlow()
    private var rows: List<TestResultRow> = emptyList()

    init {
        viewModelScope.launch {
            store.mcidsFlow.collect { m -> _s.value = _s.value.copy(mcids = m) }
        }
        load()
    }

    fun load() {
        _s.value = _s.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                rows = PatientRepo.myTestResults()
                val groups = rows
                    .filter { it.gold_value != null }
                    .groupBy { Triple(it.test_type, it.method, it.unit) }
                    .map { (key, list) ->
                        val pairs = list.map {
                            PairSample(it.primary_value, it.gold_value!!, it.patient_id ?: 0)
                        }
                        ValidationGroup(
                            testType = key.first, method = key.second, unit = key.third,
                            nPairs = pairs.size, stats = ValidationStats.compute(pairs),
                        )
                    }
                    .sortedWith(compareBy({ it.testType }, { it.method ?: "" }))
                _s.value = _s.value.copy(loading = false, groups = groups, totalResults = rows.size)
            } catch (e: Exception) {
                _s.value = _s.value.copy(loading = false, error = e.message ?: "Failed to load.")
            }
        }
    }

    fun onMcidEdit(testType: String, text: String) {
        val filtered = text.filter { it.isDigit() || it == '.' }.take(6)
        _s.value = _s.value.copy(mcidEdits = _s.value.mcidEdits + (testType to filtered))
    }

    /** Persist the edited MCID (blank = restore the cited default). */
    fun commitMcid(testType: String) {
        val text = _s.value.mcidEdits[testType] ?: return
        viewModelScope.launch {
            store.setMcid(testType, text.trim().toDoubleOrNull())
            _s.value = _s.value.copy(mcidEdits = _s.value.mcidEdits - testType)
        }
    }

    /** Full dataset (gold-paired AND plain rows) — the capstone analysis file. */
    fun buildCsv(): String {
        val sb = StringBuilder()
        sb.append("test_type,method,unit,primary_value,gold_value,gold_method,subject_id,device_model,app_version,recorded_at,secondary\n")
        for (r in rows) {
            sb.append(csv(r.test_type)).append(',')
                .append(csv(r.method)).append(',')
                .append(csv(r.unit)).append(',')
                .append(r.primary_value).append(',')
                .append(r.gold_value ?: "").append(',')
                .append(csv(r.gold_method)).append(',')
                .append(r.patient_id ?: "").append(',')
                .append(csv(r.device_model)).append(',')
                .append(csv(r.app_version)).append(',')
                .append(csv(r.recorded_at)).append(',')
                .append(csv(r.secondary?.toString())).append('\n')
        }
        return sb.toString()
    }

    private fun csv(v: String?): String {
        if (v == null) return ""
        return if (v.any { it == ',' || it == '"' || it == '\n' }) {
            "\"" + v.replace("\"", "\"\"") + "\""
        } else {
            v
        }
    }
}

@Composable
fun ValidationScreen(onBack: () -> Unit, vm: ValidationViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    val context = LocalContext.current

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        TextButton(onClick = onBack) {
            Text("‹ ${t.navProfile}", color = c.accent, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Text(t.validationTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.validationIntro, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        Text(t.mcidPendingNote, color = c.warn, style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(16.dp))

        when {
            s.loading -> InfoCenter(t.loading)
            s.error != null -> ErrorBox(s.error!!, t.retry, vm::load)
            s.groups.isEmpty() -> EmptyCard(t.noPairsYet)
            else -> {
                for (g in s.groups) {
                    GroupCard(
                        t, c, g,
                        mcid = s.mcids[g.testType],
                        editText = s.mcidEdits[g.testType],
                        onEdit = { vm.onMcidEdit(g.testType, it) },
                        onCommit = { vm.commitMcid(g.testType) },
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "${s.totalResults} ${t.resultsSavedLabel}",
            color = c.ink3, style = MaterialTheme.typography.labelMedium,
        )
        Spacer(Modifier.height(12.dp))
        if (s.totalResults > 0) {
            HpButton(t.exportCsv, onClick = {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "HridPindo validation export")
                    putExtra(Intent.EXTRA_TEXT, vm.buildCsv())
                }
                context.startActivity(Intent.createChooser(intent, t.exportCsv))
            })
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun GroupCard(
    t: Strings, c: HpColors, g: ValidationGroup,
    mcid: Double?, editText: String?,
    onEdit: (String) -> Unit, onCommit: () -> Unit,
) {
    HpCard {
        Text(
            "${testLabel(g.testType, t)} · ${methodLabel(g.method, t)}",
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = c.ink,
        )
        Spacer(Modifier.height(2.dp))
        val st = g.stats
        Text(
            if (st != null) "${st.nPairs} ${t.pairsLabel} · ${st.nSubjects} ${t.subjectsLabel} · ${g.unit}"
            else "${g.nPairs} ${t.pairsLabel} · ${g.unit}",
            color = c.ink3, style = MaterialTheme.typography.labelMedium,
        )
        Spacer(Modifier.height(10.dp))

        if (st == null) {
            Text(t.notEnoughPairs, color = c.ink3, style = MaterialTheme.typography.bodySmall)
            return@HpCard
        }

        StatRow(t.biasLabel, "${fmt2(st.bias)} ${g.unit}", c)
        StatRow(t.loaLabel, "${fmt2(st.loaLow)} … ${fmt2(st.loaHigh)} ${g.unit}", c)
        StatRow(t.iccLabel, st.icc?.let { fmt3(it) } ?: "—", c)
        StatRow(t.maeLabel, "${fmt2(st.mae)} ${g.unit}", c)
        StatRow(t.rmseLabel, "${fmt2(st.rmse)} ${g.unit}", c)
        StatRow(t.mapeLabel, st.mape?.let { "${fmt2(it)} %" } ?: "—", c)

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            HpTextField(
                value = editText ?: (mcid?.let { trimMcid(it) } ?: ""),
                onValueChange = onEdit,
                label = "${t.mcidLabel} (${g.unit})",
                modifier = Modifier.width(170.dp),
                keyboardType = KeyboardType.Number,
            )
            Spacer(Modifier.width(8.dp))
            if (editText != null) {
                TextButton(onClick = onCommit) { Text(t.save, color = c.accent, fontWeight = FontWeight.Bold) }
            }
        }
        ValidationDefaults.mcidCitation[g.testType]?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, color = c.ink3, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(8.dp))
        when (ValidationStats.fitForTrackingChange(st, mcid)) {
            true -> Text(t.verdictFit, color = c.good, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
            false -> Text(t.verdictNotFit, color = c.warn, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
            null -> Text(t.verdictNoMcid, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StatRow(label: String, value: String, c: HpColors) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        Text(value, color = c.ink, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

private fun testLabel(testType: String, t: Strings): String = when (testType) {
    ValidationDefaults.TEST_RESTING_HR -> t.measureHr
    ValidationDefaults.TEST_6MWT -> t.sixMinWalk
    ValidationDefaults.TEST_2MWT -> t.twoMinWalk
    ValidationDefaults.TEST_STS5 -> t.stsTitle
    ValidationDefaults.TEST_TUG -> t.tugTitle
    ValidationDefaults.TEST_GAIT -> t.gaitTitle
    else -> testType
}

private fun methodLabel(method: String?, t: Strings): String = when (method) {
    ValidationDefaults.METHOD_CAMERA_PPG -> t.measureWithCamera
    ValidationDefaults.METHOD_STEPS -> t.stepsLabel
    ValidationDefaults.METHOD_POSE -> t.methodCamera
    ValidationDefaults.METHOD_MOTION -> t.methodMotion
    ValidationDefaults.METHOD_MANUAL -> t.methodManual
    else -> method ?: "—"
}

private fun fmt2(x: Double): String = "%.2f".format(x)
private fun fmt3(x: Double): String = "%.3f".format(x)
private fun trimMcid(x: Double): String = if (x % 1.0 == 0.0) x.toLong().toString() else x.toString()
