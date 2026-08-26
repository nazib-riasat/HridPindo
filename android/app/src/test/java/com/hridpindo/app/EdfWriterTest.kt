package com.hridpindo.app

import com.hridpindo.app.data.ble.DatasetDatasheet
import com.hridpindo.app.data.ble.EdfWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Block 3.9b — EDF+ export.
 *
 * EDF is fixed-width ASCII: a field one byte wide in the wrong place shifts every
 * field after it, and the file still *opens* — showing wrong times, wrong rates
 * or wrong units. So these tests assert byte offsets against the published
 * specification rather than round-tripping through our own reader, which would
 * only prove we are self-consistent.
 */
class EdfWriterTest {

    private fun field(bytes: ByteArray, offset: Int, width: Int): String =
        String(bytes, offset, width, Charsets.US_ASCII).trim()

    private fun sample(n: Int, rate: Int = 130) =
        EdfWriter.ecgSignal(IntArray(n) { (it % 100) * 10 }, rate)

    @Test
    fun the_general_header_lands_on_the_specified_byte_offsets() {
        val edf = EdfWriter.write(
            patientId = "self",
            recordingId = "wear 1",
            startDate = "26.07.26",
            startTime = "09.30.00",
            signals = listOf(sample(130 * 5)),
        )
        assertEquals("0", field(edf, 0, 8))            // version
        assertEquals("self", field(edf, 8, 80))        // patient id
        assertEquals("wear 1", field(edf, 88, 80))     // recording id
        assertEquals("26.07.26", field(edf, 168, 8))
        assertEquals("09.30.00", field(edf, 176, 8))
        assertEquals("512", field(edf, 184, 8))        // header bytes: 256 × (1 signal + 1)
        assertEquals("EDF+C", field(edf, 192, 44))     // continuous recording
        assertEquals("5", field(edf, 236, 8))          // 5 one-second records
        assertEquals("1", field(edf, 244, 8))          // record duration
        assertEquals("1", field(edf, 252, 4))          // signal count
    }

    @Test
    fun the_signal_header_describes_the_lead_honestly() {
        val edf = EdfWriter.write("self", "wear", "26.07.26", "09.30.00", listOf(sample(130)))
        assertEquals("ECG chest", field(edf, 256, 16))
        val transducer = field(edf, 256 + 16, 80)
        assertTrue(transducer.contains("single bipolar chest lead"))
        assertTrue(transducer.contains("dry textile"))
        // Never described as, or alongside, a 12-lead layout (§5.5).
        assertFalse(transducer.lowercase().contains("12-lead"))
        assertEquals("uV", field(edf, 256 + 96, 8))
        assertEquals("130", field(edf, 256 + 216, 8))  // samples per record = rate
    }

    /**
     * Every field is a full column across ALL signals before the next field
     * begins. Interleaving them per-signal is the classic EDF mistake and
     * produces a file that opens and reads wrong.
     */
    @Test
    fun multi_signal_headers_are_column_major_not_interleaved() {
        val acc = EdfWriter.Signal(
            label = "ACC x", transducer = "accelerometer", physicalDim = "mg",
            physicalMin = -4000.0, physicalMax = 4000.0,
            prefiltering = "none", samplesPerRecord = 25, samples = IntArray(50),
        )
        val edf = EdfWriter.write("self", "wear", "26.07.26", "09.30.00", listOf(sample(260), acc))
        // Two labels back to back, THEN the transducers.
        assertEquals("ECG chest", field(edf, 256, 16))
        assertEquals("ACC x", field(edf, 256 + 16, 16))
        assertTrue(field(edf, 256 + 32, 80).contains("Polar H10"))
        assertEquals("accelerometer", field(edf, 256 + 112, 80))
        assertEquals("768", field(edf, 184, 8))         // 256 × 3
        assertEquals("2", field(edf, 252, 4))
    }

    @Test
    fun samples_are_scaled_linearly_and_stored_as_int16_little_endian() {
        val sig = EdfWriter.Signal(
            label = "TEST", transducer = "t", physicalDim = "uV",
            physicalMin = -1000.0, physicalMax = 1000.0,
            digitalMin = -32768, digitalMax = 32767,
            prefiltering = "none", samplesPerRecord = 2,
            samples = intArrayOf(-1000, 1000),
        )
        val edf = EdfWriter.write("p", "r", "26.07.26", "09.30.00", listOf(sig))
        val data = 256 * 2
        fun int16(off: Int): Int =
            ((edf[off].toInt() and 0xFF) or ((edf[off + 1].toInt() and 0xFF) shl 8)).toShort().toInt()
        assertEquals(-32768, int16(data))          // physical min → digital min
        assertEquals(32767, int16(data + 2))       // physical max → digital max
    }

    @Test
    fun a_midpoint_value_lands_near_digital_zero() {
        val sig = EdfWriter.Signal(
            label = "TEST", transducer = "t", physicalDim = "uV",
            physicalMin = -1000.0, physicalMax = 1000.0,
            prefiltering = "none", samplesPerRecord = 1, samples = intArrayOf(0),
        )
        val edf = EdfWriter.write("p", "r", "26.07.26", "09.30.00", listOf(sig))
        val off = 256 * 2
        val v = ((edf[off].toInt() and 0xFF) or ((edf[off + 1].toInt() and 0xFF) shl 8)).toShort().toInt()
        assertTrue("expected ≈0, got $v", abs(v) <= 1)
    }

    @Test
    fun the_file_length_is_exactly_header_plus_records() {
        val edf = EdfWriter.write("self", "wear", "26.07.26", "09.30.00", listOf(sample(130 * 3)))
        assertEquals(256 * 2 + 3 * 130 * 2, edf.size)
    }

    @Test
    fun a_partial_final_record_is_dropped_rather_than_padded_with_silence() {
        // 130 Hz with 200 samples = one whole second plus a fragment. Padding the
        // fragment with zeros would invent signal that was never recorded.
        val edf = EdfWriter.write("self", "wear", "26.07.26", "09.30.00", listOf(sample(200)))
        assertEquals("1", field(edf, 236, 8))
        assertEquals(256 * 2 + 130 * 2, edf.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun too_few_samples_for_one_record_is_refused() {
        EdfWriter.write("self", "wear", "26.07.26", "09.30.00", listOf(sample(10)))
    }

    // ── datasheet ───────────────────────────────────────────────────────────

    private val release = DatasetDatasheet.Release(
        datasetName = "HridPindo pilot strap recordings",
        releasedOn = "2026-07-26",
        subjects = 1, sessions = 4, totalHours = 12.25,
        device = "Polar H10 1C3E5331", firmware = "5.0.5",
        ecgRateHz = 130, accRateHz = 25, accRangeG = 4,
        analysisVersion = 1,
        consentBasis = "Researcher's own wears (subject_ref = self) under RESEARCH_PROTOCOL.md.",
        participantRefs = emptyList(),
        meanArtefactPct = 1.34,
    )

    @Test
    fun the_datasheet_answers_the_questions_an_ethics_committee_asks_first() {
        val md = DatasetDatasheet.markdown(release)
        assertTrue(md.contains("Consent basis"))
        assertTrue(md.contains("RESEARCH_PROTOCOL.md"))
        assertTrue(md.contains("Polar H10 1C3E5331"))
        assertTrue(md.contains("firmware 5.0.5"))
        assertTrue(md.contains("analysis version 1"))
        assertTrue(md.contains("130 Hz"))
        assertTrue(md.contains("1.3%"))            // artefact rate travels with the data
    }

    /** The dataset must not claim more than it is (§6, §7.6). */
    @Test
    fun the_datasheet_states_the_limits_rather_than_implying_a_result() {
        val md = DatasetDatasheet.markdown(release).lowercase()
        assertTrue(md.contains("wellness-grade, not diagnostic"))
        assertTrue(md.contains("never interpreted"))
        assertTrue(md.contains("not a cohort from which anything generalises"))
        assertTrue(md.contains("cannot be read as a 12-lead"))
        for (w in listOf("arrhythmi", "fibrillat", "abnormal", "detects ", "diagnoses", "diagnostic device")) {
            assertFalse("interpretive claim '$w' in datasheet", md.contains(w))
        }
        // "diagnos" DOES appear — in "not diagnostic". Banning the substring
        // outright (my first attempt) failed on the disclaimer itself, which is
        // the opposite of the thing being guarded against: the word must be
        // present, negated. Assert that shape explicitly instead.
        assertTrue(md.contains("not diagnostic"))
        assertFalse(md.contains("is diagnostic"))
    }
}
