package com.hridpindo.app.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import com.hridpindo.app.data.cr.Band
import com.hridpindo.app.data.cr.InstrumentResult
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.storage.storage
import io.ktor.client.plugins.timeout
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds

/**
 * Patient-scoped data access over Postgrest. Everything goes through the anon key, so
 * Row-Level Security is what actually scopes reads/writes to the signed-in patient.
 *
 * RLS notes (same backend as the web app):
 *  - users / patients / vitals / exercise_sessions: patient reads/writes own ✅
 *  - patient_programs / rehab_programs / exercises: RLS not enabled → readable ✅
 *  - rehab_exercises: rx_select (patient via their programs) ✅
 *  - consultations / medications / medical_records: RLS-enabled, NO policy → SELECT returns []
 *    (deny-all) until the user adds a patient policy. Reads just come back empty.
 *  - medication_logs: RLS not enabled → inserts work.
 */
object PatientRepo {
    @Volatile private var cachedUser: AppUser? = null
    private val json = Json { ignoreUnknownKeys = true }
    // OCR JSON varies (a vital may arrive quoted) — be lenient + coerce nulls.
    private val ocrJson = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    fun clear() { cachedUser = null }

    suspend fun me(): AppUser? {
        cachedUser?.let { return it }
        val authId = Supa.client.auth.currentUserOrNull()?.id ?: return null
        cachedUser = Supa.client.from("users")
            .select(Columns.list("id,auth_id,full_name,email,role")) { filter { eq("auth_id", authId) } }
            .decodeSingleOrNull<AppUser>()
        return cachedUser
    }

    suspend fun appUserId(): Int? = me()?.id

    suspend fun patient(): PatientRow? {
        val id = appUserId() ?: return null
        return Supa.client.from("patients")
            .select(Columns.ALL) { filter { eq("user_id", id) } }
            .decodeSingleOrNull<PatientRow>()
    }

    // ── Vitals ──────────────────────────────────────────────────────────────
    suspend fun latestVitals(limit: Long = 30): List<Vital> {
        val id = appUserId() ?: return emptyList()
        return Supa.client.from("vitals")
            .select(Columns.ALL) {
                filter { eq("patient_id", id) }
                order("recorded_at", Order.DESCENDING)
                limit(limit)
            }.decodeList<Vital>()
    }

    /** `values` must already include patient_id. Insert also fires the server-side alert engine. */
    suspend fun logVital(values: JsonObject) {
        Supa.client.from("vitals").insert(values)
    }

    // ── Consultations ─────────────────────────────────────────────────────────
    /** Minutes a consultation stays joinable AFTER its scheduled time — patients
     *  (and doctors) run late, so we keep the slot + Join button up for a grace
     *  window instead of vanishing it the instant the clock ticks past. */
    private const val CONSULT_GRACE_MIN = 15L

    suspend fun nextConsultation(): ConsultationRow? {
        val id = appUserId() ?: return null
        // Lower bound = now − grace, so a slot that just started (a late join)
        // still wins over a far-future one but a long-past one is excluded.
        val cutoff = Platform.isoFromEpochMillis(Platform.epochMillis() - CONSULT_GRACE_MIN * 60_000)
        return Supa.client.from("consultations")
            .select(Columns.ALL) {
                filter {
                    eq("patient_id", id)
                    gte("scheduled_at", cutoff)
                }
                order("scheduled_at", Order.ASCENDING)
                limit(1)
            }.decodeSingleOrNull<ConsultationRow>()
    }

    // ── Doctor broadcasts (patient inbox) ─────────────────────────────────────
    // The doctor "Broadcast" button writes one alert_type='broadcast' row per
    // assigned patient; this is the receive side. RLS (alerts_patient_broadcast_*,
    // 2026-06-16) scopes a patient to their OWN broadcast rows only — never raw
    // clinical alerts. New broadcasts also arrive live via Realtime (see the VM).
    suspend fun broadcasts(limit: Long = 30): List<BroadcastAlert> {
        val id = appUserId() ?: return emptyList()
        return Supa.client.from("alerts")
            .select(Columns.list("id,severity,message,acknowledged,created_at")) {
                filter { eq("patient_id", id); eq("alert_type", "broadcast") }
                order("created_at", Order.DESCENDING)
                limit(limit)
            }.decodeList()
    }

    /** Mark a broadcast read (the 2026-06-16 column guard restricts patients to
     *  the read-state columns only). */
    suspend fun markBroadcastRead(alertId: Int) {
        val pid = appUserId() ?: return
        Supa.client.from("alerts").update({
            set("acknowledged", true)
            set("acknowledged_at", Platform.isoNow())
        }) {
            filter { eq("id", alertId); eq("patient_id", pid) }
        }
    }

    // ── Video consultations (Agora) ───────────────────────────────────────────
    /** Fetches a signed RTC token (+ the Agora app id) from the agora-token Edge
     *  Function using the caller's JWT. Channel format matches the web: consult-<id>. */
    suspend fun agoraToken(channel: String, uid: Int): AgoraTokenResp {
        val resp = Supa.client.functions.invoke("agora-token") {
            parameter("channel", channel)
            parameter("uid", uid.toString())
        }
        return json.decodeFromString(AgoraTokenResp.serializer(), resp.bodyAsText())
    }

    // ── Exercise ────────────────────────────────────────────────────────────
    suspend fun activeProgramIds(): List<Int> {
        val id = appUserId() ?: return emptyList()
        return Supa.client.from("patient_programs")
            .select(Columns.list("id,program_id,status")) { filter { eq("patient_id", id) } }
            .decodeList<PatientProgram>()
            .filter { it.status == null || it.status == "active" }
            .mapNotNull { it.program_id }
    }

    suspend fun prescribedExercises(): List<RehabExercise> {
        val ids = activeProgramIds()
        if (ids.isEmpty()) return emptyList()
        return Supa.client.from("rehab_exercises")
            .select(
                Columns.raw(
                    "id,program_id,exercise_id,target_duration_min,frequency_per_week," +
                        "prescription_method,target_hr_low_bpm,target_hr_high_bpm," +
                        "target_rpe_low,target_rpe_high," +
                        "exercises(exercise_type,category,description,default_duration_min)",
                ),
            ) {
                filter { isIn("program_id", ids) }
            }.decodeList()
    }

    /** Tests the doctor assigned on the patient's program(s). Needs the
     *  rft_patient_select policy (MIGRATION 2026-07-17) — until it runs this
     *  read comes back empty and the card simply hides. */
    suspend fun assignedTests(): List<AssignedTest> {
        val ids = activeProgramIds()
        if (ids.isEmpty()) return emptyList()
        return try {
            Supa.client.from("rehab_functional_tests")
                .select(
                    Columns.raw(
                        "id,test_id,due_on,due_hour," +
                            "functional_tests(test_type,category,description)",
                    ),
                ) { filter { isIn("program_id", ids) } }
                .decodeList<AssignedTest>()
        } catch (_: Exception) {
            // `due_on` arrived in MIGRATION 2026-08-19 (B). Selecting a column a
            // database does not have is an HTTP 400, not an empty result, so a
            // phone updated ahead of the migration would lose the whole list.
            // Fall back to the columns that have always existed rather than let
            // a scheduling feature take the assignment list down with it.
            try {
                Supa.client.from("rehab_functional_tests")
                    .select(Columns.raw("id,test_id,functional_tests(test_type,category,description)")) {
                        filter { isIn("program_id", ids) }
                    }.decodeList<AssignedTest>()
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    /** `values` must include patient_id. Insert also fires the alert engine (symptom flags). */
    suspend fun logSession(values: JsonObject) {
        Supa.client.from("exercise_sessions").insert(values)
    }

    // ── Medications (medications deny-all; medication_logs open) ─────────────
    suspend fun medications(): List<Medication> {
        val id = appUserId() ?: return emptyList()
        return Supa.client.from("medications")
            .select(Columns.list("id,name,dosage,frequency,time_of_day,category,active")) {
                filter { eq("patient_id", id); eq("active", true) }
            }.decodeList()
    }

    suspend fun logMedication(medicationId: Int, status: String) {
        val pid = appUserId() ?: return
        Supa.client.from("medication_logs").insert(
            buildJsonObject {
                put("medication_id", medicationId)
                put("patient_id", pid)
                put("status", status)
            },
        )
    }

    // ── Records ───────────────────────────────────────────────────────────────
    suspend fun medicalRecords(): List<MedicalRecord> {
        val id = appUserId() ?: return emptyList()
        return Supa.client.from("medical_records")
            .select(Columns.list("id,file_name,file_url,record_type,ai_parsed,parsed_data,parse_approved,uploaded_at")) {
                filter { eq("patient_id", id) }
                order("uploaded_at", Order.DESCENDING)
            }.decodeList()
    }

    /** Uploads a document to the same Storage bucket + path scheme as the web
     *  (`medical-reports/<patientId>/<ts>-<safeName>`), then inserts the
     *  medical_records row. ⚠️ RLS: needs a patient INSERT policy on
     *  medical_records AND storage policies on the medical-reports bucket
     *  (flag for the user if inserts come back denied under the anon key). */
    suspend fun uploadMedicalRecord(fileName: String, mimeType: String?, bytes: ByteArray) {
        val pid = appUserId() ?: throw IllegalStateException("Not signed in.")
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val path = "$pid/${Platform.epochMillis()}-$safeName"
        val bucket = Supa.client.storage.from("medical-reports")
        bucket.upload(path, bytes) {
            upsert = false
            mimeType?.let { contentType = ContentType.parse(it) }
        }
        // PRIVATE bucket (IMPROVEMENTS A1): store the storage PATH, not a public
        // URL — viewers mint short-lived signed URLs.
        val url = path
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val fileType = when {
            ext == "pdf" -> "pdf"
            ext in listOf("jpg", "jpeg", "png", "webp", "gif") -> "image"
            else -> ext.ifEmpty { "other" }
        }
        Supa.client.from("medical_records").insert(
            buildJsonObject {
                put("patient_id", pid)
                put("file_name", fileName)
                put("file_url", url)
                put("file_type", fileType)
                put("record_type", "Uploaded Document")
            },
        )
    }

    // ── AI document parse → approve → apply (mirrors the web flow) ─────────────
    /** Parse a stored document via the gemini-ocr Edge Function (server downloads
     *  from the private bucket + runs Gemini vision). Returns the raw parsed JSON. */
    /** Storage path from either a bare path or a legacy public/signed URL —
     *  mirrors web src/lib/records.js recordPath(). */
    private fun recordPath(fileUrl: String): String? {
        val m = Regex("/object/(?:public|sign|authenticated)/medical-reports/([^?]+)").find(fileUrl)
        if (m != null) return m.groupValues[1]
        if (fileUrl.startsWith("http://") || fileUrl.startsWith("https://")) return null
        return fileUrl
    }

    /** Short-lived signed URL for viewing a record (private bucket, IMPROVEMENTS A1) —
     *  mirrors web src/lib/records.js signedRecordUrl(). Returns null for foreign URLs. */
    suspend fun signedRecordUrl(fileUrl: String, expiresInSec: Int = 3600): String? {
        val path = recordPath(fileUrl)
            ?: return if (fileUrl.startsWith("http")) fileUrl else null
        return Supa.client.storage.from("medical-reports")
            .createSignedUrl(path, expiresInSec.seconds)
    }

    suspend fun parseDocument(path: String): JsonObject {
        val bodyStr = ocrJson.encodeToString(JsonObject.serializer(), buildJsonObject { put("path", path) })
        val resp = Supa.client.functions.invoke("gemini-ocr") {
            setBody(bodyStr)
            contentType(ContentType.Application.Json)
        }
        val parsed = ocrJson.decodeFromString(OcrRawResponse.serializer(), resp.bodyAsText())
        if (parsed.error != null) throw IllegalStateException(parsed.error)
        return parsed.parsed ?: throw IllegalStateException("Could not read the document.")
    }

    fun decodeParsed(obj: JsonObject): ParsedDoc = ocrJson.decodeFromJsonElement(obj)

    /** Persist a parse result (SECURITY DEFINER RPC; works for patient or doctor). */
    suspend fun saveParsedRecord(recordId: Int, parsed: JsonObject, recordType: String?) {
        Supa.client.postgrest.rpc(
            "save_parsed_record",
            buildJsonObject {
                put("p_record_id", recordId)
                put("p_parsed", parsed)
                put("p_record_type", recordType)
            },
        )
    }

    /** Approve & apply — writes vitals + lab_results and marks the record approved. */
    suspend fun applyParsedRecord(recordId: Int, vitals: JsonObject?, labs: JsonObject?): ApplyResult {
        val result = Supa.client.postgrest.rpc(
            "apply_parsed_record",
            buildJsonObject {
                put("p_record_id", recordId)
                put("p_vitals", vitals ?: JsonNull)
                put("p_labs", labs ?: JsonNull)
            },
        )
        return result.decodeAs()
    }

    /**
     * Insert a row that carries `hr_session_id`, and if the database has not
     * learned that column yet, insert it again without.
     *
     * ### Why this is not paranoia
     * MIGRATION 2026-08-20 adds the column. An APK carrying this code can meet a
     * database that has not run it: the phone updates when the patient updates
     * it, the schema when the owner runs SQL, and neither waits for the other.
     * Without this the insert is rejected and the patient's distance, steps and
     * timing are all LOST — to protect a link that is a convenience. The
     * measurement outranks the link every time.
     *
     * ### Why the retry is narrow
     * Only an unknown-column rejection is retried, recognised by the column name
     * in the message. A blanket catch would re-send on a network failure too,
     * and a request that actually landed before the connection dropped would be
     * written twice.
     */
    private suspend fun insertTolerantOfMissingLink(
        table: String,
        hrSessionId: String?,
        build: JsonObjectBuilder.(withLink: Boolean) -> Unit,
    ) {
        if (hrSessionId == null) {
            Supa.client.from(table).insert(buildJsonObject { build(false) })
            return
        }
        try {
            Supa.client.from(table).insert(buildJsonObject { build(true) })
        } catch (e: Exception) {
            val unknownColumn = e.message?.contains("hr_session_id", ignoreCase = true) == true
            if (!unknownColumn) throw e
            Supa.client.from(table).insert(buildJsonObject { build(false) })
        }
    }

    // ── Structured test results + validation pairs (Phase 1.5 harness) ──────
    // test_results is the machine-readable home (RLS'd from day one). A gold_value
    // makes the row a validation pair. device/app provenance is stamped automatically.
    suspend fun logTestResult(
        testType: String,
        method: String?,
        primaryValue: Double,
        unit: String,
        secondary: JsonObject? = null,
        goldValue: Double? = null,
        goldMethod: String? = null,
        hrSessionId: String? = null,
    ) {
        val pid = appUserId() ?: return
        insertTolerantOfMissingLink("test_results", hrSessionId) { withLink ->
            put("patient_id", pid)
            put("test_type", testType)
            if (method != null) put("method", method)
            put("primary_value", primaryValue)
            put("unit", unit)
            if (secondary != null) put("secondary", secondary)
            if (withLink && hrSessionId != null) put("hr_session_id", hrSessionId)
            if (goldValue != null) {
                put("gold_value", goldValue)
                put("gold_method", goldMethod ?: "manual")
            }
            put("device_model", Platform.deviceModel())
            put("app_version", AppInfo.appVersion)
        }
    }

    /** Own structured results, newest first (validation screen + CSV export read this). */
    suspend fun myTestResults(limit: Long = 1000): List<TestResultRow> {
        val pid = appUserId() ?: return emptyList()
        return Supa.client.from("test_results")
            .select(Columns.ALL) {
                filter { eq("patient_id", pid) }
                order("recorded_at", Order.DESCENDING)
                limit(limit)
            }.decodeList()
    }

    // ── Walk tests (Phase 1.5). DUAL-WRITE: the legacy functional_test_reports row
    //    keeps the doctor web UI + AI summaries working (NO RLS there yet — pre-pilot
    //    gap); the structured row goes to test_results (the analysis home). ──
    suspend fun logWalkTest(
        testType: String,
        steps: Int,
        durationSec: Int,
        distanceM: Double?,
        stepLengthM: Double?,
        goldDistanceM: Double? = null,
        /** From a chest strap if one was worn. Null means not measured, which is
         *  a different fact from zero and must stay distinguishable. */
        peakHr: Int? = null,
        meanHr: Int? = null,
        hrNote: String? = null,
        /** hr_sessions.id recorded during the test, so the doctor can reach the
         *  curve and not just the two numbers. Soft link, may dangle until sync. */
        hrSessionId: String? = null,
    ) {
        val pid = appUserId() ?: return
        val note = buildString {
            append(testType).append(" (phone, wellness): ").append(steps).append(" steps, ")
                .append(durationSec).append(" s")
            if (distanceM != null && stepLengthM != null) {
                append(", distance ").append(fmtFixed(distanceM, 1)).append(" m @ L=")
                    .append(fmtFixed(stepLengthM, 2)).append(" m/step")
            } else {
                append("; not calibrated (step count only)")
            }
            if (hrNote != null) append(" · ").append(hrNote)
        }
        insertTolerantOfMissingLink("functional_test_reports", hrSessionId) { withLink ->
            put("patient_id", pid)
            put("result_value", distanceM ?: steps.toDouble())
            put("result_unit", if (distanceM != null) "m" else "steps")
            put("notes", note)
            if (withLink && hrSessionId != null) put("hr_session_id", hrSessionId)
        }
        logTestResult(
            testType = if (testType == "6MWT") ValidationDefaults.TEST_6MWT else ValidationDefaults.TEST_2MWT,
            method = ValidationDefaults.METHOD_STEPS,
            primaryValue = distanceM ?: steps.toDouble(),
            unit = if (distanceM != null) "m" else "steps",
            secondary = buildJsonObject {
                put("steps", steps)
                put("duration_s", durationSec)
                if (stepLengthM != null) put("step_length_m", stepLengthM)
                if (distanceM != null) put("distance_m", distanceM)
                // Absent rather than zero when no strap was worn.
                if (peakHr != null) put("peak_hr", peakHr)
                if (meanHr != null) put("mean_hr", meanHr)
            },
            // A gold value is a taped-course distance in METRES. Only pair it with a
            // primary that is also metres: when the stride isn't calibrated the primary
            // falls back to a raw STEP COUNT, and storing "70 m" against "154 steps"
            // hands the validation harness a nonsense pair (bias = 154 − 70) that
            // silently corrupts the Bland-Altman/ICC output for the whole study.
            // No matching unit → no pair. The measurement itself is still saved.
            goldValue = goldDistanceM.takeIf { distanceM != null },
            goldMethod = if (goldDistanceM != null && distanceM != null) ValidationDefaults.GOLD_TAPED_COURSE else null,
            hrSessionId = hrSessionId,
        )
    }

    /** Passive 6-minute walk — the best contiguous 6-min step stretch the OS recorded that day,
     *  read from Health Connect (no test was started). Stored under a DISTINCT test_type
     *  ("passive_walk_6min") so analyses never conflate it with the supervised, timed 6MWT, and
     *  deliberately NOT dual-written to functional_test_reports (it must not enter the doctor's
     *  supervised-test feed). Wellness-grade only. */
    suspend fun logPassiveWalk(
        steps: Int,
        distanceM: Double?,
        stepLengthM: Double?,
        windowStartIso: String? = null,
    ) {
        appUserId() ?: return
        logTestResult(
            testType = "passive_walk_6min",
            method = "health_connect_passive",
            primaryValue = distanceM ?: steps.toDouble(),
            unit = if (distanceM != null) "m" else "steps",
            secondary = buildJsonObject {
                put("steps", steps)
                put("window_min", 6)
                put("passive", true)
                if (stepLengthM != null) put("step_length_m", stepLengthM)
                if (distanceM != null) put("distance_m", distanceM)
                if (windowStartIso != null) put("window_start", windowStartIso)
            },
        )
    }

    /** Movement tests (STS / TUG / gait). Same dual-write as [logWalkTest]: prose note for
     *  the legacy readers, structured row (+ optional gold pair) into test_results. */
    suspend fun logMovementTest(
        value: Double,
        unit: String,
        note: String,
        testType: String,
        method: String?,
        durationSec: Double,
        reps: Int? = null,
        distanceM: Double? = null,
        goldValue: Double? = null,
        goldMethod: String? = null,
        /** From a chest strap if one was worn. Null means not measured — a
         *  different fact from zero, and kept distinguishable. */
        peakHr: Int? = null,
        meanHr: Int? = null,
        hrSessionId: String? = null,
    ) {
        val pid = appUserId() ?: return
        insertTolerantOfMissingLink("functional_test_reports", hrSessionId) { withLink ->
            put("patient_id", pid)
            put("result_value", value)
            put("result_unit", unit)
            put("notes", note)
            if (withLink && hrSessionId != null) put("hr_session_id", hrSessionId)
        }
        logTestResult(
            testType = testType,
            method = method,
            primaryValue = value,
            unit = unit,
            secondary = buildJsonObject {
                put("duration_s", durationSec)
                if (reps != null) put("reps", reps)
                if (distanceM != null) put("distance_m", distanceM)
                // Structured, not only prose. These used to exist solely inside
                // the note string, where nothing could chart or compare them.
                if (peakHr != null) put("peak_hr", peakHr)
                if (meanHr != null) put("mean_hr", meanHr)
            },
            goldValue = goldValue,
            goldMethod = goldMethod,
            hrSessionId = hrSessionId,
        )
    }

    // ── AI chat (Gemini key stays server-side in the gemini-chat Edge Function) ──
    /** Persisted conversation (same ai_chats table the web chat uses), oldest first. */
    suspend fun chatHistory(limit: Long = 50): List<ChatMsg> {
        val pid = appUserId() ?: return emptyList()
        return Supa.client.from("ai_chats")
            .select(Columns.list("role,message")) {
                filter { eq("patient_id", pid) }
                order("created_at", Order.ASCENDING)
                limit(limit)
            }.decodeList<AiChatRow>()
            .map { ChatMsg(it.role, it.message) }
    }

    /** Best-effort persistence — chat must keep working even if the insert fails. */
    suspend fun saveChatMessage(role: String, message: String) {
        val pid = appUserId() ?: return
        runCatching {
            Supa.client.from("ai_chats").insert(
                buildJsonObject {
                    put("patient_id", pid)
                    put("role", role)
                    put("message", message)
                },
            )
        }
    }

    /** The server-side agent gathers the caller's data through scoped tools, so the
     *  client sends only {messages, lang}. Replies can carry chart specs (the agent's
     *  render_chart tool) — rendered natively by ui/TrendChart. */
    suspend fun chat(messages: List<ChatMsg>, lang: String): ChatResponse {
        val reqBody = json.encodeToString(ChatRequest.serializer(), ChatRequest(messages, lang))
        val resp = Supa.client.functions.invoke("gemini-chat") {
            setBody(reqBody)
            contentType(ContentType.Application.Json)
            // The agent may run several tool rounds and the model thinks before
            // it writes, so this one call gets a much longer ceiling than the
            // client default. A patient waiting on an answer would rather wait
            // than be told the request timed out when it had not.
            timeout { requestTimeoutMillis = 120_000 }
        }
        val parsed = json.decodeFromString(ChatResponse.serializer(), resp.bodyAsText())
        if (parsed.error != null) throw IllegalStateException(parsed.error)
        return parsed
    }

    // ── The programme layer (CR_GAP_ANALYSIS Tier 1 + 2) ─────────────────

    /** Approved interpretation bands. Empty is the normal state before
     *  clinician sign-off, and an empty list means scores are reported as bare
     *  numbers — which is correct, not a failure to load. */
    suspend fun instrumentBands(instrument: String): List<Band> = runCatching {
        Supa.client.from("instrument_bands")
            .select { filter { eq("instrument", instrument) } }
            .decodeList<BandRow>()
            .map { Band(it.min_score, it.max_score, it.label) }
    }.getOrElse { emptyList() }

    /**
     * Save a completed (or partial) questionnaire.
     *
     * The raw item responses go with it, not just the total: if the bands change
     * later, a stored total cannot be re-interpreted but the items can. The
     * safety flag is stored as its own column for the same reason it is computed
     * separately — a low total hiding a positive self-harm item is the case that
     * matters most.
     */
    suspend fun saveAssessment(r: InstrumentResult): Boolean {
        val pid = appUserId() ?: return false
        return runCatching {
            Supa.client.from("assessments").insert(
                buildJsonObject {
                    put("patient_id", pid)
                    put("instrument", r.code)
                    put("version", r.version)
                    put("responses", buildJsonObject { r.responses.forEach { (k, v) -> put(k, v) } })
                    put("total_score", r.totalScore)
                    put("max_score", r.maxScore)
                    put("complete", r.complete)
                    put("safety_flag", r.safetyFlag)
                    put("administered_by", pid)
                },
            )
            true
        }.getOrDefault(false)
    }

    suspend fun lastAssessment(instrument: String): AssessmentRow? = runCatching {
        val pid = appUserId() ?: return null
        Supa.client.from("assessments")
            .select {
                filter { eq("patient_id", pid); eq("instrument", instrument) }
                order("recorded_at", Order.DESCENDING)
                limit(1)
            }
            .decodeList<AssessmentRow>().firstOrNull()
    }.getOrNull()

    /** Tobacco status, patient-reported (Tier 1 item 2). */
    suspend fun setTobaccoStatus(status: String, smokeless: Boolean?): Boolean {
        val pid = appUserId() ?: return false
        return runCatching {
            Supa.client.from("patients").update(
                buildJsonObject {
                    put("tobacco_status", status)
                    if (smokeless != null) put("tobacco_smokeless", smokeless)
                    put("tobacco_status_updated_at", Platform.isoNow())
                },
            ) { filter { eq("user_id", pid) } }
            true
        }.getOrDefault(false)
    }

    /**
     * Active curriculum modules, or **null when the fetch failed**.
     *
     * The distinction is the point. This previously collapsed a network failure
     * into an empty list, so a patient with no signal was told "nothing to read
     * yet" — which is not merely unhelpful but false, and is the same
     * silent-failure shape as the defects in IMPROVEMENTS P4. An empty list now
     * means the curriculum really is empty; null means we could not ask.
     */
    suspend fun educationModules(): List<EducationModule>? = runCatching {
        Supa.client.from("education_modules")
            .select { filter { eq("active", true) }; order("sort_order", Order.ASCENDING) }
            .decodeList<EducationModule>()
    }.getOrNull()

    suspend fun completedModuleIds(): Set<Int> = runCatching {
        val pid = appUserId() ?: return emptySet()
        Supa.client.from("education_progress")
            .select { filter { eq("patient_id", pid) } }
            .decodeList<EducationProgressRow>().map { it.module_id }.toSet()
    }.getOrElse { emptySet() }

    suspend fun markModuleComplete(moduleId: Int): Boolean {
        val pid = appUserId() ?: return false
        return runCatching {
            Supa.client.from("education_progress").upsert(
                buildJsonObject { put("patient_id", pid); put("module_id", moduleId) },
            ) { ignoreDuplicates = true }
            true
        }.getOrDefault(false)
    }

    /**
     * How many rhythm findings a clinician has not yet looked at.
     *
     * Deliberately a **count, not the findings**. The patient surface escalates
     * and never explains: telling someone their recording matched an
     * "irregularly irregular" pattern invites them to look it up and conclude
     * something a screening prediction cannot support. The doctor gets the
     * pattern, the rule and the caveat; the patient gets "please speak to your
     * doctor".
     *
     * Zero means nothing is outstanding. It does NOT mean a recording is normal,
     * and no surface may present it that way — which is why nothing is shown at
     * all when this returns 0.
     */
    suspend fun unreviewedRhythmFindings(): Int {
        val pid = appUserId() ?: return 0
        return runCatching {
            Supa.client.from("rhythm_findings")
                .select(Columns.list("id")) {
                    filter { eq("patient_id", pid); eq("review", "new") }
                }
                .decodeList<IdRow>().size
        }.getOrDefault(0)
    }

    // ── Consent (Block 3.9) ──────────────────────────────────────────────
    // PDPO consent is on the critical path for continuous capture: the six-month
    // phone archive is a privacy asset only if the consent flow actually
    // describes it (BLOCK3_CONTINUOUS §6.5). Consent is an EVENT with a version,
    // not a flag, so we record which wording was accepted and when.

    /** Version of the consent text currently shown. Bump it whenever the wording
     *  changes — an old acceptance must never be read as agreement to new terms. */
    const val CONSENT_CONTINUOUS_VERSION = "continuous-2026-07-26"
    const val SCOPE_CONTINUOUS = "continuous_monitoring"

    /** True when this patient has a live (un-revoked) consent for [scope]. */
    suspend fun hasConsent(scope: String = SCOPE_CONTINUOUS): Boolean {
        val pid = appUserId() ?: return false
        return runCatching {
            Supa.client.from("patient_consents")
                .select(Columns.list("id,revoked_at")) {
                    filter { eq("patient_id", pid); eq("scope", scope) }
                }
                .decodeList<ConsentRow>()
                .any { it.revoked_at == null }
        }.getOrElse {
            // A failure here must NOT be read as "consented": capture stays
            // blocked and the patient is asked again. Failing CLOSED is the only
            // safe direction for a consent check — the fail-open shape is exactly
            // what IMPROVEMENTS A9 was.
            false
        }
    }

    suspend fun grantConsent(
        scope: String = SCOPE_CONTINUOUS,
        version: String = CONSENT_CONTINUOUS_VERSION,
        participantRef: String? = null,
    ): Boolean {
        val pid = appUserId() ?: return false
        return runCatching {
            Supa.client.from("patient_consents").insert(
                buildJsonObject {
                    put("patient_id", pid)
                    put("scope", scope)
                    put("consent_version", version)
                    if (participantRef != null) put("participant_ref", participantRef)
                },
            )
            true
        }.getOrDefault(false)
    }

    // ── Detected sessions (Block 3.11) ───────────────────────────────────
    // The strap now records by itself, and the wear is mined for activity bouts.
    // A detection is NOT a rehab session: it means "movement and a raised rate".
    // Confirming is what turns one into a session the doctor's adherence numbers
    // count — which is why `detected_sessions` is a separate table and why this
    // promotion happens explicitly, here, rather than at insert time.

    /** Detections for this patient, newest first. [onlyNew] drives the review
     *  card; pass false to show the history including reviewed ones. */
    suspend fun detectedSessions(onlyNew: Boolean = true, limit: Long = 20): List<DetectedSession> {
        val pid = appUserId() ?: return emptyList()
        return runCatching {
            Supa.client.from("detected_sessions")
                .select {
                    filter {
                        eq("patient_id", pid)
                        if (onlyNew) eq("review", "new")
                    }
                    order("started_at", Order.DESCENDING)
                    limit(limit)
                }
                .decodeList<DetectedSession>()
        }.getOrElse { emptyList() }
    }

    /**
     * Record a review. Confirming also creates the `exercise_sessions` row that
     * makes the bout count as a performed session; rejecting keeps the detection
     * (the detector has to stay auditable against what it got wrong) but excludes
     * it from every clinical surface.
     *
     * Goes through `app_review_detected_session` rather than two writes from
     * here. It has to be atomic — a session with no detection marked, or a
     * detection marked with no session, is a state nobody would ever notice — and
     * the doctor's web client genuinely cannot insert into `exercise_sessions`
     * (that table grants doctors SELECT only), so one server-side function serves
     * both apps instead of two client implementations with different privileges.
     *
     * Returns false on failure so the caller can leave the detection unreviewed
     * and let the patient try again; a silently-swallowed failure here would mean
     * they answered and nothing happened.
     */
    suspend fun reviewDetection(d: DetectedSession, confirmed: Boolean): Boolean =
        runCatching {
            Supa.client.postgrest.rpc(
                "app_review_detected_session",
                buildJsonObject {
                    put("p_id", d.id)
                    put("p_confirmed", confirmed)
                },
            )
            true
        }.getOrDefault(false)

    /**
     * The patient's own completed sessions, newest first.
     *
     * This read did not exist until 2026-08-19, and its absence was a real
     * hole: the app could *write* an `exercise_sessions` row three ways — a
     * hand-logged session, a finished live strap session, or a confirmed
     * detection — and had **no surface that read one back.** Confirming "yes,
     * that was my exercise" moves the detection out of `review = 'new'`, which
     * is the only filter the Exercise screen applied, so the card vanished and
     * the session it created appeared nowhere. The patient's own effort became
     * invisible to them at the moment they acknowledged it.
     *
     * Deliberately does NOT carry `activity_class`. That label is a movement
     * classification for a clinician reading a wear; a patient is not the
     * audience for a model's opinion of what they were doing — the same
     * reasoning that keeps screening bands off the wellbeing screen.
     */
    suspend fun recentSessions(limit: Long = 15): List<ExerciseSessionRow> {
        val pid = appUserId() ?: return emptyList()
        return runCatching {
            Supa.client.from("exercise_sessions")
                .select(
                    Columns.raw(
                        "id, recorded_at, duration_min, heart_rate_avg, " +
                            "heart_rate_max, rpe, device_source, notes",
                    ),
                ) {
                    filter { eq("patient_id", pid) }
                    order("recorded_at", Order.DESCENDING)
                    limit(limit)
                }
                .decodeList<ExerciseSessionRow>()
        }.getOrElse { emptyList() }
    }

    /**
     * Tests the doctor has assigned that the patient has not done yet.
     *
     * "Assigned" lives in `rehab_functional_tests` (programme-scoped) and "done"
     * lives in `functional_test_reports` (patient-scoped), with no link between
     * a specific assignment and a specific result. So completion is matched on
     * `test_id`: if a report exists for that test type, the assignment is
     * treated as met. That is deliberately generous, because nagging a patient
     * to repeat something they already did is the worse error of the two.
     */
    suspend fun outstandingTests(): List<AssignedTest> {
        val assigned = assignedTests()
        if (assigned.isEmpty()) return emptyList()
        val pid = appUserId() ?: return assigned
        val done = runCatching {
            Supa.client.from("functional_test_reports")
                .select(Columns.raw("test_id")) { filter { eq("patient_id", pid) } }
                .decodeList<DoneTestId>()
                .mapNotNull { it.test_id }
                .toSet()
        }.getOrElse {
            // Could not find out what was already done. Show nothing rather than
            // tell a patient to redo every test they have ever completed.
            return emptyList()
        }
        return assigned.filter { it.test_id != null && it.test_id !in done }
    }

    /** Withdrawal. Writes a revocation timestamp — never deletes the row, because
     *  the record is also the evidence that earlier collection was lawful. */
    suspend fun revokeConsent(scope: String = SCOPE_CONTINUOUS): Boolean =
        runCatching {
            Supa.client.postgrest.rpc("app_revoke_consent", buildJsonObject { put("p_scope", scope) })
            true
        }.getOrDefault(false)
}

@Serializable
private data class ConsentRow(val id: Long, val revoked_at: String? = null)

@Serializable
private data class IdRow(val id: Long)

@Serializable
private data class BandRow(val instrument: String, val min_score: Int, val max_score: Int, val label: String)

@Serializable
data class AssessmentRow(
    val id: Long,
    val instrument: String,
    val total_score: Int? = null,
    val max_score: Int? = null,
    val complete: Boolean = false,
    val safety_flag: Boolean = false,
    val recorded_at: String,
)

@Serializable
data class EducationModule(
    val id: Int,
    val slug: String,
    val title: String,
    val title_bn: String? = null,
    val body: String,
    val body_bn: String? = null,
    val category: String? = null,
    val sort_order: Int = 0,
)

@Serializable
private data class EducationProgressRow(val module_id: Int)

/**
 * One automatically detected stretch of activity (Block 3.11).
 *
 * [rule] is NOT decoration — it is what makes the detection reviewable. A
 * patient asked "was this your rehab session?" deserves to see why we asked, and
 * the schema enforces the same thing with a NOT NULL + non-blank CHECK.
 *
 * [hrr_bpm] is null far more often than not. That means the recovery window was
 * unusable — the patient did not actually stop — and never that recovery was
 * poor. Any surface showing this must not render a null as a low number.
 */
@Serializable
data class DetectedSession(
    val id: Long,
    val session_id: String? = null,
    val started_at: String,
    val ended_at: String,
    val duration_min: Int,
    val hr_mean: Int? = null,
    val hr_peak: Int? = null,
    val mean_activity: Double? = null,
    val hrr_bpm: Int? = null,
    val hrr_window_s: Int? = null,
    val rule: String,
    val hrr_rule: String? = null,
    val review: String = "new",
    val exercise_session_id: Int? = null,
)

/** Just the test ids a patient already has results for. */
@Serializable
private data class DoneTestId(val test_id: Int? = null)

/**
 * One completed session as the patient's own history shows it.
 *
 * Descriptive fields only. No `activity_class`: that label is a movement
 * classification written for a clinician reading a wear, and a patient is not
 * the audience for a model's opinion of what they were doing.
 */
@Serializable
data class ExerciseSessionRow(
    val id: Int,
    val recorded_at: String,
    val duration_min: Int? = null,
    val heart_rate_avg: Int? = null,
    val heart_rate_max: Int? = null,
    val rpe: Int? = null,
    val device_source: String? = null,
    val notes: String? = null,
)

