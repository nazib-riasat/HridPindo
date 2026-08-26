package com.hridpindo.app.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Mapping helpers for the AI document-parse → approve → apply flow, mirroring
 * the web `src/lib/parsing.js`. Recognised vitals/labs are turned into the
 * column-keyed JSON objects that `apply_parsed_record` writes to `vitals` /
 * `lab_results`. Kept pure (no Android deps) so it stays unit-testable.
 */
object RecordParsing {

    /** OCR vital → vitals column, with a display label/unit and a typed accessor. */
    class VitalField(
        val col: String,
        val label: String,
        val unit: String,
        val get: (ParsedVitals) -> Double?,
    )

    val VITAL_FIELDS = listOf(
        VitalField("heart_rate", "Heart Rate", "bpm") { it.heart_rate_bpm },
        VitalField("systolic_bp", "Systolic BP", "mmHg") { it.systolic_bp_mmhg },
        VitalField("diastolic_bp", "Diastolic BP", "mmHg") { it.diastolic_bp_mmhg },
        VitalField("o2_saturation", "SpO₂", "%") { it.spo2_percent },
        VitalField("respiratory_rate", "Respiratory Rate", "/min") { it.respiratory_rate },
        VitalField("blood_glucose", "Blood Glucose", "mg/dL") { it.blood_glucose_mgdl },
        VitalField("weight", "Weight", "kg") { it.weight_kg },
        VitalField("temperature", "Temperature", "°C") { it.temperature_c },
        VitalField("hrv", "HRV", "ms") { it.hrv_ms },
    )

    /** Columns the recent-labs / lab_results write recognises (name → column). */
    fun mapLabColumn(name: String?): String? {
        val n = name?.lowercase()?.trim() ?: return null
        return when {
            Regex("ldl").containsMatchIn(n) -> "ldl"
            Regex("hdl").containsMatchIn(n) -> "hdl"
            Regex("triglyceride").containsMatchIn(n) -> "triglycerides"
            Regex("creatinine").containsMatchIn(n) -> "creatinine"
            Regex("ha?emoglobin|hgb").containsMatchIn(n) || n == "hb" -> "hemoglobin"
            Regex("glucose|blood sugar|\\bfbs\\b|\\brbs\\b").containsMatchIn(n) -> "blood_glucose"
            Regex("total\\s*cholesterol").containsMatchIn(n) || n == "cholesterol" -> "total_cholesterol"
            else -> null
        }
    }

    fun valueText(e: JsonElement?): String? =
        e?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

    fun firstNumber(s: String?): Double? =
        s?.let { Regex("-?\\d+(\\.\\d+)?").find(it)?.value?.toDoubleOrNull() }

    private fun reportDateIso(d: String?): String? =
        d?.takeIf { Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(it) }?.let { "${it}T12:00:00Z" }

    /** Storage path from a stored file_url (handles legacy public URLs too). */
    fun recordPath(fileUrl: String): String {
        val marker = "/medical-reports/"
        val idx = fileUrl.indexOf(marker)
        return if (idx >= 0) fileUrl.substring(idx + marker.length) else fileUrl
    }

    /** Vital columns present in the parse (for the default "all checked" state). */
    fun detectedVitalCols(doc: ParsedDoc): Set<String> {
        val v = doc.vitals ?: return emptySet()
        return VITAL_FIELDS.filter { it.get(v) != null }.map { it.col }.toSet()
    }

    /** Column-keyed vitals object for apply_parsed_record (only `selected` cols). */
    fun buildVitalsJson(doc: ParsedDoc, selected: Set<String>): JsonObject? {
        val v = doc.vitals ?: return null
        val pairs = VITAL_FIELDS
            .filter { it.col in selected }
            .mapNotNull { f -> f.get(v)?.let { f.col to it } }
        if (pairs.isEmpty()) return null
        return buildJsonObject {
            pairs.forEach { (k, value) -> put(k, value) }
            reportDateIso(doc.report_date)?.let { put("recorded_at", it) }
        }
    }

    /** Column-keyed labs object; unmatched values preserved in `notes`. */
    fun buildLabsJson(doc: ParsedDoc): JsonObject? {
        if (doc.lab_values.isEmpty()) return null
        val cols = linkedMapOf<String, Double>()
        val unmatched = mutableListOf<String>()
        for (l in doc.lab_values) {
            val col = mapLabColumn(l.name)
            val num = firstNumber(valueText(l.value))
            if (col != null && num != null && !cols.containsKey(col)) {
                cols[col] = num
            } else {
                val flag = l.flag?.takeIf { it != "normal" }?.let { " ($it)" } ?: ""
                unmatched.add("${l.name ?: "?"}: ${valueText(l.value) ?: "?"}${l.unit?.let { " $it" } ?: ""}$flag")
            }
        }
        val notes = buildString {
            append("From AI document parse")
            if (unmatched.isNotEmpty()) append(" — ").append(unmatched.joinToString("; "))
        }
        return buildJsonObject {
            cols.forEach { (k, value) -> put(k, value) }
            put("notes", notes)
            reportDateIso(doc.report_date)?.let { put("tested_at", it) }
        }
    }

    fun mapRecordType(docType: String?): String = when (docType?.lowercase()) {
        "lab_report" -> "Lab Report"
        "prescription" -> "Prescription"
        "imaging" -> "Imaging"
        "discharge" -> "Discharge Summary"
        else -> "Uploaded Document"
    }
}
