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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hridpindo.app.data.Medication
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.EmptyCard
import com.hridpindo.app.ui.ErrorBox
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.IconChip
import com.hridpindo.app.ui.InfoCenter
import com.hridpindo.app.ui.theme.HpTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MedState(
    val loading: Boolean = true,
    val error: String? = null,
    val items: List<Medication> = emptyList(),
    val busyId: Int? = null,
)

class MedicationViewModel : ViewModel() {
    private val _s = MutableStateFlow(MedState())
    val s = _s.asStateFlow()

    init { load() }

    fun load() {
        _s.value = _s.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                _s.value = _s.value.copy(loading = false, items = PatientRepo.medications())
            } catch (e: Exception) {
                _s.value = _s.value.copy(loading = false, error = e.message ?: "Failed to load.")
            }
        }
    }

    fun act(med: Medication, status: String) {
        val id = med.id ?: return
        _s.value = _s.value.copy(busyId = id)
        viewModelScope.launch {
            try {
                PatientRepo.logMedication(id, status)
            } catch (_: Exception) {
                // medication_logs is open; ignore transient failures for Phase 1
            } finally {
                _s.value = _s.value.copy(busyId = null)
            }
        }
    }
}

@Composable
fun MedicationScreen(vm: MedicationViewModel = viewModel()) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors

    Column(Modifier.fillMaxSize().background(c.bg).padding(20.dp)) {
        Text(t.navMedication, style = MaterialTheme.typography.headlineSmall, color = c.ink)
        Spacer(Modifier.height(16.dp))

        when {
            s.loading -> InfoCenter(t.loading)
            s.error != null -> ErrorBox(s.error!!, t.retry, vm::load)
            s.items.isEmpty() -> EmptyCard(t.noMedications)
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(s.items) { med -> MedCard(med, t, busy = s.busyId == med.id, onAct = { vm.act(med, it) }) }
            }
        }
    }
}

@Composable
private fun MedCard(med: Medication, t: Strings, busy: Boolean, onAct: (String) -> Unit) {
    val c = HpTheme.colors
    HpCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(Icons.Outlined.Medication, c.accentSoft, c.accentInk)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(med.name ?: "—", style = MaterialTheme.typography.titleMedium, color = c.ink)
                val sub = listOfNotNull(med.dosage, med.frequency, med.time_of_day).joinToString("  ·  ")
                if (sub.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(sub, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(t.taken, c.goodSoft, c.good, enabled = !busy) { onAct("taken") }
            PillButton(t.skip, c.sunk, c.ink3, enabled = !busy) { onAct("skipped") }
        }
    }
}

@Composable
private fun PillButton(
    text: String,
    bg: androidx.compose.ui.graphics.Color,
    fg: androidx.compose.ui.graphics.Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text,
        color = fg,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(bg)
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 18.dp, vertical = 9.dp),
    )
}
