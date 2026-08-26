package com.hridpindo.app.ui.patient

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.hridpindo.app.data.SettingsStore
import com.hridpindo.app.data.Supa
import com.hridpindo.app.i18n.LocalStrings
import com.hridpindo.app.i18n.Strings
import com.hridpindo.app.ui.HpAvatar
import com.hridpindo.app.ui.HpBadge
import com.hridpindo.app.ui.HpCard
import com.hridpindo.app.ui.InfoCenter
import com.hridpindo.app.ui.SectionTitle
import com.hridpindo.app.ui.theme.HpSkins
import com.hridpindo.app.ui.theme.HpTheme
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ProfileState(
    val loading: Boolean = true,
    val name: String? = null,
    val email: String? = null,
    val age: Int? = null,
    val gender: String? = null,
    val diagnosis: String? = null,
    val cardiacEvent: String? = null,
    val risk: String? = null,
    val restingHr: Int? = null,
    val peakHr: Int? = null,
    val studyMode: Boolean = false,
    val skin: String = HpSkins.QUIET,
)

class ProfileViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val _s = MutableStateFlow(ProfileState())
    val s = _s.asStateFlow()

    init {
        load()
        viewModelScope.launch {
            store.studyModeFlow.collect { sm -> _s.value = _s.value.copy(studyMode = sm) }
        }
        viewModelScope.launch {
            store.skinFlow.collect { sk -> _s.value = _s.value.copy(skin = sk) }
        }
    }

    fun setSkin(skin: String) {
        viewModelScope.launch { store.setSkin(skin) }
    }

    fun load() {
        viewModelScope.launch {
            try {
                val me = PatientRepo.me()
                val p = PatientRepo.patient()
                _s.value = _s.value.copy(
                    loading = false,
                    name = me?.full_name,
                    email = me?.email,
                    age = p?.age,
                    gender = p?.gender,
                    diagnosis = p?.diagnosis,
                    cardiacEvent = p?.cardiac_event,
                    risk = p?.current_risk,
                    restingHr = p?.resting_hr,
                    peakHr = p?.peak_hr,
                )
            } catch (e: Exception) {
                _s.value = _s.value.copy(loading = false)
            }
        }
    }

    fun setStudyMode(on: Boolean) {
        viewModelScope.launch { store.setStudyMode(on) }
    }

    fun signOut() {
        viewModelScope.launch {
            PatientRepo.clear()
            Supa.client.auth.signOut()
        }
    }
}

@Composable
fun ProfileScreen(
    onOpenValidation: () -> Unit = {},
    onOpenStudyCapture: () -> Unit = {},
    onOpenMyRecord: () -> Unit = {},
    vm: ProfileViewModel = viewModel(),
) {
    val s by vm.s.collectAsStateWithLifecycle()
    val t = LocalStrings.current
    val c = HpTheme.colors

    Column(Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(t.navProfile, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = c.ink)
        Spacer(Modifier.height(16.dp))

        if (s.loading) {
            InfoCenter(t.loading)
            return@Column
        }

        HpCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HpAvatar(s.name, size = 54.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.name ?: "—", style = MaterialTheme.typography.titleMedium, color = c.ink)
                    s.email?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(it, color = c.ink2, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            HpBadge(riskLabel(s.risk, t), riskSoft(s.risk), riskColor(s.risk))
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(t.appearance)
        Spacer(Modifier.height(8.dp))
        HpCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.appearance, color = c.ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                // The web SkinSwitcher: one colored dot per palette, ring on the active one.
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HpSkins.all.forEach { skin ->
                        val active = s.skin == skin
                        Box(
                            Modifier.size(26.dp)
                                .clip(CircleShape)
                                .then(
                                    if (active) Modifier.border(2.5.dp, c.accent, CircleShape)
                                    else Modifier.border(1.dp, c.border, CircleShape),
                                )
                                .padding(4.dp)
                                .clip(CircleShape)
                                .background(HpSkins.dot(skin))
                                .clickable { vm.setSkin(skin) },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(t.account)
        Spacer(Modifier.height(8.dp))
        HpCard {
            InfoRow(t.ageLabel, s.age?.toString() ?: "—")
            InfoRow(t.genderLabel, s.gender ?: "—")
            InfoRow(t.diagnosis, s.diagnosis ?: "—")
            InfoRow(t.cardiacEvent, s.cardiacEvent ?: "—")
            InfoRow(t.restingHr, s.restingHr?.let { "$it bpm" } ?: "—")
            InfoRow(t.peakHr, s.peakHr?.let { "$it bpm" } ?: "—")
        }

        Spacer(Modifier.height(18.dp))
        SectionTitle(t.studyMode)
        Spacer(Modifier.height(8.dp))
        HpCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.studyMode, color = c.ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(t.studyModeDesc, color = c.ink3, style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = s.studyMode,
                    onCheckedChange = vm::setStudyMode,
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = c.accent,
                        checkedThumbColor = c.onAccent,
                    ),
                )
            }
            if (s.studyMode) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onOpenMyRecord) {
                    Text(t.recTitle, color = HpTheme.colors.accent)
                }
                TextButton(onClick = onOpenValidation) {
                    Text("${t.openValidation} ›", color = c.accent, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onOpenStudyCapture) {
                    Text("${t.researchSessionEntry} ›", color = c.accent, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(22.dp))
        Button(
            onClick = vm::signOut,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.alertSoft, contentColor = c.alert),
        ) {
            Text(t.signOut, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val c = HpTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = c.ink2, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = c.ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

private fun riskLabel(risk: String?, t: Strings) = when (risk?.lowercase()) {
    "high" -> t.riskHigh
    "moderate" -> t.riskModerate
    "low" -> t.riskLow
    else -> t.riskUnknown
}

@Composable
private fun riskColor(risk: String?) = when (risk?.lowercase()) {
    "high" -> HpTheme.colors.alert
    "moderate" -> HpTheme.colors.warn
    "low" -> HpTheme.colors.good
    else -> HpTheme.colors.ink3
}

@Composable
private fun riskSoft(risk: String?) = when (risk?.lowercase()) {
    "high" -> HpTheme.colors.alertSoft
    "moderate" -> HpTheme.colors.warnSoft
    "low" -> HpTheme.colors.goodSoft
    else -> HpTheme.colors.sunk
}
