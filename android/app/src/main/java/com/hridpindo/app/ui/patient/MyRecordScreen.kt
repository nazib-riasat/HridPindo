package com.hridpindo.app.ui.patient

import android.app.Application
import androidx.compose.foundation.background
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.ble.ArchiveStore
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.ui.HpButton
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.HpOutlineButton
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Block 3 stage 3.5 — **"show my record" / "delete my record"**.
 *
 * §2.5 and §6.5 treat the on-phone archive as a privacy *asset*: patient-held,
 * in-country, deletable on request. That argument only holds if the patient can
 * actually see what is held and remove it in one action — otherwise it is just
 * data on someone's phone that they were told about once. This screen is the
 * PDPO data-subject right made concrete, not a settings nicety.
 *
 * It states plainly what stays here and what the care team receives, because
 * §6.5 requires the disclosure to live on the artefact rather than in terms
 * nobody reads.
 */
data class MyRecordUi(
    val entries: List<ArchiveStore.Entry> = emptyList(),
    val totalBytes: Long = 0L,
    val loading: Boolean = true,
    val confirming: Boolean = false,
    val deleted: Boolean = false,
)

class MyRecordViewModel(app: Application) : AndroidViewModel(app) {
    private val _s = MutableStateFlow(MyRecordUi())
    val s = _s.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val (entries, bytes) = withContext(Dispatchers.IO) {
                val a = ArchiveStore(getApplication())
                a.entries() to a.totalBytes()
            }
            _s.value = _s.value.copy(entries = entries, totalBytes = bytes, loading = false)
        }
    }

    fun askDelete() { _s.value = _s.value.copy(confirming = true) }
    fun cancelDelete() { _s.value = _s.value.copy(confirming = false) }

    /** One action, everything gone. Deliberately not selective: a data-subject
     *  erasure request is not a per-item negotiation. */
    fun confirmDelete() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ArchiveStore(getApplication()).deleteAll() }
            _s.value = MyRecordUi(loading = false, deleted = true)
        }
    }
}

@Composable
fun MyRecordScreen(onBack: () -> Unit, vm: MyRecordViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors
    val fmt = remember24h()

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        TextButton(onClick = onBack, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Text("‹ ${t.navProfile}", color = c.accent, fontWeight = FontWeight.Bold)
        }
        Text(t.recTitle, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(t.recIntro, color = c.ink2, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(14.dp))

        HpCard {
            Text(
                "${s.entries.size} ${t.recWears} · ${fmtMbRecord(s.totalBytes)} ${t.recStored}",
                color = c.ink, style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(6.dp))
            Text(t.recWhere, color = c.ink3, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(14.dp))

        if (s.deleted) {
            HpCard { Text(t.recDeleted, color = c.good, style = MaterialTheme.typography.bodyMedium) }
            Spacer(Modifier.height(14.dp))
        }

        if (!s.loading && s.entries.isEmpty() && !s.deleted) {
            HpCard { Text(t.recEmpty, color = c.ink3, style = MaterialTheme.typography.bodySmall) }
        }

        s.entries.forEach { e ->
            HpCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(fmt.format(Date(e.startedMs)), color = c.ink, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${durationText(e.endedMs - e.startedMs)} · ${e.beats} ${t.recBeats}",
                            color = c.ink2, style = MaterialTheme.typography.labelSmall,
                        )
                        if (e.events > 0) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "${e.events} ${t.recEvents}",
                                color = c.ink3, style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        // An unreadable entry is a real state (the Keystore key was
                        // invalidated). Saying so beats showing an empty record.
                        if (!e.readable) {
                            Spacer(Modifier.height(4.dp))
                            Text(t.recUnreadable, color = c.warn, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Text(fmtMbRecord(e.bytes), color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Spacer(Modifier.height(8.dp))
        if (s.entries.isNotEmpty()) {
            HpOutlineButton(t.recDelete, onClick = { vm.askDelete() })
        }
        Spacer(Modifier.height(24.dp))
    }

    // Deliberately a confirm step, not a one-tap wipe with an undo: erasure here
    // is genuinely irreversible on this device, and the copy the doctor already
    // holds is a different thing the patient should be told about explicitly.
    if (s.confirming) {
        Dialog(onDismissRequest = { vm.cancelDelete() }) {
            HpCard {
                Text(t.recDeleteConfirm, color = c.ink, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(t.recDeleteBody, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(14.dp))
                HpButton(t.recDelete, onClick = { vm.confirmDelete() }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                HpOutlineButton(t.recCancel, onClick = { vm.cancelDelete() }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun remember24h(): SimpleDateFormat =
    androidx.compose.runtime.remember { SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()) }

private fun durationText(ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(0)
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

/** Decimal MB, consistent with every other size in Block 3. */
private fun fmtMbRecord(bytes: Long): String =
    if (bytes < 1_000_000L) "${bytes / 1000} KB" else "${bytes / 1_000_000L} MB"
