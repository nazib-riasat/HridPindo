package com.hridpindo.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("hridpindo_settings")

/**
 * Persists user preferences (theme/language), the per-user **calibrated step length**
 * (Phase 1.5 walk tests), the **camera/pose movement-test consent** flag (§4.6:
 * opt-in, default-off), and the validation-harness settings: the **study-mode**
 * toggle (default-off; reveals the gold-standard entry fields + validation screen)
 * and per-test **MCID overrides** (clinical cut-points stay configurable, never
 * baked in — rule #1; defaults live in [ValidationDefaults]). All on-device via DataStore.
 */
class SettingsStore(private val context: Context) {
    private val darkKey = booleanPreferencesKey("dark")
    private val skinKey = stringPreferencesKey("skin")
    private val langKey = stringPreferencesKey("lang")
    private val stepLenKey = doublePreferencesKey("step_length_m")
    private val poseConsentKey = booleanPreferencesKey("pose_consent")
    private val studyModeKey = booleanPreferencesKey("study_mode")
    // Passive 6-min walk: the day we last auto-saved a peak and its step count — so we save once
    // per day and only overwrite when a later read beats the earlier peak (dedup).
    private val passiveWalkDateKey = stringPreferencesKey("passive_walk_date")
    private val passiveWalkStepsKey = intPreferencesKey("passive_walk_steps")
    // Preferred BLE heart-rate strap (Block 2) — reconnect target across launches.
    /** Automatic capture when the strap is put on (Block 3.11). Defaults to
     *  FALSE: a recording nobody asked for is exactly what this feature could
     *  most easily become, so the patient turns it on once, after consenting. */
    private val autoWearKey = booleanPreferencesKey("auto_wear")
    /** "Record everything" — full fidelity with no ECG duty cycle. Costs real
     *  battery and storage (~25 MB per 18 h against ~0.84 MB duty-cycled), so it
     *  is the patient's explicit choice and defaults OFF. */
    private val everythingKey = booleanPreferencesKey("everything_mode")
    /** Connect for live HR even when auto-capture is off or a gate says no, so
     *  the strap is still useful without recording anything. Defaults TRUE —
     *  connecting stores nothing, so there is nothing to opt into. */
    private val autoConnectKey = booleanPreferencesKey("auto_connect")
    private val lastAutoStartKey = longPreferencesKey("last_auto_start_ms")

    /** Last successfully fetched education curriculum, as JSON. The app is
     *  offline-first everywhere else — capture buffers locally, sync retries,
     *  the archive lives on the phone — and education was the one feature that
     *  silently required connectivity, in a deployment where unreliable
     *  connectivity is on the enrolment checklist as a concern. */
    private val eduCacheKey = stringPreferencesKey("edu_cache")

    private val hrDeviceAddrKey = stringPreferencesKey("hr_device_addr")
    private val hrDeviceNameKey = stringPreferencesKey("hr_device_name")

    private fun mcidKey(testKey: String) = doublePreferencesKey("mcid_$testKey")

    /** null = not yet chosen (fall back to system dark). */
    val darkFlow: Flow<Boolean?> = context.dataStore.data.map { it[darkKey] }

    /** Color skin id ("daylight" | "quiet" | "hearth") — Quiet is the default, like the web. */
    val skinFlow: Flow<String> = context.dataStore.data.map { it[skinKey] ?: "quiet" }
    val langFlow: Flow<String> = context.dataStore.data.map { it[langKey] ?: "en" }

    /** null = not yet calibrated. */
    val stepLengthFlow: Flow<Double?> = context.dataStore.data.map { it[stepLenKey] }

    /** false = the patient has NOT opted in to camera/pose movement tests (§4.6 default-off). */
    val poseConsentFlow: Flow<Boolean> = context.dataStore.data.map { it[poseConsentKey] ?: false }

    /** false = ordinary patient use; true = the validation study's paired-entry mode. */
    val studyModeFlow: Flow<Boolean> = context.dataStore.data.map { it[studyModeKey] ?: false }

    /** ISO date (yyyy-MM-dd) the passive walk peak was last auto-saved; null = never. */
    val passiveWalkDateFlow: Flow<String?> = context.dataStore.data.map { it[passiveWalkDateKey] }
    /** Steps in the last auto-saved passive peak (0 = none yet today). */
    val passiveWalkStepsFlow: Flow<Int> = context.dataStore.data.map { it[passiveWalkStepsKey] ?: 0 }

    /** Preferred heart-rate strap; null = none paired yet. */
    val autoWearFlow: Flow<Boolean> = context.dataStore.data.map { it[autoWearKey] ?: false }
    val everythingFlow: Flow<Boolean> = context.dataStore.data.map { it[everythingKey] ?: false }
    val autoConnectFlow: Flow<Boolean> = context.dataStore.data.map { it[autoConnectKey] ?: true }
    val lastAutoStartFlow: Flow<Long?> = context.dataStore.data.map { it[lastAutoStartKey] }

    val eduCacheFlow: Flow<String?> = context.dataStore.data.map { it[eduCacheKey] }

    val hrDeviceAddrFlow: Flow<String?> = context.dataStore.data.map { it[hrDeviceAddrKey] }
    val hrDeviceNameFlow: Flow<String?> = context.dataStore.data.map { it[hrDeviceNameKey] }

    /** Effective MCIDs: cited defaults overlaid with any user edits. null value = none set. */
    val mcidsFlow: Flow<Map<String, Double?>> = context.dataStore.data.map { prefs ->
        val keys = listOf(
            ValidationDefaults.TEST_RESTING_HR, ValidationDefaults.TEST_6MWT,
            ValidationDefaults.TEST_2MWT, ValidationDefaults.TEST_STS5,
            ValidationDefaults.TEST_TUG, ValidationDefaults.TEST_GAIT,
        )
        keys.associateWith { k -> prefs[mcidKey(k)] ?: ValidationDefaults.defaultMcid[k] }
    }

    suspend fun setDark(value: Boolean) { context.dataStore.edit { it[darkKey] = value } }
    suspend fun setSkin(value: String) { context.dataStore.edit { it[skinKey] = value } }
    suspend fun setLang(value: String) { context.dataStore.edit { it[langKey] = value } }
    suspend fun setStepLength(value: Double) { context.dataStore.edit { it[stepLenKey] = value } }
    suspend fun setPoseConsent(value: Boolean) { context.dataStore.edit { it[poseConsentKey] = value } }
    suspend fun setStudyMode(value: Boolean) { context.dataStore.edit { it[studyModeKey] = value } }
    suspend fun setEduCache(json: String) { context.dataStore.edit { it[eduCacheKey] = json } }
    suspend fun setAutoWear(value: Boolean) { context.dataStore.edit { it[autoWearKey] = value } }
    suspend fun setEverything(value: Boolean) { context.dataStore.edit { it[everythingKey] = value } }
    suspend fun setAutoConnect(value: Boolean) { context.dataStore.edit { it[autoConnectKey] = value } }
    suspend fun setLastAutoStartMs(value: Long) { context.dataStore.edit { it[lastAutoStartKey] = value } }
    suspend fun setPassiveWalkLast(date: String, steps: Int) {
        context.dataStore.edit { it[passiveWalkDateKey] = date; it[passiveWalkStepsKey] = steps }
    }

    suspend fun setHrDevice(address: String, name: String?) {
        context.dataStore.edit {
            it[hrDeviceAddrKey] = address
            if (name != null) it[hrDeviceNameKey] = name else it.remove(hrDeviceNameKey)
        }
    }

    suspend fun clearHrDevice() {
        context.dataStore.edit { it.remove(hrDeviceAddrKey); it.remove(hrDeviceNameKey) }
    }

    /** null restores the cited default for that test. */
    suspend fun setMcid(testKey: String, value: Double?) {
        context.dataStore.edit {
            if (value == null) it.remove(mcidKey(testKey)) else it[mcidKey(testKey)] = value
        }
    }
}
