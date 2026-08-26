package com.hridpindo.app.data.ble

import kotlin.math.roundToInt

/**
 * Block 3.9b — **EDF+ export** for the research dataset (§7.5).
 *
 * ### Why a standard biosignal format instead of CSV
 * A dataset is a capstone deliverable in its own right, and "citable and reusable
 * by anyone else" is what makes it one. EDF+ is read by every ECG toolchain
 * (EDFbrowser, MNE-Python, `pyedflib`, and WFDB's own converters), so a third
 * party can open the recording without any code of ours. Ad-hoc CSV would make
 * the dataset technically complete and practically unusable — 8.4 M samples of
 * text per wear, with no header telling anyone the sampling rate or the units.
 *
 * ### Why EDF+ rather than WFDB
 * Both are legitimate (§7.5 names them together) and this remains the user's
 * call — but a default was needed to build against, so: **EDF+ is one
 * self-describing file** where WFDB is a header plus one or more binary files
 * that must travel together, and single-file artefacts survive being emailed,
 * uploaded and archived by non-specialists far better. WFDB tooling reads EDF
 * directly (`edf2mit`), so choosing EDF+ does not close the PhysioNet door.
 * The writer sits behind its own object, so swapping or adding WFDB later is
 * additive.
 *
 * ### The format, exactly as specified
 * EDF is fixed-width ASCII in the header and 16-bit little-endian integers in
 * the data — built here from the published specification (edfplus.info), not
 * from memory, because a header field off by one byte produces a file that
 * *opens* and shows the wrong times. Layout:
 *
 * ```
 * 256 bytes  general header
 * 256 bytes  per signal
 * then       data records: for each record, for each signal, ns × int16 LE
 * ```
 *
 * Physical→digital scaling is linear between the declared min/max pairs, which
 * is how a reader converts the integers back to microvolts.
 */
object EdfWriter {

    /** One channel in the file. */
    data class Signal(
        val label: String,            // e.g. "ECG" — EDF+ suggests "EEG Fpz-Cz" style; ours is a single chest lead
        val transducer: String,       // "dry textile electrode chest strap"
        val physicalDim: String,      // "uV"
        val physicalMin: Double,
        val physicalMax: Double,
        val digitalMin: Int = -32768,
        val digitalMax: Int = 32767,
        val prefiltering: String,     // what the device did to the signal, if known
        val samplesPerRecord: Int,    // = sample rate when the record duration is 1 s
        val samples: IntArray,        // physical units (µV / mg)
    )

    private const val HEADER_BYTES = 256

    /**
     * @param startDate `dd.mm.yy`
     * @param startTime `hh.mm.ss`
     * @param recordSeconds duration of one data record; 1 s is the conventional choice
     *   and makes samplesPerRecord equal the sampling rate, which is what every
     *   reader displays.
     */
    fun write(
        patientId: String,
        recordingId: String,
        startDate: String,
        startTime: String,
        signals: List<Signal>,
        recordSeconds: Int = 1,
    ): ByteArray {
        require(signals.isNotEmpty()) { "EDF needs at least one signal" }
        val records = signals.minOf { it.samples.size / it.samplesPerRecord }
        require(records > 0) { "not enough samples for one data record" }

        val ns = signals.size
        val headerSize = HEADER_BYTES * (ns + 1)
        val dataSize = records * signals.sumOf { it.samplesPerRecord } * 2
        val out = ByteArray(headerSize + dataSize)
        var o = 0

        fun ascii(text: String, width: Int) {
            // EDF pads with spaces and truncates — a longer field silently shifts
            // every subsequent one, so the truncation is deliberate and total.
            val s = text.take(width).padEnd(width, ' ')
            for (i in 0 until width) out[o + i] = s[i].code.toByte()
            o += width
        }

        // ── general header (256 B) ──
        ascii("0", 8)                                  // version
        ascii(patientId, 80)                           // local patient identification
        ascii(recordingId, 80)                         // local recording identification
        ascii(startDate, 8)
        ascii(startTime, 8)
        ascii(headerSize.toString(), 8)
        ascii("EDF+C", 44)                             // reserved: continuous recording
        ascii(records.toString(), 8)
        ascii(recordSeconds.toString(), 8)
        ascii(ns.toString(), 4)

        // ── per-signal header: every field is a full column across ALL signals
        //    before the next field begins. Interleaving them (label, transducer,
        //    label, transducer…) produces a file that looks right and reads wrong.
        signals.forEach { ascii(it.label, 16) }
        signals.forEach { ascii(it.transducer, 80) }
        signals.forEach { ascii(it.physicalDim, 8) }
        signals.forEach { ascii(fmtNum(it.physicalMin), 8) }
        signals.forEach { ascii(fmtNum(it.physicalMax), 8) }
        signals.forEach { ascii(it.digitalMin.toString(), 8) }
        signals.forEach { ascii(it.digitalMax.toString(), 8) }
        signals.forEach { ascii(it.prefiltering, 80) }
        signals.forEach { ascii(it.samplesPerRecord.toString(), 8) }
        signals.forEach { ascii("", 32) }              // reserved

        // ── data records ──
        for (r in 0 until records) {
            for (s in signals) {
                val scale = (s.digitalMax - s.digitalMin).toDouble() /
                    (s.physicalMax - s.physicalMin)
                for (i in 0 until s.samplesPerRecord) {
                    val v = s.samples[r * s.samplesPerRecord + i]
                    val digital = (((v - s.physicalMin) * scale) + s.digitalMin)
                        .roundToInt()
                        .coerceIn(s.digitalMin, s.digitalMax)
                    out[o] = (digital and 0xFF).toByte()
                    out[o + 1] = ((digital shr 8) and 0xFF).toByte()
                    o += 2
                }
            }
        }
        return out
    }

    /** EDF numeric fields are 8 ASCII characters; keep them short and unambiguous. */
    private fun fmtNum(v: Double): String {
        val asInt = v.roundToInt()
        return if (asInt.toDouble() == v) asInt.toString() else v.toString().take(8)
    }

    /** The ECG signal descriptor for our hardware — honest about what the lead is
     *  (§5.5: never presented as or beside a 12-lead layout). */
    fun ecgSignal(samples: IntArray, sampleRateHz: Int = 130): Signal = Signal(
        label = "ECG chest",
        transducer = "Polar H10 dry textile electrodes, single bipolar chest lead (approx Lead I)",
        physicalDim = "uV",
        physicalMin = -8388.0,
        physicalMax = 8388.0,
        prefiltering = "device internal filtering, unspecified by vendor",
        samplesPerRecord = sampleRateHz,
        samples = samples,
    )
}

/**
 * The **dataset datasheet** (§7.5): subjects, device, firmware, sampling
 * parameters, wear conditions, consent basis, known artefacts and the
 * analysis version that produced the derived columns.
 *
 * Generated with the export rather than written by hand, because a datasheet
 * that drifts from the data it describes is worse than none — and an ethics
 * committee's first question is how consent was obtained for each record
 * (§7.4). A dataset that cannot answer it is unpublishable regardless of how
 * good the signal is.
 */
object DatasetDatasheet {

    data class Release(
        val datasetName: String,
        val releasedOn: String,
        val subjects: Int,
        val sessions: Int,
        val totalHours: Double,
        val device: String,
        val firmware: String?,
        val ecgRateHz: Int,
        val accRateHz: Int,
        val accRangeG: Int,
        val analysisVersion: Int,
        val consentBasis: String,
        val participantRefs: List<String>,
        val meanArtefactPct: Double?,
        val knownIssues: List<String> = emptyList(),
    )

    fun markdown(r: Release): String = buildString {
        appendLine("# ${r.datasetName}")
        appendLine()
        appendLine("Released ${r.releasedOn} · analysis version ${r.analysisVersion}")
        appendLine()
        appendLine("## What this is")
        appendLine("Continuous cardiac recordings from a chest strap, collected with the HridPindo")
        appendLine("cardiac-rehabilitation platform. **Wellness-grade, not diagnostic.** The signal is")
        appendLine("captured and described; it is never interpreted, and no recording here carries a")
        appendLine("clinical label of any kind.")
        appendLine()
        appendLine("## Contents")
        appendLine("| | |")
        appendLine("|---|---|")
        appendLine("| Subjects | ${r.subjects} |")
        appendLine("| Sessions | ${r.sessions} |")
        appendLine("| Total wear time | ${fmtHours(r.totalHours)} h |")
        appendLine("| Device | ${r.device}${r.firmware?.let { " (firmware $it)" } ?: ""} |")
        appendLine("| ECG | ${r.ecgRateHz} Hz, 3-byte signed µV, single bipolar chest lead |")
        appendLine("| Accelerometer | ${r.accRateHz} Hz, ±${r.accRangeG} g, tri-axial, mg |")
        appendLine("| R-R intervals | beat-to-beat, 1/1024 s resolution, ms in export |")
        r.meanArtefactPct?.let { appendLine("| Mean beats corrected as artefact | ${fmtPct(it)}% |") }
        appendLine()
        appendLine("## Files")
        appendLine("- `*.edf` — EDF+ recordings (ECG, and accelerometer where captured).")
        appendLine("- `*_rr.csv` — beat-to-beat intervals in milliseconds, one per row.")
        appendLine("- `*_minutes.csv` — per-minute derived features.")
        appendLine()
        appendLine("## Consent basis")
        appendLine(r.consentBasis)
        if (r.participantRefs.isNotEmpty()) {
            appendLine()
            appendLine("Participant references: ${r.participantRefs.joinToString(", ")}")
        }
        appendLine()
        appendLine("## Known limitations")
        appendLine("- Sample size is small; this is a data-collection pipeline and a pilot-scale")
        appendLine("  sanity check, not a cohort from which anything generalises.")
        appendLine("- A single chest lead cannot be read as a 12-lead ECG.")
        appendLine("- Derived columns come from analysis version ${r.analysisVersion}; re-running a")
        appendLine("  later version over the same recordings will produce a different generation")
        appendLine("  rather than overwriting these.")
        r.knownIssues.forEach { appendLine("- $it") }
    }

    private fun fmtHours(h: Double): String = ((h * 10).roundToInt() / 10.0).toString()
    private fun fmtPct(p: Double): String = ((p * 10).roundToInt() / 10.0).toString()
}
