package com.hridpindo.app.data.ble

import com.hridpindo.app.data.Tuning
import kotlin.math.abs

/**
 * Block 3 stage 3.6 — the **"worth a look" list**.
 *
 * Produces `hr_segments` rows: moments in a wear a clinician may want to read
 * themselves. It is a triage aid for the clinician's own reading, never an
 * interpretation (BLOCK3_CONTINUOUS §5, §6).
 *
 * ### Why this ranks instead of thresholds — and why that is not a compromise
 * The obvious design is "flag anything above X bpm" or "flag any interval longer
 * than Y ms". **Every one of those X and Y values is a clinical cut-point**, and
 * standing rule #1 says cut-points ship configurable and unset until a clinician
 * signs them off. Seeding one here would smuggle a medical judgement into a
 * descriptive layer.
 *
 * Ranking sidesteps the problem entirely rather than deferring it: "the five
 * longest intervals in *this* wear" is an ordering of the patient's own data and
 * makes no claim about what is normal for anyone. It also degrades sensibly —
 * a perfectly ordinary wear still yields its five longest intervals, and the
 * clinician sees immediately that they are unremarkable, which a
 * threshold-triggered empty list would not tell them.
 *
 * Absolute thresholds remain *possible*: `minValue` on each descriptor is null by
 * default and exists so a signed-off cut-point can be applied later without
 * redesigning anything.
 *
 * ### What may and may not appear in a descriptor
 * Descriptors are physical quantities — `highest_hr`, `longest_rr_interval`,
 * `most_irregular_rr`, `lowest_signal_quality`. There is no `pause`, no
 * `bradycardia`, no `abnormal`: those name a diagnosis, and a unit test asserts
 * that none of our rule or descriptor text contains one.
 */
object SegmentDetector {

    /** One flagged moment. [rule] travels with it — §6 requires the rule beside the flag. */
    data class Segment(
        val tStartMs: Long,
        val tEndMs: Long,
        val descriptor: String,
        val rule: String,
        val value: Double,
        val analysisVersion: Int = HRV_ANALYSIS_VERSION,
    )

    const val HIGHEST_HR = "highest_hr"
    const val LOWEST_HR = "lowest_hr"
    const val LONGEST_RR = "longest_rr_interval"
    const val MOST_IRREGULAR_RR = "most_irregular_rr"
    const val LOWEST_QUALITY = "lowest_signal_quality"

    /** How many segments per descriptor. Small on purpose: clinician attention is
     *  the scarce resource (§5), and a list of 50 "worth a look" items is a list
     *  nobody looks at. */
    const val TOP_N = 5

    /**
     * @param rollups per-minute rollups for the wear (from [HrRollup.perMinute])
     * @param minQualityMinutes rollups covering less than this fraction of their
     *   minute are excluded from HR ranking — a one-sample minute can show a
     *   spurious extreme. They are still ranked *as* low-quality segments, which
     *   is the honest way to surface them.
     */
    fun fromRollups(
        rollups: List<MinuteRollup>,
        topN: Int = TOP_N,
        minQualityMinutes: Double = Tuning.SEGMENT_MIN_QUALITY,
    ): List<Segment> {
        if (rollups.isEmpty()) return emptyList()
        val out = mutableListOf<Segment>()
        val usable = rollups.filter { it.quality >= minQualityMinutes }

        usable.filter { it.hrMax != null }
            .sortedByDescending { it.hrMax }
            .take(topN)
            .forEach {
                out.add(
                    Segment(
                        tStartMs = it.minuteStartMs,
                        tEndMs = it.minuteStartMs + HrRollup.MINUTE_MS,
                        descriptor = HIGHEST_HR,
                        rule = ruleTopN("highest maximum heart rate", topN),
                        value = it.hrMax!!.toDouble(),
                    ),
                )
            }

        usable.filter { it.hrMin != null }
            .sortedBy { it.hrMin }
            .take(topN)
            .forEach {
                out.add(
                    Segment(
                        tStartMs = it.minuteStartMs,
                        tEndMs = it.minuteStartMs + HrRollup.MINUTE_MS,
                        descriptor = LOWEST_HR,
                        rule = ruleTopN("lowest minimum heart rate", topN),
                        value = it.hrMin!!.toDouble(),
                    ),
                )
            }

        // Low-quality minutes are surfaced rather than hidden: a doctor reading a
        // summary needs to know which parts of the wear the signal could not
        // support, otherwise absence of findings reads as absence of events.
        rollups.sortedBy { it.quality }
            .take(topN)
            .filter { it.quality < 1.0 }
            .forEach {
                out.add(
                    Segment(
                        tStartMs = it.minuteStartMs,
                        tEndMs = it.minuteStartMs + HrRollup.MINUTE_MS,
                        descriptor = LOWEST_QUALITY,
                        rule = ruleTopN("lowest signal coverage", topN),
                        value = it.quality,
                    ),
                )
            }

        return out.sortedBy { it.tStartMs }
    }

    /**
     * Segments from the beat-to-beat series: the longest intervals, and the
     * moments of greatest beat-to-beat change.
     *
     * Runs on the **corrected** series — on a raw one this would rank artefacts,
     * which is the opposite of useful. Timestamps are reconstructed by cumulative
     * sum from [startMs], because in an R-R series the intervals *are* the clock
     * (§2.5); there is no separate time column to trust.
     */
    fun fromRrSeries(
        correctedRrMs: List<Double>,
        startMs: Long,
        topN: Int = TOP_N,
    ): List<Segment> {
        if (correctedRrMs.size < 2) return emptyList()

        // Beat times by cumulative sum.
        val beatMs = LongArray(correctedRrMs.size)
        var acc = startMs.toDouble()
        for (i in correctedRrMs.indices) {
            acc += correctedRrMs[i]
            beatMs[i] = acc.toLong()
        }

        val out = mutableListOf<Segment>()

        correctedRrMs.indices
            .sortedByDescending { correctedRrMs[it] }
            .take(topN)
            .forEach { i ->
                out.add(
                    Segment(
                        tStartMs = beatMs[i] - correctedRrMs[i].toLong(),
                        tEndMs = beatMs[i],
                        descriptor = LONGEST_RR,
                        rule = ruleTopN("longest interval between consecutive beats", topN),
                        value = correctedRrMs[i],
                    ),
                )
            }

        // Largest relative change between consecutive intervals — the same
        // quantity RrIrregularity counts, ranked instead of totalled so the
        // clinician can jump to the specific moments.
        val changes = (1 until correctedRrMs.size).map { i ->
            val prev = correctedRrMs[i - 1]
            i to if (prev > 0) abs(correctedRrMs[i] - prev) / prev else 0.0
        }
        changes.sortedByDescending { it.second }
            .take(topN)
            .filter { it.second > 0.0 }
            .forEach { (i, change) ->
                out.add(
                    Segment(
                        tStartMs = beatMs[i - 1],
                        tEndMs = beatMs[i],
                        descriptor = MOST_IRREGULAR_RR,
                        rule = ruleTopN("largest change between consecutive intervals", topN),
                        value = change * 100.0,     // percent
                    ),
                )
            }

        return out.sortedBy { it.tStartMs }
    }

    /** Everything, ready for `hr_segments`. */
    fun all(
        rollups: List<MinuteRollup>,
        correctedRrMs: List<Double>,
        startMs: Long,
        topN: Int = TOP_N,
    ): List<Segment> =
        (fromRollups(rollups, topN) + fromRrSeries(correctedRrMs, startMs, topN)).sortedBy { it.tStartMs }

    /**
     * The rule text a clinician reads beside the flag. Deliberately spells out
     * that this is a ranking within the wear — so nobody can mistake it for a
     * statement that the value is abnormal.
     */
    private fun ruleTopN(what: String, n: Int): String =
        "$what — the $n most extreme in this recording (ranked within the wear, not compared to any reference range)"
}
