package com.hridpindo.app.data.ble

import android.content.Context
import android.util.Log
import com.hridpindo.app.data.Tuning
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Block 3 stage 3.2 — the on-phone raw store.
 *
 * ```
 * files/raw/<sessionId>/session.json          written once, at open
 *                      /ecg_000000.hpc        append-only chunk files
 *                      /acc_000000.hpc
 *                      /manifest.jsonl        one line per CLOSED chunk
 *                      /closed.json           written once, at close
 * ```
 *
 * ### One rule governs the whole layout: never rewrite a file in place
 * Every file here is either written once or appended to. That is not tidiness —
 * it is what makes an 18-hour wear survive a process death (§3.5). A file that
 * gets rewritten has a window in which it is neither the old thing nor the new
 * one, and over 18 hours on a budget Android that window *will* be hit. So:
 *
 *  - chunk files carry no sample count (it comes from their length — see
 *    [RawChunkFormat]), so the header is never patched;
 *  - the manifest is **JSON Lines**, appended when a chunk closes, so a crash can
 *    lose at most the final line and a torn line fails to parse instead of
 *    corrupting the index;
 *  - a session missing `closed.json` on next launch is, by definition, one that
 *    was interrupted — [recoverInterruptedSessions] rebuilds its manifest from
 *    the chunk files themselves, which is possible precisely because each chunk
 *    header is self-describing.
 *
 * ### Why files rather than SQLite
 * 130 Hz × 18 h = 8.4 M samples. Row-per-sample would thrash the phone and put
 * ~840 MB of table behind a single wear (§2). A chunk is also the unit of upload,
 * retry and deletion, so the storage layout and the sync layout are the same
 * shape — nothing has to be re-cut later.
 *
 * Threading: **not** thread-safe by design. One writer coroutine owns an open
 * session ([PmdCapture]); keeping the lock out of here means no lock is taken on
 * the BLE callback thread at 130 Hz.
 */
class RawChunkStore(context: Context) {

    private val root = File(context.filesDir, "raw").apply { mkdirs() }

    /** Free space on the volume holding the archive. */
    fun freeBytes(): Long = runCatching { root.usableSpace }.getOrDefault(0L)

    fun totalBytes(): Long = sessionDirs().sumOf { dir ->
        dir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    fun sessionDirs(): List<File> = root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: emptyList()

    fun sessionDir(sessionId: String): File = File(root, sessionId)

    // ── per-minute activity counts (defect C35) ─────────────────────────────
    //
    // The accelerometer streams for the whole wear but nothing ever reduced it
    // to the per-minute number `WearInsights` needs, so `activityCounts` reached
    // the database as null on every row, `quietLevel()` was always null, and
    // automatic heart-rate recovery could never fire. Counts live beside the raw
    // chunks, keyed by the same session id the HR recorder uses, so the summary
    // pass can pick them up later — including after process death, which is why
    // this is a file and not a field.

    private fun activityFile(sessionId: String) = File(sessionDir(sessionId), "activity.csv")

    /** Overwrite this session's counts. Small: one line per minute of wear. */
    fun writeActivityCounts(sessionId: String, counts: Map<Long, Double>) {
        if (counts.isEmpty()) return
        runCatching {
            val dir = sessionDir(sessionId)
            if (!dir.exists()) dir.mkdirs()
            val sb = StringBuilder("minute_start_ms,activity_counts\n")
            for (k in counts.keys.sorted()) sb.append(k).append(',').append(counts.getValue(k)).append('\n')
            activityFile(sessionId).writeText(sb.toString())
        }.onFailure { Log.w(TAG, "could not write activity counts for $sessionId: ${it.message}") }
    }

    /** Counts for a session, or empty when the wear had no usable accelerometer. */
    fun readActivityCounts(sessionId: String): Map<Long, Double> = runCatching {
        val f = activityFile(sessionId)
        if (!f.exists()) return emptyMap()
        val out = HashMap<Long, Double>()
        f.forEachLine { line ->
            if (line.startsWith("minute_start_ms")) return@forEachLine
            val p = line.split(",")
            if (p.size >= 2) {
                val k = p[0].toLongOrNull(); val v = p[1].toDoubleOrNull()
                if (k != null && v != null) out[k] = v
            }
        }
        out
    }.getOrDefault(emptyMap())

    // ── one capture session ─────────────────────────────────────────────────

    fun openSession(
        sessionId: String,
        startedMs: Long,
        mode: CaptureMode,
        deviceName: String?,
        isResearch: Boolean,
    ): Session {
        val dir = sessionDir(sessionId).apply { mkdirs() }
        val meta = JSONObject()
            .put("session_id", sessionId)
            .put("started_ms", startedMs)
            .put("mode", mode.name.lowercase())
            .put("device_name", deviceName ?: JSONObject.NULL)
            .put("is_research", isResearch)
            .put("acc_rate_hz", Tuning.ACC_RATE_HZ)
            .put("format_version", RawChunkFormat.VERSION)
        runCatching { File(dir, SESSION_JSON).writeText(meta.toString()) }
            .onFailure { Log.w(TAG, "could not write session.json", it) }
        return Session(dir, sessionId, startedMs)
    }

    /**
     * An open capture session. Chunks roll over on the ~1-minute boundary given by
     * [CapturePlan.chunkSeqFor]; each rollover fsyncs and indexes the finished
     * chunk, so the cost of a crash is bounded by one chunk, not one wear.
     */
    inner class Session(
        private val dir: File,
        private val sessionId: String,
        private val startedMs: Long,
    ) {
        private val open = HashMap<Int, OpenChunk>()
        var bytesWritten: Long = 0L; private set
        var chunksClosed: Int = 0; private set

        private inner class OpenChunk(
            val seq: Int,
            val channel: Int,
            val sampleRateHz: Int,
            val file: File,
            val stream: BufferedOutputStream,
            val fos: FileOutputStream,
            val tStartUnixNs: Long,
        ) {
            var samples: Int = 0
        }

        /** Append one frame. Returns false if the write failed (never throws into
         *  the capture loop — a failed chunk must not end the wear). */
        fun write(frame: PmdFrame, nowMs: Long): Boolean {
            val seq = CapturePlan.chunkSeqFor(startedMs, nowMs)
            return runCatching {
                val cur = open[frame.channel]
                if (cur != null && cur.seq != seq) {
                    closeChunk(frame.channel)
                }
                val chunk = open[frame.channel] ?: openChunk(frame, seq)
                chunk.stream.write(frame.payload)
                chunk.samples += frame.sampleCount
                bytesWritten += frame.payload.size
                true
            }.getOrElse {
                Log.w(TAG, "chunk write failed", it)
                false
            }
        }

        private fun openChunk(frame: PmdFrame, seq: Int): OpenChunk {
            val name = "${channelName(frame.channel)}_${seq.toString().padStart(6, '0')}.hpc"
            val file = File(dir, name)
            val fos = FileOutputStream(file, /* append = */ true)
            val out = BufferedOutputStream(fos, BUFFER_BYTES)
            // A brand-new file needs its header; an existing one (we are resuming
            // into the same minute after a restart) already has it.
            if (file.length() == 0L) {
                out.write(
                    RawChunkFormat.header(
                        channel = frame.channel,
                        sampleRateHz = frame.sampleRateHz,
                        chunkSeq = seq,
                        sessionId = sessionId,
                        tStartUnixNs = frame.firstSampleUnixNs,
                    ),
                )
            }
            val chunk = OpenChunk(seq, frame.channel, frame.sampleRateHz, file, out, fos, frame.firstSampleUnixNs)
            open[frame.channel] = chunk
            return chunk
        }

        private fun closeChunk(channel: Int) {
            val c = open.remove(channel) ?: return
            runCatching {
                c.stream.flush()
                // fsync once per chunk, not per sample: at 130 Hz a per-append
                // sync would hammer the flash and the battery for 18 hours, while
                // per-chunk bounds any loss to the current minute's tail.
                c.fos.fd.sync()
                c.stream.close()
                appendManifest(c)
                chunksClosed++
            }.onFailure { Log.w(TAG, "chunk close failed", it) }
        }

        private fun appendManifest(c: OpenChunk) {
            // Mirrors hr_signal_chunks (BLOCK3_CONTINUOUS §7.7.3) so 3.4 can index
            // the cloud copy from exactly these fields — no translation layer.
            val line = JSONObject()
                .put("session_id", sessionId)
                .put("chunk_seq", c.seq)
                .put("channel", channelName(c.channel))
                .put("sample_rate", c.sampleRateHz)
                .put("t_start_ns", c.tStartUnixNs)
                .put("t_end_ns", c.tStartUnixNs + RawChunkFormat.durationNs(c.samples, c.sampleRateHz))
                .put("storage_path", c.file.name)
                .put("byte_size", c.file.length())
                .put("sample_count", c.samples)
                .toString()
            runCatching { File(dir, MANIFEST).appendText(line + "\n") }
                .onFailure { Log.w(TAG, "manifest append failed", it) }
        }

        /** Closes every open chunk and marks the session finished. */
        fun close(endedMs: Long, reason: String) {
            open.keys.toList().forEach { closeChunk(it) }
            runCatching {
                File(dir, CLOSED_JSON).writeText(
                    JSONObject()
                        .put("ended_ms", endedMs)
                        .put("reason", reason)
                        .put("chunks", chunksClosed)
                        .put("bytes", bytesWritten)
                        .toString(),
                )
            }.onFailure { Log.w(TAG, "could not write closed.json", it) }
        }
    }

    // ── recovery ────────────────────────────────────────────────────────────

    /**
     * Rebuilds the index for sessions that never reached [Session.close] — i.e.
     * the app was killed mid-wear. Every chunk file is self-describing, so the
     * manifest can be reconstructed from the files themselves; a chunk with a
     * partial trailing sample simply reports the whole samples it has.
     *
     * Returns the number of sessions repaired, so the UI can say so rather than
     * quietly papering over a crash (C11: never swallow the reason).
     */
    fun recoverInterruptedSessions(): Int {
        var repaired = 0
        for (dir in sessionDirs()) {
            if (File(dir, CLOSED_JSON).exists()) continue
            val indexed = readManifestPaths(dir)
            val chunks = dir.listFiles { f -> f.name.endsWith(CHUNK_EXT) }?.sortedBy { it.name } ?: emptyList()
            var recoveredBytes = 0L
            for (f in chunks) {
                if (f.name in indexed) continue
                // A file too short to hold a header is the chunk that was open when
                // the process died: its header was still in the write buffer, so
                // nothing reached disk. Found on hardware 2026-07-26 — these were
                // being skipped by the `?: continue` below and left forever, one
                // per interrupted session. They hold nothing; drop them here.
                if (f.length() < RawChunkFormat.HEADER_BYTES) { f.delete(); continue }
                val header = readHeader(f) ?: continue
                val samples = RawChunkFormat.sampleCount(f.length(), header.bytesPerSample)
                if (samples == 0) { f.delete(); continue }   // header-only remnant
                val line = JSONObject()
                    .put("session_id", header.sessionId)
                    .put("chunk_seq", header.chunkSeq)
                    .put("channel", channelName(header.channel))
                    .put("sample_rate", header.sampleRateHz)
                    .put("t_start_ns", header.tStartUnixNs)
                    .put("t_end_ns", header.tStartUnixNs + RawChunkFormat.durationNs(samples, header.sampleRateHz))
                    .put("storage_path", f.name)
                    .put("byte_size", f.length())
                    .put("sample_count", samples)
                    .put("recovered", true)
                    .toString()
                runCatching { File(dir, MANIFEST).appendText(line + "\n") }
                recoveredBytes += f.length()
            }
            runCatching {
                File(dir, CLOSED_JSON).writeText(
                    JSONObject()
                        .put("ended_ms", System.currentTimeMillis())
                        .put("reason", "recovered_after_restart")
                        .put("bytes", recoveredBytes)
                        .toString(),
                )
            }
            repaired++
            Log.i(TAG, "recovered interrupted session ${dir.name} ($recoveredBytes B)")
        }
        return repaired
    }

    private fun readHeader(f: File): RawChunkFormat.Header? = runCatching {
        f.inputStream().use { input ->
            val buf = ByteArray(RawChunkFormat.HEADER_BYTES)
            if (input.read(buf) != buf.size) null else RawChunkFormat.parseHeader(buf)
        }
    }.getOrNull()

    private fun readManifestPaths(dir: File): Set<String> {
        val f = File(dir, MANIFEST)
        if (!f.exists()) return emptySet()
        return runCatching {
            f.readLines().mapNotNull { line ->
                // A torn final line is expected after a crash — skip it, don't fail.
                runCatching { JSONObject(line).optString("storage_path", "") }.getOrNull()?.takeIf { it.isNotEmpty() }
            }.toSet()
        }.getOrDefault(emptySet())
    }

    // ── reading the index back ──────────────────────────────────────────────

    /** One closed chunk, as recorded in `manifest.jsonl` — the same fields the
     *  server's `hr_signal_chunks` row carries, so upload needs no translation. */
    data class ManifestEntry(
        val sessionId: String,
        val chunkSeq: Int,
        val channel: String,
        val sampleRate: Int,
        val tStartNs: Long,
        val tEndNs: Long,
        val storagePath: String,
        val byteSize: Long,
        val sampleCount: Int,
    )

    /**
     * Every closed chunk of a session. A torn final line (the app was killed
     * mid-append) is skipped, not fatal — that is the whole reason the manifest is
     * append-only JSON Lines rather than one rewritten document.
     */
    fun manifestEntries(dir: File): List<ManifestEntry> {
        val f = File(dir, MANIFEST)
        if (!f.exists()) return emptyList()
        return runCatching {
            f.readLines().mapNotNull { line ->
                runCatching {
                    val o = JSONObject(line)
                    ManifestEntry(
                        sessionId = o.optString("session_id", dir.name),
                        chunkSeq = o.optInt("chunk_seq"),
                        channel = o.optString("channel", "ecg"),
                        sampleRate = o.optInt("sample_rate"),
                        tStartNs = o.optLong("t_start_ns"),
                        tEndNs = o.optLong("t_end_ns"),
                        storagePath = o.optString("storage_path"),
                        byteSize = o.optLong("byte_size"),
                        sampleCount = o.optInt("sample_count"),
                    )
                }.getOrNull()
            }.filter { it.storagePath.isNotEmpty() }
        }.getOrDefault(emptyList())
    }

    // ── retention ───────────────────────────────────────────────────────────

    /**
     * Drops raw sessions older than the rolling window (§2.5). Deleting raw never
     * erases a finding — features and events are computed before this runs and
     * are kept forever — which is what makes an aggressive raw window safe.
     */
    fun pruneOlderThan(cutoffMs: Long): Int {
        var removed = 0
        for (dir in sessionDirs()) {
            val started = runCatching {
                JSONObject(File(dir, SESSION_JSON).readText()).optLong("started_ms", 0L)
            }.getOrDefault(0L)
            if (started in 1 until cutoffMs) {
                if (dir.deleteRecursively()) removed++
            }
        }
        return removed
    }

    fun deleteSession(sessionId: String): Boolean = sessionDir(sessionId).deleteRecursively()

    /** Wipes every raw chunk on the device — the "delete my record" action (§2.5). */
    fun deleteAll(): Boolean = root.deleteRecursively().also { root.mkdirs() }

    companion object {
        private const val TAG = "RawChunkStore"
        private const val SESSION_JSON = "session.json"
        private const val CLOSED_JSON = "closed.json"
        private const val MANIFEST = "manifest.jsonl"
        private const val CHUNK_EXT = ".hpc"
        private const val BUFFER_BYTES = 16 * 1024

        fun channelName(channel: Int): String =
            if (channel == RawChunkFormat.CHANNEL_ACC) "acc" else "ecg"
    }
}
