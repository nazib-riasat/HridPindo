package com.hridpindo.app.data

import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Swift-facing typed entry points. Kotlin's JsonObject builders don't cross
 * the Objective-C bridge pleasantly (Swift would have to assemble kotlinx
 * JsonElement trees), so the handful of write paths the iOS app needs get
 * explicit typed wrappers here. Android keeps calling the JsonObject overloads
 * directly; both funnel into the SAME PatientRepo methods, so RLS posture and
 * server-side alert-engine behaviour are identical.
 */
object SwiftBridge {

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // ── Auth (mirrors the Android AuthViewModel contract exactly) ────────────

    /** Streams "initializing" / "authenticated" / "unauthenticated" onto the
     *  main thread. Cancel the returned Job when the observer goes away. */
    fun watchAuth(onChange: (String) -> Unit): Job = bridgeScope.launch {
        Supa.client.auth.sessionStatus.collect { st ->
            onChange(
                when (st) {
                    is SessionStatus.Authenticated -> "authenticated"
                    is SessionStatus.Initializing -> "initializing"
                    else -> "unauthenticated"
                },
            )
        }
    }

    suspend fun signInEmail(email: String, password: String) {
        Supa.client.auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
    }

    /** Signup metadata (full_name + role=patient) matches Android — the
     *  server-side handle_new_user() trigger builds the users/patients rows. */
    suspend fun signUpEmail(fullName: String, email: String, password: String) {
        Supa.client.auth.signUpWith(Email) {
            this.email = email
            this.password = password
            data = buildJsonObject {
                put("full_name", fullName.trim())
                put("role", "patient")
            }
        }
    }

    /**
     * Email confirmation is ON for this Supabase project, so [signUpEmail] returns
     * NO session — Supabase emails a 6-digit code. Exchange it here for a real
     * session (the same two-step flow the web and Android apps use). Returns true
     * once a session exists.
     */
    suspend fun verifySignupOtp(email: String, token: String): Boolean {
        Supa.client.auth.verifyEmailOtp(
            type = OtpType.Email.SIGNUP,
            email = email.trim(),
            token = token.trim(),
        )
        return Supa.client.auth.currentSessionOrNull() != null
    }

    /** Mails a fresh signup code (also the fix for "Email not confirmed" at sign-in). */
    suspend fun resendSignupOtp(email: String) {
        Supa.client.auth.resendEmail(type = OtpType.Email.SIGNUP, email = email.trim())
    }

    /** Opens the external browser; the hridpindo://login deep link completes it. */
    suspend fun signInGoogle() {
        Supa.client.auth.signInWith(Google)
    }

    suspend fun signOut() {
        Supa.client.auth.signOut()
        PatientRepo.clear()
    }

    /** Log a vitals reading (fires the server-side alert engine, like every insert). */
    suspend fun logVital(
        patientId: Int,
        heartRate: Int?,
        systolicBp: Int?,
        diastolicBp: Int?,
        o2Saturation: Double?,
        respiratoryRate: Int?,
        temperature: Double?,
        bloodGlucose: Double?,
        weight: Double?,
        hrv: Double?,
        deviceSource: String,
    ) {
        PatientRepo.logVital(
            buildJsonObject {
                put("patient_id", patientId)
                if (heartRate != null) put("heart_rate", heartRate)
                if (systolicBp != null) put("systolic_bp", systolicBp)
                if (diastolicBp != null) put("diastolic_bp", diastolicBp)
                if (o2Saturation != null) put("o2_saturation", o2Saturation)
                if (respiratoryRate != null) put("respiratory_rate", respiratoryRate)
                if (temperature != null) put("temperature", temperature)
                if (bloodGlucose != null) put("blood_glucose", bloodGlucose)
                if (weight != null) put("weight", weight)
                if (hrv != null) put("hrv", hrv)
                put("device_source", deviceSource)
            },
        )
    }

    // ── Strap sessions (iOS uploads directly at session close; Android goes
    //    through HrSyncWorker's SQLite buffer). Same idempotency contract:
    //    client-UUID session id + (session, seq)-keyed samples, upsert with
    //    ignore-duplicates — a retried upload can never double-insert. ──

    suspend fun uploadHrSession(
        id: String,
        patientId: Int,
        context: String,
        deviceName: String?,
        startedAtMs: Long,
        endedAtMs: Long,
        sampleCount: Int,
        hrMin: Int?,
        hrAvg: Double?,
        hrMax: Int?,
        rrCount: Int,
        hrPeak: Int?,
        hrr1Min: Int?,
        targetLow: Int?,
        targetHigh: Int?,
        inZoneSec: Int?,
        notes: String?,
    ) {
        Supa.client.from("hr_sessions").upsert(
            buildJsonObject {
                put("id", id)
                put("patient_id", patientId)
                put("context", context)
                put("device_name", deviceName)
                put("device_source", "ble_strap")
                put("started_at", Platform.isoFromEpochMillis(startedAtMs))
                put("ended_at", Platform.isoFromEpochMillis(endedAtMs))
                put("sample_count", sampleCount)
                put("hr_min", hrMin)
                put("hr_avg", hrAvg)
                put("hr_max", hrMax)
                put("rr_count", rrCount)
                put("hr_peak", hrPeak)
                put("hrr_1min", hrr1Min)
                put("target_low", targetLow)
                put("target_high", targetHigh)
                put("in_zone_sec", inZoneSec)
                put("notes", notes)
            },
        ) {
            onConflict = "id"
            ignoreDuplicates = true
        }
    }

    /** One batch of samples. `rrJoined[i]` = ";"-joined R-R ms values ("" = none) —
     *  strings cross the Swift bridge cleanly where nested double-lists don't. */
    suspend fun uploadHrSampleBatch(
        sessionId: String,
        seqs: List<Int>,
        tMs: List<Long>,
        hrs: List<Int>,
        rrJoined: List<String>,
    ) {
        if (seqs.isEmpty()) return
        val rows = seqs.indices.map { i ->
            buildJsonObject {
                put("session_id", sessionId)
                put("seq", seqs[i])
                put("t", Platform.isoFromEpochMillis(tMs[i]))
                put("hr", hrs[i])
                val rr = rrJoined.getOrNull(i).orEmpty()
                if (rr.isNotBlank()) {
                    put(
                        "rr_ms",
                        buildJsonArray {
                            rr.split(';').forEach { part -> part.toDoubleOrNull()?.let { add(it) } }
                        },
                    )
                }
            }
        }
        Supa.client.from("hr_samples").upsert(rows) {
            onConflict = "session_id,seq"
            ignoreDuplicates = true
        }
    }

    /** Log an exercise session (symptom flags feed the alert engine — STEP 4 parity). */
    suspend fun logSession(
        patientId: Int,
        exerciseId: Int?,
        rehabExerciseId: Int?,
        durationMin: Int,
        heartRateAvg: Int?,
        heartRateMax: Int?,
        chestPain: Boolean,
        dizziness: Boolean,
        palpitations: Boolean,
        shortnessOfBreath: Boolean,
        deviceSource: String,
        notes: String?,
    ) {
        PatientRepo.logSession(
            buildJsonObject {
                put("patient_id", patientId)
                if (exerciseId != null) put("exercise_id", exerciseId)
                if (rehabExerciseId != null) put("rehab_exercise_id", rehabExerciseId)
                put("duration_min", durationMin)
                if (heartRateAvg != null) put("heart_rate_avg", heartRateAvg)
                if (heartRateMax != null) put("heart_rate_max", heartRateMax)
                put("symptom_chest_pain", chestPain)
                put("symptom_dizziness", dizziness)
                put("symptom_palpitations", palpitations)
                put("symptom_shortness_of_breath", shortnessOfBreath)
                put("device_source", deviceSource)
                if (notes != null) put("notes", notes)
            },
        )
    }
}
