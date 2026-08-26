package com.hridpindo.app.data.ble

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hridpindo.app.data.Supa
import com.hridpindo.app.data.cr.AmbulatoryClassifier
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import kotlin.math.roundToInt
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Offline-first sync of buffered strap sessions to Supabase (plan §4.1):
 * local SQLite → batched PostgREST upserts. Idempotent by construction —
 * hr_sessions carries a client-generated UUID PK and hr_samples a
 * (session_id, seq) PK, and every upload is upsert-ignore-duplicates, so a
 * retried batch can never double-insert. Session rows go first (samples FK
 * onto them). Runs when connectivity allows: a one-shot after each session
 * plus a periodic safety net.
 *
 * ⚠️ RLS: needs the `MIGRATION 2026-07-07` block (hr_sessions/hr_samples +
 * patient INSERT/SELECT policies) applied, or inserts bounce under anon.
 */
class HrSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // Not signed in → nothing to do (don't retry-spin).
        Supa.client.auth.currentUserOrNull() ?: return Result.success()
        val store = HrRecorder.store(applicationContext)
        val archive = runCatching { ArchiveStore(applicationContext) }.getOrNull()

        return try {
            // Recover sessions left open by a crash (no activity for 15+ min),
            // but never touch the one actively recording right now.
            if (HrRecorder.active.value == null) {
                store.closeStaleSessions(System.currentTimeMillis() - 15 * 60_000L)
            }

            // 1) Session rows first (samples reference them).
            for (s in store.unsyncedClosedSessions()) {
                if (HrRecorder.active.value?.uuid == s.uuid) continue
                val row = buildJsonObject {
                    put("id", s.uuid)
                    put("patient_id", s.patientId)
                    put("context", s.context)
                    put("device_name", s.deviceName)
                    put("device_source", s.deviceSource)
                    put("started_at", Instant.ofEpochMilli(s.startedMs).toString())
                    put("ended_at", s.endedMs?.let { Instant.ofEpochMilli(it).toString() })
                    put("sample_count", s.sampleCount)
                    put("hr_min", s.hrMin)
                    put("hr_avg", s.hrAvg)
                    put("hr_max", s.hrMax)
                    put("rr_count", s.rrCount)
                    put("hr_peak", s.hrPeak)
                    put("hrr_1min", s.hrr1Min)
                    put("target_low", s.targetLow)
                    put("target_high", s.targetHigh)
                    put("in_zone_sec", s.inZoneSec)
                    put("notes", s.notes)
                    put("continuous", s.continuous)
                }
                Supa.client.from("hr_sessions").upsert(row) {
                    onConflict = "id"
                    ignoreDuplicates = true
                }
                store.markSessionSynced(s.uuid)
            }

            // 2) Continuous wears are SUMMARISED, never uploaded per second.
            //    18 h of row-per-second is 64 800 rows (~1.4 GB per patient over six
            //    months) and would exhaust the free tier on the first patient
            //    (BLOCK3_CONTINUOUS §3.5). The database refuses those inserts too —
            //    the trigger added in MIGRATION 2026-07-25 (K) — so this is the app
            //    honouring a boundary the schema also enforces, not the only guard.
            for (uuid in store.continuousSessionsAwaitingSummary()) {
                if (HrRecorder.active.value?.uuid == uuid) continue
                uploadContinuousSummary(store, uuid, archive)
            }

            // 3) Sample batches for synced NON-continuous sessions (Block 2, unchanged).
            for (uuid in store.sessionsWithUnsyncedSamples()) {
                while (true) {
                    val batch = store.unsyncedSamples(uuid, BATCH)
                    if (batch.isEmpty()) break
                    val rows = batch.map { p ->
                        buildJsonObject {
                            put("session_id", uuid)
                            put("seq", p.seq)
                            put("t", Instant.ofEpochMilli(p.tMs).toString())
                            put("hr", p.hr)
                            p.rrMsJson?.let { put("rr_ms", Json.parseToJsonElement(it)) }
                        }
                    }
                    Supa.client.from("hr_samples").upsert(rows) {
                        onConflict = "session_id,seq"
                        ignoreDuplicates = true
                    }
                    store.markSamplesSynced(batch.map { it.id })
                }
            }

            // 4) Housekeeping: uploaded samples older than 7 days can go.
            store.pruneSyncedSamples(System.currentTimeMillis() - 7 * 86_400_000L)

            // 5) Retention (§2.5). Raw shrinks first and can shrink further under
            //    storage pressure; the six-month record is never touched early,
            //    because deleting raw never erases a finding but truncating the
            //    record cannot be undone.
            runCatching {
                val rawStore = PmdCapture.store(applicationContext)
                val plan = ArchiveRetention.plan(System.currentTimeMillis(), rawStore.freeBytes())
                rawStore.pruneOlderThan(plan.pruneRawBeforeMs)
                archive?.prune(plan)
            }
            // 6) A doctor's pull-on-demand request would otherwise wait for the
            //    raw worker's HOURLY Wi-Fi-only pass, with nothing telling the
            //    phone someone is waiting. HrSyncWorker runs far more often and on
            //    any connection, so it kicks the raw worker every successful pass.
            //    The raw worker exits in milliseconds when there is nothing to do,
            //    and the governor still refuses the expensive tiers off Wi-Fi —
            //    this changes WHEN the phone looks, never WHAT it is willing to send.
            runCatching { RawUploadWorker.enqueueNow(applicationContext) }

            _lastError.value = null
            _lastSyncMs.value = System.currentTimeMillis()
            Result.success()
        } catch (e: Exception) {
            // Offline or RLS not yet applied — data stays buffered; retry with backoff.
            // Publish the reason: swallowing it silently made the §8 offline check
            // undiagnosable ("it just didn't upload"), so the strap screen shows it.
            _lastError.value = e.message?.take(300) ?: e::class.simpleName ?: "Sync failed"
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    /**
     * Turns one continuous wear into `hr_minute_rollups` + one `hr_features` row,
     * then drops the per-second rows locally — they were never destined for the
     * server, and keeping them would grow the buffer without bound.
     *
     * Features go up FIRST and are independently retryable: §3.5 requires that the
     * doctor-facing summary lands even when the raw waveform never does, so a
     * failed raw upload must never hold a clinical summary hostage.
     */
    private suspend fun uploadContinuousSummary(store: HrSampleStore, uuid: String, archive: ArchiveStore?) {
        val ticks = store.allSamples(uuid)
        if (ticks.isEmpty()) { store.markSummarised(uuid); return }

        val offsetMin = TimeZone.getDefault().getOffset(ticks.first().tMs) / 60_000
        // Per-minute accelerometer counts for this wear, written during capture.
        // Empty when the strap streamed no usable accelerometer, which stays
        // distinct from "measured, and still" all the way to the database (C35).
        val activity = RawChunkStore(applicationContext).readActivityCounts(uuid)
        val summary = ContinuousSummary.build(uuid, ticks, offsetMin, activityByMinute = activity)

        summary.rollups.chunked(BATCH).forEach { chunk ->
            val rows = chunk.map { r ->
                buildJsonObject {
                    put("session_id", r.sessionId)
                    put("minute", Instant.ofEpochMilli(r.minuteStartMs).toString())
                    put("hr_min", r.hrMin)
                    put("hr_mean", r.hrMean)
                    put("hr_max", r.hrMax)
                    put("beat_count", r.beatCount)
                    put("rmssd", r.rmssd)
                    put("artefact_pct", r.artefactPct)
                    put("activity_counts", r.activityCounts)
                    put("posture", r.posture)
                    put("quality", r.quality)
                    put("analysis_version", r.analysisVersion)
                }
            }
            Supa.client.from("hr_minute_rollups").upsert(rows) {
                onConflict = "session_id,minute,analysis_version"
                ignoreDuplicates = true
            }
        }

        summary.features?.let { f ->
            Supa.client.from("hr_features").upsert(
                buildJsonObject {
                    put("session_id", f.sessionId)
                    put("window_start", Instant.ofEpochMilli(f.windowStartMs).toString())
                    put("window_sec", f.windowSec)
                    put("mean_hr", f.meanHr); put("min_hr", f.minHr); put("max_hr", f.maxHr)
                    put("sdnn", f.sdnn); put("rmssd", f.rmssd); put("pnn50", f.pnn50)
                    put("sd1", f.sd1); put("sd2", f.sd2)
                    put("nocturnal_hr", f.nocturnalHr); put("day_hr", f.dayHr)
                    put("night_start_hour", f.nightStartHour); put("night_end_hour", f.nightEndHour)
                    put("lowest_sustained_hr", f.lowestSustainedHr)
                    put("beat_count", f.beatCount)
                    put("artefact_pct", f.artefactPct)
                    put("analysis_version", f.analysisVersion)
                },
            ) {
                onConflict = "session_id,window_start,window_sec,analysis_version"
                ignoreDuplicates = true
            }
        }

        // ── 3.6: the "worth a look" list ────────────────────────────────
        // Ranked within the wear, each flag carrying its rule (§6). Computed here
        // rather than on the server because the phone already holds the corrected
        // series, and the server does no signal processing at all (§3.5).
        val cleaned = RrArtefact.clean(ticks.flatMap { it.rrMs })
        // Counts must be attached HERE too (defect C51). `HrRollup.perMinute` is the
        // raw producer and never sets `activityCounts` — that was defect C35, fixed
        // by attaching them inside `ContinuousSummary.build`. But this is a SECOND,
        // independent rollup list, built for the segment detector and the
        // detected-sessions path, and it bypassed the attach entirely.
        //
        // Consequence, seen in production data: every `detected_sessions` row wrote
        // the rate-only rule — "…for 2 minutes or more; movement not available" —
        // and `hrr_bpm` was NULL on every one, because `recovery()` cannot return
        // without a quiet level. The summary path had counts; the detection path
        // did not. Same shape as C35 itself: a second call site nobody noticed.
        val rollupsForSegments = ActivityCounts.attach(HrRollup.perMinute(ticks), activity)
        val segments = SegmentDetector.all(
            rollups = rollupsForSegments,
            correctedRrMs = cleaned.rrMs,
            startMs = ticks.first().tMs,
        )
        if (segments.isNotEmpty()) {
            Supa.client.from("hr_segments").upsert(
                segments.map { seg ->
                    buildJsonObject {
                        put("session_id", uuid)
                        put("t_start", Instant.ofEpochMilli(seg.tStartMs).toString())
                        put("t_end", Instant.ofEpochMilli(seg.tEndMs).toString())
                        put("descriptor", seg.descriptor)
                        put("rule", seg.rule)
                        put("value", seg.value)
                        put("analysis_version", seg.analysisVersion)
                    }
                },
            ) { ignoreDuplicates = true }
        }

        // ── Detected sessions (Block 3.11) ───────────────────────────────
        // What the patient used to press buttons for. Written to
        // `detected_sessions`, NOT to `exercise_sessions`: a detection means
        // "movement and a raised rate", while an exercise_sessions row means
        // "a prescribed rehab session was performed". Writing the first into the
        // table that means the second would inflate every adherence figure a
        // doctor reads, including the ones the AI summary quotes. Promotion
        // happens only on review.
        runCatching {
            val pid = com.hridpindo.app.data.PatientRepo.appUserId()
            if (pid != null) {
                val resting = WearInsights.restingHr(rollupsForSegments)
                val bouts = WearInsights.bouts(rollupsForSegments, resting?.bpm)
                if (bouts.isNotEmpty()) {
                    Supa.client.from("detected_sessions").upsert(
                        bouts.map { b ->
                            val hrr = WearInsights.recovery(rollupsForSegments, b)
                            buildJsonObject {
                                put("patient_id", pid)
                                put("session_id", uuid)
                                put("started_at", Instant.ofEpochMilli(b.startMs).toString())
                                put("ended_at", Instant.ofEpochMilli(b.endMs).toString())
                                put("duration_min", b.minutes)
                                b.meanHr?.let { put("hr_mean", it.roundToInt()) }
                                b.peakHr?.let { put("hr_peak", it) }
                                b.meanActivity?.let { put("mean_activity", it) }
                                // Absent when the window could not support one —
                                // null here means "not measurable", never "poor".
                                hrr?.let {
                                    put("hrr_bpm", it.dropBpm)
                                    put("hrr_window_s", it.windowSec)
                                    put("hrr_rule", it.rule)
                                }
                                put("rule", b.rule)
                                put("insights_version", WearInsights.INSIGHTS_VERSION)
                                // What KIND of activity, not merely that there was
                                // some. Null when the bout carried no minute with
                                // both movement and rate — no class rather than a
                                // default one, the same refusal the rest of this
                                // path makes.
                                AmbulatoryClassifier.classifyBout(
                                    rollupsForSegments, b.startMs, b.endMs, resting?.bpm ?: 0.0,
                                )?.let { k ->
                                    put("activity_class", if (k.ambulatory) "ambulatory" else "other")
                                    put("activity_confidence", k.probability)
                                    put("activity_rule", k.rule)
                                    put("classifier_version", AmbulatoryClassifier.MODEL_VERSION)
                                }
                            }
                        },
                    ) { ignoreDuplicates = true }
                    // Log the LABEL, not merely the count. Until 2026-08-19 this
                    // line said only how many bouts were found, so the one
                    // trained model in the product could not be observed on
                    // hardware at all — its output existed solely in a table
                    // whose only reader was a broken screen (C59/C61).
                    val labels = bouts.joinToString(", ") { b ->
                        val k = AmbulatoryClassifier.classifyBout(
                            rollupsForSegments, b.startMs, b.endMs, resting?.bpm ?: 0.0,
                        )
                        val mins = ((b.endMs - b.startMs) / 60_000L).toInt()
                        if (k == null) "${mins}min=unclassified"
                        else "${mins}min=${if (k.ambulatory) "ambulatory" else "other"}" +
                            " p=${(k.probability * 100).toInt()}%"
                    }
                    android.util.Log.i(
                        "HrSyncWorker",
                        "detected ${bouts.size} activity bout(s) in wear $uuid [$labels]",
                    )
                    // Ask while the memory is fresh. A week later the patient is
                    // guessing, and a guessed answer is worse than no answer
                    // because it looks like data.
                    runCatching { AutoWearNotices.activityDetected(applicationContext, bouts.size) }
                }

                // ── Rhythm screening (2026-08-07) ────────────────────────────
                // Screening PREDICTIONS from interval statistics, not diagnoses.
                // Uploaded for the clinician; the patient surface escalates only.
                val findings = com.hridpindo.app.data.cr.RhythmScreening.screen(cleaned.rrMs)
                if (pid != null && findings.isNotEmpty()) {
                    Supa.client.from("rhythm_findings").upsert(
                        findings.map { f ->
                            buildJsonObject {
                                put("patient_id", pid)
                                put("session_id", uuid)
                                put("code", f.code)
                                put("pattern", f.pattern)
                                f.suggests?.let { put("suggests", it) }
                                put("confidence", f.confidence)
                                put("rule", f.rule)
                                put("caveat", f.caveat)
                                put("screening_version", com.hridpindo.app.data.cr.RhythmScreening.SCREENING_VERSION)
                            }
                        },
                    ) { ignoreDuplicates = true }
                    android.util.Log.i("HrSyncWorker", "rhythm screen: ${findings.size} finding(s) in $uuid")
                }
            }
        }.onFailure {
            // A missing table (migration not yet run) must not fail the whole
            // sync — the rollups and features above are the load-bearing part.
            android.util.Log.w("HrSyncWorker", "could not upload detected sessions", it)
        }

        // ── Tier B: the full beat-to-beat series as one blob ─────────────
        // ~150 KB for an 18-hour wear, because the intervals are their own
        // timestamps (§2.5). It goes on ANY connection — the doctor's tachogram
        // and Poincaré plot need the whole series, and 75 000 beats as rows
        // would undo exactly what the per-minute rollups achieved.
        // Kept forever, unlike raw chunks (pruned at 7 days), so it is stored
        // under its own pointer rather than in hr_signal_chunks.
        runCatching {
            val pid = com.hridpindo.app.data.PatientRepo.appUserId()
            if (pid != null && cleaned.rrMs.isNotEmpty()) {
                val path = "$pid/$uuid/rr.bin"
                Supa.client.storage.from("hr-raw").upload(path, RrBlob.encode(cleaned.rrMs)) {
                    upsert = true
                }
                Supa.client.from("hr_sessions").update({
                    set("rr_blob_path", path)
                    set("rr_blob_beats", cleaned.rrMs.size)
                    set("artefact_pct", cleaned.artefactPct)
                    set("analysis_version", HRV_ANALYSIS_VERSION)
                }) { filter { eq("id", uuid) } }
            }
        }.onFailure {
            // Not fatal: the rollups and features are already up, so the doctor
            // still has the summary. The blob retries on the next pass.
            _lastError.value = "R-R series upload deferred: ${it.message?.take(120)}"
        }

        // ── 3.5: the patient's own encrypted six-month record ────────────
        // Written AFTER the upload and deliberately not allowed to fail the pass:
        // the server copy is what a doctor reads, so an archive problem must not
        // cost the clinical summary. It is reported instead (see ArchiveStore).
        archive?.writeWear(
            sessionId = uuid,
            startedMs = ticks.first().tMs,
            endedMs = ticks.last().tMs,
            rrMs = cleaned.rrMs,
            rollups = summary.rollups,
            segments = segments,
        )

        // Only now are the raw per-second rows expendable.
        store.markSummarised(uuid)
        store.deleteSamples(uuid)
    }

    companion object {
        private const val BATCH = 500

        /** Last sync failure (null = last attempt succeeded). Surfaced on DeviceScreen. */
        private val _lastError = MutableStateFlow<String?>(null)
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        /** Wall-clock time of the last fully successful drain, 0 if never. */
        private val _lastSyncMs = MutableStateFlow(0L)
        val lastSyncMs: StateFlow<Long> = _lastSyncMs.asStateFlow()

        /** One-shot push (after a session ends / on app start). */
        /** Fired when the patient opens the app. KEEP so returning to the app
         *  does not restart an upload that is already in flight. */
        fun enqueueOnAppOpen(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "hr-sync-open", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<HrSyncWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }

        fun enqueueNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "hr-sync-now", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<HrSyncWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build(),
            )
        }

        /** Periodic safety net so a phone that was offline eventually drains its buffer. */
        fun schedulePeriodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "hr-sync-periodic", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<HrSyncWorker>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }
    }
}
