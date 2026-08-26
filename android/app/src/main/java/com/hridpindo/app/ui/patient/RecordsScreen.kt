package com.hridpindo.app.ui.patient

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.ApplyResult
import com.hridpindo.app.data.MedicalRecord
import com.hridpindo.app.data.ParsedDoc
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.RecordParsing
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.EmptyCard
import com.hridpindo.app.ui.ErrorBox
import com.hridpindo.app.ui.HpBadge
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.IconChip
import com.hridpindo.app.ui.InfoCenter
import com.hridpindo.app.ui.fmtNum
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Parse-detail sheet state (mirrors the web ParsedRecordModal). */
data class ParseUi(
    val rec: MedicalRecord,
    val loading: Boolean = false,
    val error: String? = null,
    val parsed: ParsedDoc? = null,
    val selected: Set<String> = emptySet(), // vitals columns checked
    val applying: Boolean = false,
    val applyResult: ApplyResult? = null,
    val applyError: String? = null,
    val approved: Boolean = false,
    val approvedRole: String? = null,
)

data class RecordsState(
    val loading: Boolean = true,
    val error: String? = null,
    val items: List<MedicalRecord> = emptyList(),
    val uploading: Boolean = false,
    val uploadError: String? = null,
    val parse: ParseUi? = null,
)

class RecordsViewModel(app: Application) : AndroidViewModel(app) {
    private val _s = MutableStateFlow(RecordsState())
    val s = _s.asStateFlow()

    init { load() }

    fun load() {
        _s.value = _s.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                _s.value = _s.value.copy(loading = false, items = PatientRepo.medicalRecords())
            } catch (e: Exception) {
                _s.value = _s.value.copy(loading = false, error = e.message ?: "Failed to load.")
            }
        }
    }

    /** Reads the picked document and uploads it (same bucket/path scheme as the web). */
    fun upload(uri: Uri, failedLabel: String) {
        if (_s.value.uploading) return
        _s.value = _s.value.copy(uploading = true, uploadError = null)
        viewModelScope.launch {
            try {
                val resolver = getApplication<Application>().contentResolver
                val name = resolver.query(uri, null, null, null, null)?.use { cur ->
                    val idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cur.moveToFirst()) cur.getString(idx) else null
                } ?: "document"
                val mime = resolver.getType(uri)
                val bytes = withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: throw IllegalStateException(failedLabel)
                if (bytes.size > 10 * 1024 * 1024) throw IllegalStateException("> 10 MB")
                PatientRepo.uploadMedicalRecord(name, mime, bytes)
                _s.value = _s.value.copy(uploading = false)
                load()
            } catch (e: Exception) {
                _s.value = _s.value.copy(
                    uploading = false,
                    uploadError = e.message?.takeIf { it.isNotBlank() } ?: failedLabel,
                )
            }
        }
    }

    // ── AI parse → approve → apply ────────────────────────────────────────────
    private fun updateParse(f: (ParseUi) -> ParseUi) {
        val p = _s.value.parse ?: return
        _s.value = _s.value.copy(parse = f(p))
    }

    fun openParse(rec: MedicalRecord) {
        _s.value = _s.value.copy(parse = ParseUi(rec = rec, approved = rec.parse_approved == true))
        val cached = rec.parsed_data
        if (rec.ai_parsed == true && cached != null) {
            val doc = runCatching { PatientRepo.decodeParsed(cached) }.getOrNull()
            if (doc != null) updateParse { it.copy(parsed = doc, selected = RecordParsing.detectedVitalCols(doc)) }
            else runParse(rec)
        } else {
            runParse(rec)
        }
    }

    fun runParse(rec: MedicalRecord) {
        updateParse { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val path = RecordParsing.recordPath(rec.file_url ?: throw IllegalStateException("No file path."))
                val raw = PatientRepo.parseDocument(path)
                val doc = PatientRepo.decodeParsed(raw)
                rec.id?.let { runCatching { PatientRepo.saveParsedRecord(it, raw, RecordParsing.mapRecordType(doc.document_type)) } }
                updateParse { it.copy(loading = false, parsed = doc, selected = RecordParsing.detectedVitalCols(doc)) }
                load()
            } catch (e: Exception) {
                updateParse { it.copy(loading = false, error = e.message ?: "Parse failed.") }
            }
        }
    }

    fun toggleVital(col: String) = updateParse {
        it.copy(selected = if (col in it.selected) it.selected - col else it.selected + col)
    }

    fun approveApply() {
        val p = _s.value.parse ?: return
        val doc = p.parsed ?: return
        val id = p.rec.id ?: return
        updateParse { it.copy(applying = true, applyError = null, applyResult = null) }
        viewModelScope.launch {
            try {
                val vitals = RecordParsing.buildVitalsJson(doc, p.selected)
                val labs = RecordParsing.buildLabsJson(doc)
                val res = PatientRepo.applyParsedRecord(id, vitals, labs)
                updateParse { it.copy(applying = false, applyResult = res, approved = true, approvedRole = res.approved_role) }
                load()
            } catch (e: Exception) {
                updateParse { it.copy(applying = false, applyError = e.message ?: "Apply failed.") }
            }
        }
    }

    fun closeParse() { _s.value = _s.value.copy(parse = null) }
}

@Composable
fun RecordsScreen(vm: RecordsViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.upload(uri, t.uploadFailed)
    }

    Column(Modifier.fillMaxSize().background(c.bg).padding(20.dp)) {
        Text(t.navRecords, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(14.dp))
        HpButton(
            if (s.uploading) t.uploadingLabel else t.uploadDoc,
            loading = s.uploading,
            onClick = { picker.launch(arrayOf("image/*", "application/pdf")) },
        )
        if (s.uploadError != null) {
            Spacer(Modifier.height(8.dp))
            Text(s.uploadError!!, color = c.alert, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(16.dp))

        when {
            s.loading -> InfoCenter(t.loading)
            s.error != null -> ErrorBox(s.error!!, t.retry, vm::load)
            s.items.isEmpty() -> EmptyCard(t.noRecords)
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(s.items) { r -> RecordCard(r, t) { vm.openParse(r) } }
            }
        }
    }

    s.parse?.let { p ->
        ParseDialog(p, t, onToggle = vm::toggleVital, onApprove = vm::approveApply, onClose = vm::closeParse)
    }
}

@Composable
private fun RecordCard(r: MedicalRecord, t: Strings, onOpen: () -> Unit) {
    val c = HpTheme.colors
    val approved = r.parse_approved == true
    val parsed = r.ai_parsed == true
    HpCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(Icons.Outlined.Description, c.accentSoft, c.accentInk)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(r.file_name ?: "—", style = MaterialTheme.typography.titleSmall, color = c.ink, maxLines = 1)
                val meta = buildList {
                    r.record_type?.let { add(it) }
                    r.uploaded_at?.let { add(it.take(10)) }
                }
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(meta.joinToString("  ·  "), color = c.ink2, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.width(10.dp))
            HpBadge(
                if (approved) t.approvedTag else if (parsed) t.parsed else t.notParsed,
                if (approved || parsed) c.goodSoft else c.sunk,
                if (approved || parsed) c.good else c.ink3,
            )
        }
        Spacer(Modifier.height(12.dp))
        HpButton(if (parsed) t.viewAiData else t.parseWithAi, onClick = onOpen)
    }
}

@Composable
private fun ParseDialog(
    p: ParseUi,
    t: Strings,
    onToggle: (String) -> Unit,
    onApprove: () -> Unit,
    onClose: () -> Unit,
) {
    val c = HpTheme.colors
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(20.dp)).background(c.bg).padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    p.rec.file_name ?: "Document",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = c.ink,
                    maxLines = 2,
                )
                TextButton(onClick = onClose) { Text(t.closeLabel, color = c.accentInk, fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                when {
                    p.loading -> InfoCenter(t.ocrReading)
                    p.error != null -> Text(p.error, color = c.alert, style = MaterialTheme.typography.bodyMedium)
                    p.parsed != null -> ParseBody(p, t, onToggle)
                }
            }
            if (p.parsed != null && !p.loading) {
                Spacer(Modifier.height(12.dp))
                ApproveFooter(p, t, onApprove)
            }
        }
    }
}

@Composable
private fun ParseBody(p: ParseUi, t: Strings, onToggle: (String) -> Unit) {
    val c = HpTheme.colors
    val doc = p.parsed ?: return
    val subtitle = listOfNotNull(doc.document_type, doc.report_date).joinToString("  ·  ")
    if (subtitle.isNotEmpty()) {
        Text(subtitle, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
    }

    // Vitals (checkboxes — these get applied)
    Section(t.ocrVitalsDetected) {
        val v = doc.vitals
        val rows = RecordParsing.VITAL_FIELDS.mapNotNull { f -> (v?.let { f.get(it) })?.let { f to it } }
        if (rows.isEmpty()) {
            Text(t.ocrNoVitals, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        } else {
            rows.forEach { (f, value) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = f.col in p.selected, onCheckedChange = { onToggle(f.col) })
                    Spacer(Modifier.width(4.dp))
                    Text("${f.label}: ${fmtNum(value)} ${f.unit}", color = c.ink, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    if (doc.lab_values.isNotEmpty()) {
        Section(t.ocrLabValues) {
            doc.lab_values.forEach { l ->
                val flag = l.flag?.takeIf { it != "normal" }?.let { " ($it)" } ?: ""
                Text(
                    "${l.name ?: "—"}: ${RecordParsing.valueText(l.value) ?: "—"}${l.unit?.let { " $it" } ?: ""}$flag",
                    color = c.ink, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    if (doc.medications.isNotEmpty()) {
        Section(t.ocrMedications) {
            doc.medications.forEach { m ->
                val line = listOfNotNull(m.name, m.dosage, m.frequency, m.duration).joinToString(" · ")
                Text(line, color = c.ink, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(4.dp))
            Text(t.medsReviewNote, color = c.ink3, style = MaterialTheme.typography.bodySmall)
        }
    }

    doc.diagnosis?.let { TextSection(t.ocrDiagnosis, it) }
    doc.findings?.let { TextSection(t.ocrFindings, it) }
    doc.recommendations?.let { TextSection(t.ocrRecommendations, it) }
}

@Composable
private fun ApproveFooter(p: ParseUi, t: Strings, onApprove: () -> Unit) {
    val c = HpTheme.colors
    val msg = when {
        p.applyError != null -> p.applyError
        p.applyResult != null -> {
            val r = p.applyResult
            when {
                r.vitals_written && r.labs_written -> t.addedVitalsLabs
                r.vitals_written -> t.addedVitals
                r.labs_written -> t.addedLabs
                else -> t.approvedNoData
            }
        }
        else -> null
    }
    if (p.approved) {
        HpBadge(
            if (p.approvedRole == "doctor") t.approvedByDoctor else t.approvedByPatient,
            c.goodSoft, c.good,
        )
    } else {
        Text(t.approveHint, color = c.ink3, style = MaterialTheme.typography.bodySmall)
    }
    Spacer(Modifier.height(8.dp))
    HpButton(
        if (p.approved) t.approveAgain else t.approveApply,
        loading = p.applying,
        onClick = onApprove,
    )
    msg?.let {
        Spacer(Modifier.height(6.dp))
        Text(it, color = if (p.applyError != null) c.alert else c.ink2, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val c = HpTheme.colors
    Spacer(Modifier.height(4.dp))
    Text(title.uppercase(), color = c.ink3, style = MaterialTheme.typography.labelMedium)
    Spacer(Modifier.height(6.dp))
    content()
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun TextSection(title: String, body: String) {
    Section(title) {
        Text(body, color = HpTheme.colors.ink, style = MaterialTheme.typography.bodyMedium)
    }
}
