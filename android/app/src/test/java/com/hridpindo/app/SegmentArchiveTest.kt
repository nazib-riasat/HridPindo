package com.hridpindo.app

import com.hridpindo.app.data.Tuning
import com.hridpindo.app.data.ble.ArchiveRetention
import com.hridpindo.app.data.ble.HRV_ANALYSIS_VERSION
import com.hridpindo.app.data.ble.HrRollup
import com.hridpindo.app.data.ble.MinuteRollup
import com.hridpindo.app.data.ble.RrBlob
import com.hridpindo.app.data.ble.SegmentDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Block 3.5 (patient archive) + 3.6 (the "worth a look" list). */
class SegmentArchiveTest {

    private val minute = HrRollup.MINUTE_MS
    private val base = minute * 1000

    private fun rollup(i: Long, min: Int, max: Int, quality: Double = 1.0) = MinuteRollup(
        minuteStartMs = base + i * minute,
        hrMin = min, hrMean = (min + max) / 2.0, hrMax = max,
        beatCount = 60, rmssdMs = 10.0, artefactPct = 0.0, quality = quality,
    )

    // ── the claims-discipline guard ─────────────────────────────────────────

    /**
     * §6 is absolute: we capture, we never interpret. If a descriptor or rule
     * string ever acquires a diagnostic word, this fails — including via the AI
     * summary layer, which is handed these strings verbatim.
     */
    @Test
    fun no_descriptor_or_rule_contains_interpretive_language() {
        val banned = listOf(
            "af", "fibrillat", "arrhythmi", "abnormal", "ischaem", "ischem",
            "brady", "tachy", "pause", "block", "ectopic beat", "diagnos", "normal range",
        )
        val segments = SegmentDetector.all(
            rollups = (0L until 10L).map { rollup(it, 55 + it.toInt(), 90 + it.toInt()) },
            correctedRrMs = List(50) { 800.0 + it },
            startMs = base,
        )
        assertTrue("expected segments to test", segments.isNotEmpty())
        for (s in segments) {
            val text = "${s.descriptor} ${s.rule}".lowercase()
            for (w in banned) {
                // "af" would match inside other words; check it as a token.
                val hit = if (w == "af") text.split(Regex("\\W+")).contains("af") else text.contains(w)
                assertFalse("interpretive word '$w' in: $text", hit)
            }
        }
    }

    /** Every flag carries the rule that raised it — §6 requires it beside the flag. */
    @Test
    fun every_segment_names_the_rule_that_raised_it() {
        val segments = SegmentDetector.all(
            rollups = (0L until 8L).map { rollup(it, 60, 100) },
            correctedRrMs = List(30) { 800.0 },
            startMs = base,
        )
        assertTrue(segments.all { it.rule.isNotBlank() })
        // …and the rule says it is a ranking, so it cannot be read as "abnormal".
        assertTrue(segments.all { it.rule.contains("ranked within the wear") })
        assertTrue(segments.all { it.analysisVersion == HRV_ANALYSIS_VERSION })
    }

    // ── ranking, not thresholding ───────────────────────────────────────────

    @Test
    fun the_highest_heart_rate_minutes_are_ranked_out() {
        val rollups = listOf(
            rollup(0, 60, 90), rollup(1, 60, 150), rollup(2, 60, 95),
            rollup(3, 60, 140), rollup(4, 60, 80),
        )
        val top = SegmentDetector.fromRollups(rollups, topN = 2)
            .filter { it.descriptor == SegmentDetector.HIGHEST_HR }
        assertEquals(2, top.size)
        assertEquals(setOf(150.0, 140.0), top.map { it.value }.toSet())
    }

    /**
     * The reason ranking was chosen over thresholds: an entirely unremarkable
     * wear still produces a list. A threshold-triggered detector would return
     * nothing, and "no flags" reads as "nothing to see" rather than "nothing
     * exceeded a cut-point nobody has signed off".
     */
    @Test
    fun a_perfectly_ordinary_wear_still_yields_segments() {
        val flat = (0L until 10L).map { rollup(it, 68, 72) }
        val segments = SegmentDetector.fromRollups(flat, topN = 3)
        assertTrue(segments.any { it.descriptor == SegmentDetector.HIGHEST_HR })
        assertTrue(segments.any { it.descriptor == SegmentDetector.LOWEST_HR })
    }

    @Test
    fun low_coverage_minutes_are_surfaced_not_silently_dropped() {
        val rollups = listOf(
            rollup(0, 60, 90, quality = 1.0),
            rollup(1, 30, 200, quality = 0.1),   // implausible extremes, thin data
            rollup(2, 60, 92, quality = 1.0),
        )
        val segments = SegmentDetector.fromRollups(rollups, topN = 3)
        // The thin minute must not win the HR ranking…
        assertFalse(segments.any { it.descriptor == SegmentDetector.HIGHEST_HR && it.value == 200.0 })
        // …but it must appear as a coverage flag, or absence of findings would
        // read as absence of events.
        assertTrue(segments.any { it.descriptor == SegmentDetector.LOWEST_QUALITY && it.value == 0.1 })
    }

    @Test
    fun the_longest_intervals_are_ranked_from_the_beat_series() {
        val rr = listOf(800.0, 800.0, 1500.0, 800.0, 1200.0, 800.0)
        val longest = SegmentDetector.fromRrSeries(rr, startMs = base, topN = 2)
            .filter { it.descriptor == SegmentDetector.LONGEST_RR }
        assertEquals(2, longest.size)
        assertEquals(setOf(1500.0, 1200.0), longest.map { it.value }.toSet())
    }

    /** In an R-R series the intervals ARE the clock; segment times come from the
     *  cumulative sum, so a segment must land where the beat actually happened. */
    @Test
    fun segment_times_come_from_the_cumulative_sum_of_intervals() {
        val rr = listOf(1000.0, 1000.0, 1500.0)
        val seg = SegmentDetector.fromRrSeries(rr, startMs = 0L, topN = 1)
            .first { it.descriptor == SegmentDetector.LONGEST_RR }
        assertEquals(2000L, seg.tStartMs)   // after two 1000 ms beats
        assertEquals(3500L, seg.tEndMs)
    }

    @Test
    fun a_series_too_short_to_rank_produces_nothing() {
        assertTrue(SegmentDetector.fromRrSeries(listOf(800.0), base).isEmpty())
        assertTrue(SegmentDetector.fromRollups(emptyList()).isEmpty())
    }

    // ── R-R blob (the archive's core economy) ───────────────────────────────

    @Test
    fun the_blob_is_two_bytes_per_beat_and_round_trips() {
        val rr = listOf(800.0, 1000.5, 333.0, 2000.0)
        val blob = RrBlob.encode(rr)
        assertEquals(rr.size * 2, blob.size)
        assertEquals(listOf(800.0, 1001.0, 333.0, 2000.0), RrBlob.decode(blob))  // rounded to ms
    }

    /** §2.5's headline: ~75 000 beats per 18-h wear ≈ 150 KB. */
    @Test
    fun an_eighteen_hour_beat_series_is_about_one_hundred_fifty_kilobytes() {
        val beats = (70.0 * 60 * 18).toInt()      // 70 bpm × 18 h ≈ 75 600
        assertEquals(151_200, RrBlob.estimateBytes(beats))
    }

    @Test
    fun a_wild_value_is_clamped_rather_than_losing_the_archive_entry() {
        assertEquals(listOf(32_767.0, 0.0), RrBlob.decode(RrBlob.encode(listOf(99_999.0, -5.0))))
    }

    @Test
    fun beat_times_are_the_running_sum_so_no_time_column_is_needed() {
        val times = RrBlob.beatTimesMs(listOf(800.0, 800.0, 1000.0), startMs = 10_000L)
        assertEquals(listOf(10_800L, 11_600L, 12_600L), times.toList())
    }

    // ── retention ───────────────────────────────────────────────────────────

    private val now = 1_800_000_000_000L
    private val gb = 1024L * 1024 * 1024

    @Test
    fun with_space_to_spare_both_windows_are_full_length() {
        val p = ArchiveRetention.plan(now, freeBytes = 8 * gb)
        assertFalse(p.rawWindowShortened)
        assertEquals(Tuning.ARCHIVE_RAW_DAYS, p.effectiveRawDays)
        assertEquals(now - 14 * 86_400_000L, p.pruneRawBeforeMs)
        assertEquals(now - 6 * 30L * 86_400_000L, p.pruneRecordBeforeMs)
    }

    /**
     * Under pressure the RAW window shrinks and the six-month record does not.
     * Deleting raw never erases a finding — features and events were computed
     * before the prune — so raw is always the cheap sacrifice.
     */
    @Test
    fun storage_pressure_shrinks_raw_and_never_the_record() {
        val roomy = ArchiveRetention.plan(now, freeBytes = 8 * gb)
        val tight = ArchiveRetention.plan(now, freeBytes = 200L * 1024 * 1024)
        assertTrue(tight.rawWindowShortened)
        assertTrue(tight.effectiveRawDays < roomy.effectiveRawDays)
        assertEquals(roomy.pruneRecordBeforeMs, tight.pruneRecordBeforeMs)   // untouched
    }

    @Test
    fun the_raw_window_never_shrinks_below_one_day() {
        val p = ArchiveRetention.plan(now, freeBytes = 0L)
        assertEquals(Tuning.ARCHIVE_RAW_MIN_DAYS, p.effectiveRawDays)
    }

    /** §2.5: six months of record is ~100 MB and fits anywhere. */
    @Test
    fun six_months_of_record_fits_in_about_a_hundred_megabytes() {
        val bytes = ArchiveRetention.estimateRecordBytes(days = 180, hoursPerDay = 18.0)
        val mb = bytes / 1_000_000.0
        assertTrue("expected ~100 MB, got $mb MB", mb in 30.0..160.0)
    }
}
