package com.hridpindo.app.data.ble

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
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
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.hridpindo.app.data.SignalRequest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Block 3 stage 3.4b — raw upload, governed, plus the **pull-on-demand** loop.
 *
 * ### Why this is a separate worker from `HrSyncWorker`
 * BLOCK3_CONTINUOUS §3.5 requires that **features always land even when the raw
 * never does**. If both travelled in one job, a 25 MB waveform failing on a bad
 * connection would take the ~90 KB clinical summary down with it on every retry,
 * and the doctor would see nothing because the patient's phone could not finish
 * an upload they never asked for. Two workers, two retry lifetimes, one
 * guarantee: the summary is never hostage to the waveform.
 *
 * ### Why the cloud does not simply take everything
 * A wear is ~35 MB of raw. Keeping every wear for every patient is what makes
 * continuous monitoring unaffordable, and §2.5's answer is that the cloud holds
 * raw for **7 days** while the *phone* keeps the long archive. So this worker
 * uploads only what the governor permits, and beyond that only slices a
 * clinician actually asked for — which is also data minimisation under PDPO,
 * not merely a cost decision.
 */
class RawUploadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        Supa.client.auth.currentUserOrNull() ?: return Result.success()
        val patientId = com.hridpindo.app.data.PatientRepo.appUserId() ?: return Result.success()
        val store = PmdCapture.store(applicationContext)
        val net = networkState(applicationContext)

        return try {
            // Requests first: a clinician waiting on a slice outranks routine
            // backfill, and the slice is usually far smaller than a whole wear.
            val fulfilled = fulfilRequests(store, patientId, net)

            val uploaded = uploadPendingChunks(store, patientId, net)

            _lastError.value = null
            _lastRunMs.value = System.currentTimeMillis()
            _lastSummary.value = "requests: $fulfilled · chunks: $uploaded"
            Result.success()
        } catch (e: Exception) {
            // Publish the reason. A silent raw-upload failure is indistinguishable
            // from "the doctor's request is still travelling", which is exactly the
            // confusion C11 was about.
            _lastError.value = e.message?.take(300) ?: e::class.simpleName ?: "Raw upload failed"
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    // ── routine backfill, governed ──────────────────────────────────────────

    /**
     * Bulk upload of raw chunks, inside the Wi-Fi and charging window.
     *
     * ### Why this is not `UploadGovernor.allows(...)` (defect C63)
     * It used to be, and the effect was that this function could never upload
     * anything. `TIER_RAW` is declared `onRequestOnly = true`, and `allows()`
     * returns false for an unrequested tier before it looks at anything else, so
     * the loop below was unreachable from the day it was written. The comment
     * above it described a Wi-Fi and charging window that the tier flags did not
     * implement, and nothing failed, because a function that returns 0 looks
     * exactly like a function with nothing to do.
     *
     * `onRequestOnly` is still correct for what it governs: the full waveform
     * must never be pushed over a metered connection, because mobile data is
     * money the patient pays. That rule is about the NETWORK, so it is enforced
     * here against the network, explicitly, where it can be read.
     *
     * ### Why already-uploaded chunks are skipped by asking the server
     * The second half of C63: nothing marked a chunk as sent. `manifestEntries`
     * returns every chunk of a session every time, and `MAX_CHUNKS_PER_RUN`
     * returns early, so even a working version would have re-uploaded the same
     * first 120 chunks forever and never reached the 121st. Rather than invent
     * local upload state that can drift, the server is asked what it already
     * has. That is self-healing: a chunk deleted server-side is simply sent
     * again, and no local file can claim something the database cannot confirm.
     */
    private suspend fun uploadPendingChunks(store: RawChunkStore, patientId: Int, net: NetworkState): Int {
        if (!net.connected || !net.unmetered || !net.charging) return 0

        var count = 0
        for (dir in store.sessionDirs()) {
            val entries = store.manifestEntries(dir)
            if (entries.isEmpty()) continue
            // null = we could not find out. Skip the session rather than guess:
            // guessing "nothing is uploaded" would re-send the whole wear.
            val already = alreadyUploaded(entries.first().sessionId) ?: continue
            for (chunk in entries) {
                if ("${chunk.channel}:${chunk.chunkSeq}" in already) continue
                if (uploadChunk(dir, chunk, patientId)) count++
                if (count >= MAX_CHUNKS_PER_RUN) return count   // leave room for other work
            }
        }
        return count
    }

    /**
     * `channel:chunk_seq` keys the server already holds for this session, or
     * null when the question could not be answered. Null is not an empty set:
     * treating "could not ask" as "nothing uploaded" would push an entire wear
     * over the connection every time the check failed, which is the fail-open
     * shape this codebase has been bitten by before.
     */
    private suspend fun alreadyUploaded(sessionId: String): Set<String>? = runCatching {
        Supa.client.from("hr_signal_chunks")
            .select(Columns.raw("channel,chunk_seq")) { filter { eq("session_id", sessionId) } }
            .decodeList<UploadedChunkKey>()
            .map { "${it.channel}:${it.chunk_seq}" }
            .toSet()
    }.getOrElse {
        _lastError.value = "Could not check which chunks are already uploaded: ${it.message?.take(120)}"
        null
    }

    @kotlinx.serialization.Serializable
    private data class UploadedChunkKey(val channel: Int, val chunk_seq: Int)

    /**
     * Uploads one chunk file and indexes it. Returns false when the file is gone
     * (already pruned by the rolling window) rather than failing the whole run —
     * a missing chunk is an expected outcome of retention, not an error.
     */
    private suspend fun uploadChunk(dir: File, c: RawChunkStore.ManifestEntry, patientId: Int): Boolean {
        val file = File(dir, c.storagePath)
        if (!file.exists()) return false
        // Path mirrors the medical-reports convention (`<patientId>/…`) because the
        // storage policy scopes on the first folder segment.
        val remote = "$patientId/${c.sessionId}/${c.storagePath}"
        return runCatching {
            Supa.client.storage.from(BUCKET).upload(remote, file.readBytes()) { upsert = true }
            Supa.client.from("hr_signal_chunks").upsert(
                buildJsonObject {
                    put("session_id", c.sessionId)
                    put("channel", c.channel)
                    put("chunk_seq", c.chunkSeq)
                    put("sample_rate", c.sampleRate)
                    put("t_start", Instant.ofEpochMilli(c.tStartNs / 1_000_000).toString())
                    put("t_end", Instant.ofEpochMilli(c.tEndNs / 1_000_000).toString())
                    put("sample_count", c.sampleCount)
                    put("storage_path", remote)
                    put("byte_size", c.byteSize)
                },
            ) {
                onConflict = "session_id,channel,chunk_seq"
                ignoreDuplicates = true
            }
            true
        }.getOrElse { false }
    }

    // ── pull-on-demand ──────────────────────────────────────────────────────

    /**
     * The doctor dragged a region on a report; a `signal_requests` row appeared.
     * The phone answers with **only that slice**, so the cloud never stores
     * waveform nobody asked for (§3.5).
     *
     * A request whose chunks the phone no longer holds is marked `unavailable`
     * rather than left pending — a doctor waiting indefinitely on a phone that
     * can never answer is worse than a clear "that far back is gone".
     */
    private suspend fun fulfilRequests(store: RawChunkStore, patientId: Int, net: NetworkState): Int {
        val tier = UploadGovernor.tier(UploadGovernor.DEFAULTS, UploadGovernor.TIER_RAW) ?: return 0
        if (!UploadGovernor.allows(tier, net, explicitlyRequested = true)) return 0

        val pending = runCatching {
            Supa.client.from("signal_requests")
                .select(Columns.list("id,session_id,t_start,t_end,channel,status")) {
                    filter { eq("patient_id", patientId); eq("status", "pending") }
                }
                .decodeList<SignalRequest>()
        }.getOrElse { return 0 }

        var done = 0
        for (req in pending) {
            val tStart = runCatching { Instant.parse(req.t_start).toEpochMilli() }.getOrNull() ?: continue
            val tEnd = runCatching { Instant.parse(req.t_end).toEpochMilli() }.getOrNull() ?: continue
            val channel = req.channel

            val dir = store.sessionDir(req.session_id)
            val matching = if (!dir.exists()) emptyList() else store.manifestEntries(dir).filter {
                it.channel == channel && it.tEndNs / 1_000_000 >= tStart && it.tStartNs / 1_000_000 <= tEnd
            }

            var uploaded = 0
            for (c in matching) if (uploadChunk(dir, c, patientId)) uploaded++

            val status = if (uploaded > 0) "fulfilled" else "unavailable"
            runCatching {
                Supa.client.from("signal_requests").update({
                    set("status", status)
                    set("fulfilled_at", Instant.now().toString())
                    if (uploaded == 0) {
                        set("note", "no raw retained for that window on the patient's phone")
                    }
                }) { filter { eq("id", req.id) } }
            }
            if (uploaded > 0) done++
        }
        return done
    }

    companion object {
        private const val BUCKET = "hr-raw"

        /** One run uploads at most this many chunks — an 18-h wear is ~2 160 files
         *  and a worker that tries to move all of them in one go will be killed
         *  mid-way by the OS; bounded runs make progress monotonic instead. */
        private const val MAX_CHUNKS_PER_RUN = 120

        private val _lastError = MutableStateFlow<String?>(null)
        val lastError = _lastError.asStateFlow()
        private val _lastRunMs = MutableStateFlow<Long?>(null)
        val lastRunMs = _lastRunMs.asStateFlow()
        private val _lastSummary = MutableStateFlow<String?>(null)
        val lastSummary = _lastSummary.asStateFlow()

        /** What the governor needs to know about this moment. */
        fun networkState(context: Context): NetworkState {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val unmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val charging = bm?.isCharging == true
            return NetworkState(connected = connected, unmetered = unmetered, charging = charging)
        }

        /** Manual "send now" — used after a doctor request or from the sync card. */
        fun enqueueNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "hr-raw-upload-now", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<RawUploadWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }

        /**
         * Fired when the patient opens the app. `KEEP` on purpose: returning to the
         * app repeatedly must not cancel and restart an upload that is already
         * running — that is how a large transfer never finishes.
         */
        fun enqueueOnAppOpen(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "hr-raw-upload-open", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<RawUploadWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }

        /**
         * Every 15 minutes, on **any** connection (2026-07-26). Previously unmetered-only,
         * which meant a doctor's request could sit unseen until the patient reached
         * Wi-Fi. The governor decides what may actually be sent; this only decides
         * how often the phone bothers to look, and a run with nothing to do exits
         * in milliseconds.
         */
        fun schedulePeriodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "hr-raw-upload", ExistingPeriodicWorkPolicy.UPDATE,
                // 15 minutes is WorkManager's hard floor — the shortest a periodic
                // job can be. Anything faster requires a push message (FCM), which
                // is the only way to reach a process Android has killed.
                PeriodicWorkRequestBuilder<RawUploadWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    )
                    .build(),
            )
        }
    }
}
