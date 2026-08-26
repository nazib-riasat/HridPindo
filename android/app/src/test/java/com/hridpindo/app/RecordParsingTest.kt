package com.hridpindo.app

import com.hridpindo.app.data.ParsedDoc
import com.hridpindo.app.data.ParsedLab
import com.hridpindo.app.data.ParsedVitals
import com.hridpindo.app.data.RecordParsing
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the OCR-parse → apply mapping (mirrors the web `parsing.js`). The
 * lab-name → column mapping and the vitals/labs JSON builders are exactly the
 * kind of logic that drifts silently, so they are pinned here. Mirrors the
 * web behaviour so the two platforms can't diverge unnoticed.
 */
class RecordParsingTest {

    // ── mapLabColumn: specific names win over the generic "cholesterol" ──────

    @Test
    fun mapLabColumn_specificBeforeGeneric() {
        assertEquals("ldl", RecordParsing.mapLabColumn("LDL Cholesterol"))
        assertEquals("hdl", RecordParsing.mapLabColumn("HDL-C"))
        assertEquals("total_cholesterol", RecordParsing.mapLabColumn("Total Cholesterol"))
        assertEquals("total_cholesterol", RecordParsing.mapLabColumn("Cholesterol"))
        assertEquals("triglycerides", RecordParsing.mapLabColumn("Triglycerides"))
        assertEquals("creatinine", RecordParsing.mapLabColumn("Serum Creatinine"))
    }

    @Test
    fun mapLabColumn_hemoglobinAndGlucoseVariants() {
        assertEquals("hemoglobin", RecordParsing.mapLabColumn("Hemoglobin"))
        assertEquals("hemoglobin", RecordParsing.mapLabColumn("Haemoglobin"))
        assertEquals("hemoglobin", RecordParsing.mapLabColumn("HGB"))
        assertEquals("hemoglobin", RecordParsing.mapLabColumn("Hb"))
        assertEquals("blood_glucose", RecordParsing.mapLabColumn("Fasting Blood Glucose"))
        assertEquals("blood_glucose", RecordParsing.mapLabColumn("FBS"))
        assertEquals("blood_glucose", RecordParsing.mapLabColumn("Glucose"))
    }

    @Test
    fun mapLabColumn_unknownAndNull() {
        assertNull(RecordParsing.mapLabColumn("Sodium"))
        assertNull(RecordParsing.mapLabColumn("HbA1c %")) // not a glucose mg/dL column
        assertNull(RecordParsing.mapLabColumn(""))
        assertNull(RecordParsing.mapLabColumn(null))
    }

    // ── firstNumber / valueText ──────────────────────────────────────────────

    @Test
    fun firstNumber_extractsLeadingNumber() {
        assertEquals(180.0, RecordParsing.firstNumber("180 mg/dL")!!, 1e-9)
        assertEquals(12.5, RecordParsing.firstNumber("12.5")!!, 1e-9)
        assertEquals(-3.0, RecordParsing.firstNumber("-3 units")!!, 1e-9)
        assertNull(RecordParsing.firstNumber("no number here"))
        assertNull(RecordParsing.firstNumber(null))
    }

    @Test
    fun valueText_handlesNumberAndStringPrimitives() {
        assertEquals("180", RecordParsing.valueText(JsonPrimitive(180)))
        assertEquals("99 mg/dL", RecordParsing.valueText(JsonPrimitive("99 mg/dL")))
        assertNull(RecordParsing.valueText(null))
    }

    // ── detectedVitalCols ────────────────────────────────────────────────────

    @Test
    fun detectedVitalCols_onlyPresentVitals() {
        val doc = ParsedDoc(vitals = ParsedVitals(heart_rate_bpm = 75.0, spo2_percent = 98.0))
        assertEquals(setOf("heart_rate", "o2_saturation"), RecordParsing.detectedVitalCols(doc))
        assertTrue(RecordParsing.detectedVitalCols(ParsedDoc()).isEmpty())
    }

    // ── buildVitalsJson ──────────────────────────────────────────────────────

    @Test
    fun buildVitalsJson_onlySelectedColumnsPlusReportDate() {
        val doc = ParsedDoc(
            vitals = ParsedVitals(heart_rate_bpm = 75.0, systolic_bp_mmhg = 120.0, spo2_percent = 98.0),
            report_date = "2026-06-10",
        )
        val obj = RecordParsing.buildVitalsJson(doc, setOf("heart_rate", "o2_saturation"))!!
        assertEquals(75.0, obj["heart_rate"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(98.0, obj["o2_saturation"]!!.jsonPrimitive.double, 1e-9)
        assertFalse(obj.containsKey("systolic_bp")) // not in the selected set
        assertEquals("2026-06-10T12:00:00Z", obj["recorded_at"]!!.jsonPrimitive.content)
    }

    @Test
    fun buildVitalsJson_nullWhenNothingSelected() {
        val doc = ParsedDoc(vitals = ParsedVitals(heart_rate_bpm = 75.0))
        assertNull(RecordParsing.buildVitalsJson(doc, emptySet()))
    }

    @Test
    fun buildVitalsJson_ignoresMalformedReportDate() {
        val doc = ParsedDoc(vitals = ParsedVitals(heart_rate_bpm = 75.0), report_date = "June 10")
        val obj = RecordParsing.buildVitalsJson(doc, setOf("heart_rate"))!!
        assertFalse(obj.containsKey("recorded_at"))
    }

    // ── buildLabsJson ────────────────────────────────────────────────────────

    @Test
    fun buildLabsJson_mapsKnownColumnsAndKeepsUnmatchedInNotes() {
        val doc = ParsedDoc(
            lab_values = listOf(
                ParsedLab(name = "LDL Cholesterol", value = JsonPrimitive("130 mg/dL")),
                ParsedLab(name = "HDL", value = JsonPrimitive(45)),
                ParsedLab(name = "Fasting Glucose", value = JsonPrimitive("99")),
                ParsedLab(name = "Sodium", value = JsonPrimitive("140"), unit = "mmol/L", flag = "high"),
            ),
            report_date = "2026-06-10",
        )
        val obj = RecordParsing.buildLabsJson(doc)!!
        assertEquals(130.0, obj["ldl"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(45.0, obj["hdl"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(99.0, obj["blood_glucose"]!!.jsonPrimitive.double, 1e-9)
        assertFalse(obj.containsKey("total_cholesterol")) // none provided

        val notes = obj["notes"]!!.jsonPrimitive.content
        assertTrue(notes.startsWith("From AI document parse"))
        assertTrue(notes.contains("Sodium: 140 mmol/L (high)")) // unmatched value preserved

        assertEquals("2026-06-10T12:00:00Z", obj["tested_at"]!!.jsonPrimitive.content)
    }

    @Test
    fun buildLabsJson_nullWhenNoLabValues() {
        assertNull(RecordParsing.buildLabsJson(ParsedDoc()))
    }

    // ── recordPath / mapRecordType ───────────────────────────────────────────

    @Test
    fun recordPath_handlesPlainPathAndLegacyPublicUrl() {
        assertEquals("123/file.pdf", RecordParsing.recordPath("123/file.pdf"))
        assertEquals(
            "123/file.pdf",
            RecordParsing.recordPath("https://x.supabase.co/storage/v1/object/public/medical-reports/123/file.pdf"),
        )
    }

    @Test
    fun mapRecordType_knownTypesAndFallback() {
        assertEquals("Lab Report", RecordParsing.mapRecordType("lab_report"))
        assertEquals("Prescription", RecordParsing.mapRecordType("prescription"))
        assertEquals("Imaging", RecordParsing.mapRecordType("imaging"))
        assertEquals("Discharge Summary", RecordParsing.mapRecordType("discharge"))
        assertEquals("Uploaded Document", RecordParsing.mapRecordType("something_else"))
        assertEquals("Uploaded Document", RecordParsing.mapRecordType(null))
    }
}
