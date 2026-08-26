package com.hridpindo.app.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

// DTOs mirror the Supabase tables (snake_case to match Postgres columns).
// Fields are nullable + defaulted so partial column selects and missing values decode cleanly.

@Serializable
data class AppUser(
    val id: Int,
    val auth_id: String? = null,
    val full_name: String? = null,
    val email: String? = null,
    val role: String? = null,
    val language: String? = null,
)

@Serializable
data class PatientRow(
    val user_id: Int,
    val age: Int? = null,
    val gender: String? = null,
    val height: Double? = null,
    val weight: Double? = null,
    val diagnosis: String? = null,
    val cardiac_event: String? = null,
    val current_risk: String? = null,
    val resting_hr: Int? = null,
    val peak_hr: Int? = null,
    val assigned_doctor_id: Int? = null,
)

@Serializable
data class Vital(
    val id: Int? = null,
    val patient_id: Int? = null,
    val heart_rate: Int? = null,
    val systolic_bp: Int? = null,
    val diastolic_bp: Int? = null,
    val respiratory_rate: Int? = null,
    val o2_saturation: Double? = null,
    val hrv: Double? = null,
    val weight: Double? = null,
    val blood_glucose: Double? = null,
    val temperature: Double? = null,
    val device_source: String? = null,
    val recorded_at: String? = null,
)

@Serializable
data class ConsultationRow(
    val id: Int? = null,
    val doctor_id: Int? = null,
    val patient_id: Int? = null,
    val scheduled_at: String? = null,
    val consultation_type: String? = null,
    val status: String? = null,
    val meeting_link: String? = null,
)

@Serializable
data class PatientProgram(
    val id: Int? = null,
    val program_id: Int? = null,
    val status: String? = null,
)

/** A doctor broadcast addressed to this patient (alerts row, alert_type='broadcast'). */
@Serializable
data class BroadcastAlert(
    val id: Int,
    val severity: String? = null,
    val message: String = "",
    val acknowledged: Boolean = false,
    val created_at: String? = null,
)

/** Catalog exercise details, embedded into a prescription via the exercise_id FK. */
@Serializable
data class ExerciseInfo(
    val exercise_type: String? = null,
    val category: String? = null,
    val description: String? = null,
    val default_duration_min: Int? = null,
)

/** A prescribed exercise (rehab_exercises) with its catalog details embedded. */
@Serializable
data class RehabExercise(
    val id: Int? = null,
    val program_id: Int? = null,
    val exercise_id: Int? = null,
    val target_duration_min: Int? = null,
    val frequency_per_week: Int? = null,
    val prescription_method: String? = null,
    val target_hr_low_bpm: Int? = null,
    val target_hr_high_bpm: Int? = null,
    val target_rpe_low: Int? = null,
    val target_rpe_high: Int? = null,
    val exercises: ExerciseInfo? = null,
)

/** A functional test the doctor assigned onto the patient's rehab program
 *  (rehab_functional_tests; readable by the patient since MIGRATION 2026-07-17). */
@Serializable
data class AssignedTest(
    val id: Int? = null,
    val test_id: Int? = null,
    /** Local date the patient should complete this by, or null for "no
     *  deadline". Null means show it but schedule nothing and never call it
     *  overdue (MIGRATION 2026-08-19 (B)). */
    val due_on: String? = null,
    val due_hour: Int? = null,
    val functional_tests: FunctionalTestInfo? = null,
)

@Serializable
data class FunctionalTestInfo(
    val test_type: String? = null,
    val category: String? = null,
    val description: String? = null,
)

@Serializable
data class Medication(
    val id: Int? = null,
    val name: String? = null,
    val dosage: String? = null,
    val frequency: String? = null,
    val time_of_day: String? = null,
    val category: String? = null,
    val active: Boolean? = null,
)

@Serializable
data class MedicalRecord(
    val id: Int? = null,
    val file_name: String? = null,
    val file_url: String? = null,          // storage PATH (private bucket)
    val record_type: String? = null,
    val ai_parsed: Boolean? = null,
    val parsed_data: JsonObject? = null,    // cached Gemini/Tesseract extraction
    val parse_approved: Boolean? = null,    // approved → results applied to canonical tables
    val uploaded_at: String? = null,
)

// ── AI document parse (gemini-ocr) — mirrors the OCR JSON schema ──
@Serializable
data class OcrRawResponse(val parsed: JsonObject? = null, val error: String? = null)

@Serializable
data class ParsedDoc(
    val document_type: String? = null,
    val report_date: String? = null,
    val patient_name: String? = null,
    val vitals: ParsedVitals? = null,
    val lab_values: List<ParsedLab> = emptyList(),
    val medications: List<ParsedMed> = emptyList(),
    val diagnosis: String? = null,
    val findings: String? = null,
    val recommendations: String? = null,
)

@Serializable
data class ParsedVitals(
    val heart_rate_bpm: Double? = null,
    val systolic_bp_mmhg: Double? = null,
    val diastolic_bp_mmhg: Double? = null,
    val spo2_percent: Double? = null,
    val respiratory_rate: Double? = null,
    val blood_glucose_mgdl: Double? = null,
    val weight_kg: Double? = null,
    val temperature_c: Double? = null,
    val hrv_ms: Double? = null,
)

/** lab `value` may be a string ("180") or a number — keep it as a JsonElement. */
@Serializable
data class ParsedLab(
    val name: String? = null,
    val value: JsonElement? = null,
    val unit: String? = null,
    val reference_range: String? = null,
    val flag: String? = null,
)

@Serializable
data class ParsedMed(
    val name: String? = null,
    val dosage: String? = null,
    val frequency: String? = null,
    val duration: String? = null,
    val notes: String? = null,
)

/** Summary returned by apply_parsed_record. */
@Serializable
data class ApplyResult(
    val vitals_written: Boolean = false,
    val labs_written: Boolean = false,
    val approved_role: String? = null,
)

// ── Validation harness (Phase 1.5) — structured test results ──
/** One phone test result; a VALIDATION PAIR when gold_value is non-null (study mode). */
@Serializable
data class TestResultRow(
    val id: Int? = null,
    val patient_id: Int? = null,
    val test_type: String,
    val method: String? = null,
    val primary_value: Double,
    val unit: String,
    val secondary: kotlinx.serialization.json.JsonObject? = null,
    val gold_value: Double? = null,
    val gold_method: String? = null,
    val device_model: String? = null,
    val app_version: String? = null,
    val recorded_at: String? = null,
)

// ── Video consultations (agora-token Edge Function response) ──
@Serializable
data class AgoraTokenResp(
    val token: String? = null,
    val appId: String? = null,
    val channel: String? = null,
    val uid: Int? = null,
    val error: String? = null,
)

// ── AI chat (proxied through the gemini-chat Edge Function) ──
/** One chat turn. `charts` is UI-only (agent chart specs ride on the assistant
 *  turn that produced them) — @Transient keeps the request JSON = {role, content}. */
@Serializable
data class ChatMsg(
    val role: String,
    val content: String,
    @kotlinx.serialization.Transient val charts: List<ChartSpec> = emptyList(),
)

/** A persisted ai_chats row (column is `message`, mapped to/from ChatMsg.content). */
@Serializable
data class AiChatRow(val role: String, val message: String)

@Serializable
data class ChatRequest(val messages: List<ChatMsg>, val lang: String)

@Serializable
data class ChatResponse(
    val reply: String? = null,
    val charts: List<ChartSpec> = emptyList(),
    val error: String? = null,
)

// ── Agent chart specs (gemini-chat `render_chart` tool → TrendChart) ──
// Mirrors the web ChartSpec: { type: 'line'|'bar', title, y_label?, series: [{name, points:[{x,y}]}] }
/**
 * A chart point's x, accepted as either a JSON string or a JSON number.
 *
 * The agent's chart payloads carry x as a date label ("2026-08-20") for trends
 * but as a bare NUMBER for any chart with two numeric axes. A String-only field
 * throws on the number, and because the whole reply is decoded at once that one
 * point costs the message EVERY chart it came with. Tolerating both is cheaper
 * than the failure it prevents.
 */
internal object LenientChartX : KSerializer<String> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LenientChartX", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        val json = decoder as? JsonDecoder ?: return decoder.decodeString()
        return (json.decodeJsonElement() as? JsonPrimitive)?.content ?: ""
    }

    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

@Serializable
data class ChartPoint(
    @Serializable(with = LenientChartX::class) val x: String,
    val y: Double,
)

@Serializable
data class ChartSeries(val name: String, val points: List<ChartPoint> = emptyList())

@Serializable
data class ChartSpec(
    val type: String = "line",
    val title: String = "",
    val y_label: String? = null,
    val series: List<ChartSeries> = emptyList(),
)

/**
 * One pull-on-demand request (BLOCK3_CONTINUOUS §3.5): the doctor dragged a
 * region on a report and the patient's phone answers with only that slice, so
 * the cloud never stores waveform nobody asked for.
 */
@Serializable
data class SignalRequest(
    val id: Long,
    val session_id: String,
    val t_start: String,
    val t_end: String,
    val channel: String = "ecg",
    val status: String = "pending",
)
