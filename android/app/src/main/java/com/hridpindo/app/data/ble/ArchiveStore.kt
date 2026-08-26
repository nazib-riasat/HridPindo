package com.hridpindo.app.data.ble

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Block 3 stage 3.5 — the patient's **encrypted six-month archive**.
 *
 * ### Why this exists at all
 * The cloud keeps full raw for only 7 days (§2.5). The patient's own phone keeps
 * the long record — R-R, per-minute activity and events — for six months. That is
 * not a fallback: it is what makes the design a **privacy asset**. The record is
 * patient-held, stays in-country, and is deletable on request, which is exactly
 * what PDPO data-subject rights ask for. None of that holds unless it is
 * encrypted, so encryption is a requirement of the argument, not a nicety.
 *
 * ### The threat this actually addresses
 * A lost, sold, repaired or rooted phone. App-private storage is sandboxed from
 * other apps, but it is readable with physical access on a rooted device — and
 * six months of continuous cardiac data is a real exposure. AES-256-GCM with a
 * key held in the Android Keystore means the files are useless without the
 * device's hardware-backed key.
 *
 * It does **not** defend against someone using the unlocked phone, and the code
 * does not pretend otherwise: [KeyGenParameterSpec.Builder.setUserAuthenticationRequired]
 * is deliberately **false**, because a wear runs for 18 hours including overnight
 * and housekeeping runs in background workers while the phone is locked. Requiring
 * user authentication would mean the archive could only be written while the
 * patient was actively holding their phone — which for continuous monitoring is
 * precisely backwards. That trade is stated here rather than left implicit.
 *
 * ### Why the index is NOT encrypted
 * `index.json` holds session ids, times and byte sizes — never physiology.
 * Keystore keys can be *permanently invalidated* (lock-screen change, restore to
 * a new device). If the retention index were encrypted under a key that is gone,
 * the app could never prune, and the archive would grow forever as unreadable
 * bytes. A plaintext index means housekeeping always works and the patient can be
 * told "this recording can no longer be read — delete it?" instead of silently
 * accumulating garbage. The leak is bounded to *that* a recording exists and when,
 * never what is in it.
 */
class ArchiveStore(context: Context) {

    private val root = File(context.filesDir, "archive").apply { mkdirs() }

    // ── entries ─────────────────────────────────────────────────────────────

    data class Entry(
        val sessionId: String,
        val startedMs: Long,
        val endedMs: Long,
        val beats: Int,
        val minutes: Int,
        val events: Int,
        val bytes: Long,
        /** False when the key that wrote it no longer exists on this device. */
        val readable: Boolean = true,
    )

    /**
     * Writes one wear's record. Everything clinical is encrypted; the index entry
     * beside it is plaintext metadata only.
     *
     * Returns false rather than throwing: failing to archive must never take down
     * the sync pass that produced the data, because the server-side summary is the
     * copy a doctor actually reads.
     */
    fun writeWear(
        sessionId: String,
        startedMs: Long,
        endedMs: Long,
        rrMs: List<Double>,
        rollups: List<ContinuousSummary.RollupRow>,
        segments: List<SegmentDetector.Segment>,
    ): Boolean = runCatching {
        val dir = File(root, sessionId).apply { mkdirs() }

        writeEncrypted(File(dir, RR_FILE), RrBlob.encode(rrMs))

        val minutesJson = JSONArray().apply {
            rollups.forEach { r ->
                put(
                    JSONObject()
                        .put("t", r.minuteStartMs)
                        .put("hr_min", r.hrMin ?: JSONObject.NULL)
                        .put("hr_mean", r.hrMean ?: JSONObject.NULL)
                        .put("hr_max", r.hrMax ?: JSONObject.NULL)
                        .put("beats", r.beatCount)
                        .put("rmssd", r.rmssd ?: JSONObject.NULL)
                        .put("artefact_pct", r.artefactPct)
                        .put("quality", r.quality)
                        .put("activity", r.activityCounts ?: JSONObject.NULL)
                        .put("posture", r.posture ?: JSONObject.NULL),
                )
            }
        }
        writeEncrypted(File(dir, MINUTES_FILE), minutesJson.toString().toByteArray())

        val eventsJson = JSONArray().apply {
            segments.forEach { s ->
                put(
                    JSONObject()
                        .put("t_start", s.tStartMs)
                        .put("t_end", s.tEndMs)
                        .put("descriptor", s.descriptor)
                        .put("rule", s.rule)          // §6: the rule travels with the flag
                        .put("value", s.value)
                        .put("analysis_version", s.analysisVersion),
                )
            }
        }
        writeEncrypted(File(dir, EVENTS_FILE), eventsJson.toString().toByteArray())

        File(dir, INDEX_FILE).writeText(
            JSONObject()
                .put("session_id", sessionId)
                .put("started_ms", startedMs)
                .put("ended_ms", endedMs)
                .put("beats", rrMs.size)
                .put("minutes", rollups.size)
                .put("events", segments.size)
                .put("analysis_version", HRV_ANALYSIS_VERSION)
                .toString(),
        )
        true
    }.getOrElse {
        Log.w(TAG, "archive write failed for $sessionId", it)
        false
    }

    fun entries(): List<Entry> = (root.listFiles()?.filter { it.isDirectory } ?: emptyList())
        .mapNotNull { dir ->
            runCatching {
                val o = JSONObject(File(dir, INDEX_FILE).readText())
                Entry(
                    sessionId = o.optString("session_id", dir.name),
                    startedMs = o.optLong("started_ms"),
                    endedMs = o.optLong("ended_ms"),
                    beats = o.optInt("beats"),
                    minutes = o.optInt("minutes"),
                    events = o.optInt("events"),
                    bytes = dir.listFiles()?.sumOf { it.length() } ?: 0L,
                    readable = canRead(File(dir, RR_FILE)),
                )
            }.getOrNull()
        }
        .sortedByDescending { it.startedMs }

    fun totalBytes(): Long = entries().sumOf { it.bytes }

    /** The beat-to-beat series for one wear, decrypted. Null if the key is gone. */
    fun readRr(sessionId: String): List<Double>? = runCatching {
        RrBlob.decode(readEncrypted(File(root, sessionId).let { File(it, RR_FILE) }) ?: return null)
    }.getOrNull()

    fun readEvents(sessionId: String): List<JSONObject> = runCatching {
        val bytes = readEncrypted(File(File(root, sessionId), EVENTS_FILE)) ?: return emptyList()
        val arr = JSONArray(String(bytes))
        (0 until arr.length()).map { arr.getJSONObject(it) }
    }.getOrElse { emptyList() }

    // ── the patient's rights (§2.5 / §6.5) ──────────────────────────────────

    /** "Delete my record" — one call, no partial state. A PDPO data-subject right,
     *  not a housekeeping convenience, so it removes everything unconditionally. */
    fun deleteAll(): Boolean = root.deleteRecursively().also { root.mkdirs() }

    fun delete(sessionId: String): Boolean = File(root, sessionId).deleteRecursively()

    /**
     * Applies the retention plan. Raw is pruned by [RawChunkStore]; this drops
     * archive entries past the six-month record window.
     */
    fun prune(plan: ArchiveRetention.Plan): Int {
        var n = 0
        for (e in entries()) {
            if (e.startedMs in 1 until plan.pruneRecordBeforeMs) {
                if (delete(e.sessionId)) n++
            }
        }
        return n
    }

    // ── crypto ──────────────────────────────────────────────────────────────

    private fun writeEncrypted(file: File, plain: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ct = cipher.doFinal(plain)
        // [version][iv length][iv][ciphertext+tag] — the IV is randomised per write
        // (Keystore requires it) so it must travel with the data.
        val iv = cipher.iv
        val out = ByteArray(2 + iv.size + ct.size)
        out[0] = FORMAT_VERSION.toByte()
        out[1] = iv.size.toByte()
        iv.copyInto(out, 2)
        ct.copyInto(out, 2 + iv.size)
        file.writeBytes(out)
    }

    /** Null when the file is missing, malformed, or its key no longer exists. */
    private fun readEncrypted(file: File): ByteArray? {
        if (!file.exists()) return null
        return runCatching {
            val raw = file.readBytes()
            if (raw.size < 3 || (raw[0].toInt() and 0xFF) != FORMAT_VERSION) return null
            val ivLen = raw[1].toInt() and 0xFF
            val iv = raw.copyOfRange(2, 2 + ivLen)
            val ct = raw.copyOfRange(2 + ivLen, raw.size)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ct)
        }.getOrElse { e ->
            // A key invalidated by a lock-screen change is a REAL state, not a bug:
            // the bytes exist and can never be read again. Report it so the UI can
            // offer to delete them rather than showing an empty record.
            if (e is KeyPermanentlyInvalidatedException) {
                Log.w(TAG, "archive key invalidated — historical entries are unreadable", e)
            } else {
                Log.w(TAG, "archive read failed: ${file.name}", e)
            }
            null
        }
    }

    private fun canRead(file: File): Boolean = file.exists() && readEncrypted(file) != null

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // See the class doc: an 18-hour wear writes while the phone is
                // locked, so requiring user auth would break the feature it is
                // meant to protect. The threat model is offline extraction.
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        private const val TAG = "ArchiveStore"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "hridpindo_archive_v1"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val FORMAT_VERSION = 1

        private const val INDEX_FILE = "index.json"     // plaintext metadata only
        private const val RR_FILE = "rr.enc"
        private const val MINUTES_FILE = "minutes.enc"
        private const val EVENTS_FILE = "events.enc"
    }
}
