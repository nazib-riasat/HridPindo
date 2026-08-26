package com.hridpindo.app.ui.patient

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hridpindo.app.data.BroadcastAlert
import com.hridpindo.app.data.ConsultationRow
import com.hridpindo.app.data.AssignedTest
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.Supa
import com.hridpindo.app.data.Vital
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class DashboardState(
    val loading: Boolean = true,
    val error: String? = null,
    val name: String? = null,
    val risk: String? = null,
    val latest: Vital? = null,
    val nextConsultation: ConsultationRow? = null,
    val broadcasts: List<BroadcastAlert> = emptyList(),
    /** Count only, never the findings themselves — see
     *  PatientRepo.unreviewedRhythmFindings for why the patient surface
     *  escalates without explaining. */
    val rhythmToReview: Int = 0,
    /** Tests the doctor assigned that have no result yet. Surfaced on the
     *  dashboard so a prescription that nobody was notified about still has
     *  somewhere to be seen. */
    val dueTests: List<AssignedTest> = emptyList(),
)

class DashboardViewModel : ViewModel() {
    private val _s = MutableStateFlow(DashboardState())
    val s: StateFlow<DashboardState> = _s.asStateFlow()

    private var broadcastChannel: RealtimeChannel? = null

    init {
        load()
        subscribeBroadcasts()
    }

    fun load() {
        _s.value = _s.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val me = PatientRepo.me()
                val patient = PatientRepo.patient()
                val latest = PatientRepo.latestVitals(1).firstOrNull()
                val next = PatientRepo.nextConsultation()
                val msgs = PatientRepo.broadcasts()
                val rhythm = PatientRepo.unreviewedRhythmFindings()
                val due = PatientRepo.outstandingTests()
                _s.value = DashboardState(
                    loading = false,
                    name = me?.full_name,
                    risk = patient?.current_risk,
                    latest = latest,
                    nextConsultation = next,
                    broadcasts = msgs,
                    rhythmToReview = rhythm,
                    dueTests = due,
                )
            } catch (e: Exception) {
                _s.value = _s.value.copy(loading = false, error = e.message ?: "Failed to load.")
            }
        }
    }

    /** Refresh just the doctor messages — called on tab re-entry + realtime events. */
    fun loadBroadcasts() {
        viewModelScope.launch {
            try {
                _s.value = _s.value.copy(broadcasts = PatientRepo.broadcasts())
            } catch (_: Exception) { /* keep what we have */ }
        }
    }

    fun markRead(alertId: Int) {
        viewModelScope.launch {
            try {
                PatientRepo.markBroadcastRead(alertId)
                _s.value = _s.value.copy(
                    broadcasts = _s.value.broadcasts.map {
                        if (it.id == alertId) it.copy(acknowledged = true) else it
                    },
                )
            } catch (_: Exception) { /* no-op */ }
        }
    }

    // Live delivery: subscribe to INSERTs on alerts for this patient (RLS limits
    // delivery to their own broadcasts). Best-effort — load-on-open still works
    // if Realtime is unavailable. True background push (app closed) needs FCM.
    private fun subscribeBroadcasts() {
        viewModelScope.launch {
            try {
                val pid = PatientRepo.appUserId() ?: return@launch
                val ch = Supa.client.channel("broadcasts-patient-$pid")
                broadcastChannel = ch
                ch.postgresChangeFlow<PostgresAction.Insert>("public") {
                    table = "alerts"
                    filter("patient_id", FilterOperator.EQ, pid)
                }.onEach { loadBroadcasts() }.launchIn(viewModelScope)
                ch.subscribe()
            } catch (_: Exception) { /* realtime optional */ }
        }
    }

    override fun onCleared() {
        super.onCleared()
        val ch = broadcastChannel ?: return
        broadcastChannel = null
        // viewModelScope is cancelled here, so unsubscribe on an independent scope.
        CoroutineScope(Dispatchers.IO).launch {
            try { ch.unsubscribe() } catch (_: Exception) {}
        }
    }
}

data class VitalsState(
    val loading: Boolean = true,
    val error: String? = null,
    val vitals: List<Vital> = emptyList(),
    val showLog: Boolean = false,
    val saving: Boolean = false,
    // Field keys whose entered value fell outside the plausible (typo-catching)
    // band — the dialog warns and the next tap force-saves (IMPROVEMENTS C3).
    val outOfRange: List<String> = emptyList(),
)

/**
 * Plausible data-entry bands (NOT clinical cut-offs — generous, just catching
 * typos like SpO₂ "9.8" or HR "720" that would otherwise fire a false emergency
 * alert or pollute trends). Ranges flagged for clinician review per rule #1.
 */
private val VITAL_SOFT_BOUNDS = mapOf(
    "heart_rate" to (30.0..220.0),
    "systolic_bp" to (60.0..260.0),
    "diastolic_bp" to (30.0..160.0),
    "respiratory_rate" to (5.0..60.0),
    "o2_saturation" to (50.0..100.0),
    "weight" to (20.0..300.0),
    "blood_glucose" to (20.0..600.0),
    "temperature" to (30.0..45.0),
)

class VitalsViewModel : ViewModel() {
    private val _s = MutableStateFlow(VitalsState())
    val s: StateFlow<VitalsState> = _s.asStateFlow()

    init { load() }

    fun load() {
        _s.value = _s.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val list = PatientRepo.latestVitals(50)
                _s.value = _s.value.copy(loading = false, vitals = list)
            } catch (e: Exception) {
                _s.value = _s.value.copy(loading = false, error = e.message ?: "Failed to load.")
            }
        }
    }

    fun openLog() { _s.value = _s.value.copy(showLog = true, error = null, outOfRange = emptyList()) }
    fun closeLog() { _s.value = _s.value.copy(showLog = false, outOfRange = emptyList()) }

    /** fields: column -> raw text from the form. Only numeric, non-blank fields are sent.
     *  [force] = the patient confirmed an out-of-range value (second tap). */
    fun save(fields: Map<String, String>, force: Boolean = false) {
        viewModelScope.launch {
            val id = PatientRepo.appUserId()
            if (id == null) {
                _s.value = _s.value.copy(error = "Not signed in."); return@launch
            }
            val ints = listOf("heart_rate", "systolic_bp", "diastolic_bp", "respiratory_rate")
            val doubles = listOf("o2_saturation", "weight", "blood_glucose", "temperature")
            val obj = buildJsonObject {
                put("patient_id", id)
                put("device_source", "manual")
                ints.forEach { k -> fields[k]?.trim()?.toIntOrNull()?.let { put(k, it) } }
                doubles.forEach { k -> fields[k]?.trim()?.toDoubleOrNull()?.let { put(k, it) } }
            }
            // Need at least one measurement besides patient_id/device_source.
            if (obj.size <= 2) {
                _s.value = _s.value.copy(error = "Enter at least one reading."); return@launch
            }
            // Soft plausibility check (unless the patient already confirmed).
            if (!force) {
                val flagged = VITAL_SOFT_BOUNDS.keys.filter { k ->
                    val v = fields[k]?.trim()?.toDoubleOrNull()
                    v != null && v !in VITAL_SOFT_BOUNDS.getValue(k)
                }
                if (flagged.isNotEmpty()) {
                    _s.value = _s.value.copy(outOfRange = flagged, error = null); return@launch
                }
            }
            _s.value = _s.value.copy(saving = true, error = null)
            try {
                PatientRepo.logVital(obj)
                _s.value = _s.value.copy(saving = false, showLog = false, outOfRange = emptyList())
                load()
            } catch (e: Exception) {
                _s.value = _s.value.copy(saving = false, error = e.message ?: "Save failed.")
            }
        }
    }
}
