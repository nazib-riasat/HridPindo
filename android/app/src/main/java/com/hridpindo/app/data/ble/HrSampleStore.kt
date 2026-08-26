package com.hridpindo.app.data.ble

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Offline-first local buffer for strap sessions (plan §4.1: "write every sample
 * to local store immediately; upload in batches when connectivity allows").
 * Deliberately a small hand-rolled SQLite helper rather than Room: one writer,
 * two append-only tables, and no annotation-processing dependency on this
 * bleeding-edge AGP/Kotlin toolchain. Sessions carry a client-generated UUID
 * and samples a per-session `seq`, so uploads are idempotent (server upsert
 * ON CONFLICT DO NOTHING) no matter how often a batch is retried.
 *
 * All methods hit the disk — call from Dispatchers.IO.
 */
class HrSampleStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "hr_buffer.db", null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE sessions(
                uuid TEXT PRIMARY KEY,
                patient_id INTEGER NOT NULL,
                context TEXT NOT NULL,
                device_name TEXT,
                device_source TEXT NOT NULL DEFAULT 'ble_strap',
                started_ms INTEGER NOT NULL,
                ended_ms INTEGER,
                sample_count INTEGER NOT NULL DEFAULT 0,
                hr_min INTEGER, hr_avg REAL, hr_max INTEGER,
                rr_count INTEGER NOT NULL DEFAULT 0,
                hr_peak INTEGER, hrr_1min INTEGER,
                target_low INTEGER, target_high INTEGER, in_zone_sec INTEGER,
                notes TEXT,
                closed INTEGER NOT NULL DEFAULT 0,
                synced INTEGER NOT NULL DEFAULT 0,
                continuous INTEGER NOT NULL DEFAULT 0,
                summarised INTEGER NOT NULL DEFAULT 0
            )""",
        )
        db.execSQL(
            """CREATE TABLE samples(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_uuid TEXT NOT NULL,
                seq INTEGER NOT NULL,
                t_ms INTEGER NOT NULL,
                hr INTEGER NOT NULL,
                rr_ms TEXT,
                synced INTEGER NOT NULL DEFAULT 0,
                UNIQUE(session_uuid, seq)
            )""",
        )
        db.execSQL("CREATE INDEX idx_samples_unsynced ON samples(session_uuid, synced)")
    }

    /**
     * v1 → v2 adds `continuous`. Migrated with ALTER rather than a drop-and-recreate
     * because this table IS the offline buffer: a phone upgrading mid-wear, or with
     * days of unsynced sessions on a bad connection, must not lose them to an app
     * update. Existing rows default to 0 — every session recorded before Block 3
     * was an exercise/rest session, which is exactly what 0 means.
     */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE sessions ADD COLUMN continuous INTEGER NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE sessions ADD COLUMN summarised INTEGER NOT NULL DEFAULT 0") }
        }
    }

    // ── Session lifecycle ────────────────────────────────────────────────────
    fun openSession(
        uuid: String, patientId: Int, context: String,
        deviceName: String?, deviceSource: String, startedMs: Long,
        targetLow: Int?, targetHigh: Int?, continuous: Boolean = false,
    ) {
        writableDatabase.insertWithOnConflict(
            "sessions", null,
            ContentValues().apply {
                put("uuid", uuid)
                put("patient_id", patientId)
                put("context", context)
                put("device_name", deviceName)
                put("device_source", deviceSource)
                put("started_ms", startedMs)
                if (targetLow != null) put("target_low", targetLow)
                if (targetHigh != null) put("target_high", targetHigh)
                put("continuous", if (continuous) 1 else 0)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    fun appendSample(sessionUuid: String, seq: Int, tMs: Long, hr: Int, rrMsJson: String?) {
        writableDatabase.insertWithOnConflict(
            "samples", null,
            ContentValues().apply {
                put("session_uuid", sessionUuid)
                put("seq", seq)
                put("t_ms", tMs)
                put("hr", hr)
                put("rr_ms", rrMsJson)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    fun closeSession(uuid: String, endedMs: Long, stats: HrSessionStats.Summary?, hrr1Min: Int?, inZoneSec: Int?, notes: String?) {
        writableDatabase.update(
            "sessions",
            ContentValues().apply {
                put("ended_ms", endedMs)
                put("closed", 1)
                if (stats != null) {
                    put("sample_count", stats.count)
                    put("hr_min", stats.min)
                    put("hr_avg", stats.avg)
                    put("hr_max", stats.max)
                    put("rr_count", stats.rrCount)
                    put("hr_peak", stats.max)
                }
                if (hrr1Min != null) put("hrr_1min", hrr1Min)
                if (inZoneSec != null) put("in_zone_sec", inZoneSec)
                if (notes != null) put("notes", notes)
            },
            "uuid = ?", arrayOf(uuid),
        )
    }

    /** Close any session left open (app killed mid-session) using its last sample time. */
    fun closeStaleSessions(olderThanMs: Long) {
        val db = writableDatabase
        db.rawQuery(
            "SELECT uuid FROM sessions WHERE closed = 0 AND started_ms < ?",
            arrayOf(olderThanMs.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val uuid = c.getString(0)
                val lastT = db.rawQuery(
                    "SELECT MAX(t_ms), COUNT(*), MIN(hr), AVG(hr), MAX(hr) FROM samples WHERE session_uuid = ?",
                    arrayOf(uuid),
                ).use { s ->
                    if (s.moveToFirst() && !s.isNull(0)) {
                        db.update(
                            "sessions",
                            ContentValues().apply {
                                put("ended_ms", s.getLong(0))
                                put("sample_count", s.getInt(1))
                                put("hr_min", s.getInt(2))
                                put("hr_avg", s.getDouble(3))
                                put("hr_max", s.getInt(4))
                                put("hr_peak", s.getInt(4))
                                put("closed", 1)
                            },
                            "uuid = ?", arrayOf(uuid),
                        )
                        true
                    } else false
                }
                // A stale session with zero samples is noise — drop it.
                if (!lastT) db.delete("sessions", "uuid = ?", arrayOf(uuid))
            }
        }
    }

    // ── Sync queries ─────────────────────────────────────────────────────────
    data class PendingSession(
        val uuid: String, val patientId: Int, val context: String,
        val deviceName: String?, val deviceSource: String,
        val startedMs: Long, val endedMs: Long?,
        val sampleCount: Int, val hrMin: Int?, val hrAvg: Double?, val hrMax: Int?,
        val rrCount: Int, val hrPeak: Int?, val hrr1Min: Int?,
        val targetLow: Int?, val targetHigh: Int?, val inZoneSec: Int?, val notes: String?,
        /** TRUE = summarise into rollups; do NOT upload row-per-second samples (§3.5). */
        val continuous: Boolean = false,
    )

    data class PendingSample(val id: Long, val seq: Int, val tMs: Long, val hr: Int, val rrMsJson: String?)

    fun unsyncedClosedSessions(): List<PendingSession> =
        readableDatabase.rawQuery("SELECT * FROM sessions WHERE closed = 1 AND synced = 0", null).use { c ->
            val out = mutableListOf<PendingSession>()
            while (c.moveToNext()) {
                fun i(col: String) = c.getColumnIndexOrThrow(col)
                fun iN(col: String): Int? = i(col).let { if (c.isNull(it)) null else c.getInt(it) }
                out.add(
                    PendingSession(
                        uuid = c.getString(i("uuid")),
                        patientId = c.getInt(i("patient_id")),
                        context = c.getString(i("context")),
                        deviceName = c.getString(i("device_name")),
                        deviceSource = c.getString(i("device_source")),
                        startedMs = c.getLong(i("started_ms")),
                        endedMs = if (c.isNull(i("ended_ms"))) null else c.getLong(i("ended_ms")),
                        sampleCount = c.getInt(i("sample_count")),
                        hrMin = iN("hr_min"),
                        hrAvg = if (c.isNull(i("hr_avg"))) null else c.getDouble(i("hr_avg")),
                        hrMax = iN("hr_max"),
                        rrCount = c.getInt(i("rr_count")),
                        hrPeak = iN("hr_peak"),
                        hrr1Min = iN("hrr_1min"),
                        targetLow = iN("target_low"),
                        targetHigh = iN("target_high"),
                        inZoneSec = iN("in_zone_sec"),
                        notes = c.getString(i("notes")),
                        continuous = runCatching { c.getInt(i("continuous")) == 1 }.getOrDefault(false),
                    ),
                )
            }
            out
        }

    /** Sessions whose row is synced but which still hold unsynced samples. */
    fun sessionsWithUnsyncedSamples(): List<String> =
        readableDatabase.rawQuery(
            """SELECT DISTINCT s.session_uuid FROM samples s
               JOIN sessions ss ON ss.uuid = s.session_uuid
               WHERE s.synced = 0 AND ss.closed = 1 AND ss.synced = 1""",
            null,
        ).use { c ->
            val out = mutableListOf<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }

    fun unsyncedSamples(sessionUuid: String, limit: Int): List<PendingSample> =
        readableDatabase.rawQuery(
            "SELECT id, seq, t_ms, hr, rr_ms FROM samples WHERE session_uuid = ? AND synced = 0 ORDER BY seq LIMIT ?",
            arrayOf(sessionUuid, limit.toString()),
        ).use { c ->
            val out = mutableListOf<PendingSample>()
            while (c.moveToNext()) {
                out.add(PendingSample(c.getLong(0), c.getInt(1), c.getLong(2), c.getInt(3), c.getString(4)))
            }
            out
        }

    data class PendingCounts(val sessions: Int, val samples: Int)

    /** How much closed-session data still awaits upload (drives the sync-status UI). */
    fun pendingCounts(): PendingCounts {
        val db = readableDatabase
        val sessions = db.rawQuery(
            "SELECT COUNT(*) FROM sessions WHERE closed = 1 AND synced = 0", null,
        ).use { c -> c.moveToFirst(); c.getInt(0) }
        val samples = db.rawQuery(
            """SELECT COUNT(*) FROM samples s JOIN sessions ss ON ss.uuid = s.session_uuid
               WHERE s.synced = 0 AND ss.closed = 1""",
            null,
        ).use { c -> c.moveToFirst(); c.getInt(0) }
        return PendingCounts(sessions, samples)
    }

    fun markSessionSynced(uuid: String) {
        writableDatabase.update("sessions", ContentValues().apply { put("synced", 1) }, "uuid = ?", arrayOf(uuid))
    }

    fun markSamplesSynced(ids: List<Long>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            ids.chunked(200).forEach { chunk ->
                db.execSQL("UPDATE samples SET synced = 1 WHERE id IN (${chunk.joinToString(",")})")
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Free space: synced samples of synced sessions older than [beforeMs]. Session rows stay (tiny). */
    fun pruneSyncedSamples(beforeMs: Long) {
        writableDatabase.execSQL(
            """DELETE FROM samples WHERE synced = 1 AND t_ms < ? AND session_uuid IN
               (SELECT uuid FROM sessions WHERE synced = 1)""",
            arrayOf(beforeMs.toString()),
        )
    }

    // ── Continuous wears (Block 3.4) ─────────────────────────────────────────

    /**
     * Every buffered sample of one session, oldest first, for summarising a
     * continuous wear into per-minute rollups.
     *
     * Reads the whole session into memory on purpose: 18 hours is ~64 800 rows of
     * (long, int, short string), tens of MB at worst and typically far less, and
     * the alternative — streaming while computing — would spread the DSP across a
     * cursor whose lifetime is hard to reason about on a phone that may be killed
     * mid-pass. If a wear ever outgrows this it should be split by session, which
     * the 60-minute ceiling already does.
     */
    fun allSamples(sessionUuid: String): List<HrTick> =
        readableDatabase.rawQuery(
            "SELECT t_ms, hr, rr_ms FROM samples WHERE session_uuid = ? ORDER BY seq",
            arrayOf(sessionUuid),
        ).use { c ->
            val out = ArrayList<HrTick>(c.count.coerceAtMost(100_000))
            while (c.moveToNext()) {
                val rr = c.getString(2)
                out.add(HrTick(c.getLong(0), c.getInt(1), parseRrJson(rr)))
            }
            out
        }

    /**
     * Closed continuous wears whose summary has not yet reached the server.
     * Separate from `synced` (which tracks the session ROW) because the summary is
     * its own upload with its own failure modes — a session row that landed does
     * not mean its rollups did, and conflating the two would silently skip them.
     */
    fun continuousSessionsAwaitingSummary(): List<String> =
        readableDatabase.rawQuery(
            "SELECT uuid FROM sessions WHERE closed = 1 AND continuous = 1 AND summarised = 0",
            null,
        ).use { c ->
            val out = mutableListOf<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }

    fun markSummarised(uuid: String) {
        writableDatabase.update(
            "sessions", ContentValues().apply { put("summarised", 1) }, "uuid = ?", arrayOf(uuid),
        )
    }

    /**
     * Drops a continuous wear's per-second rows once its summary has been
     * uploaded. They were never destined for the server (§3.5) — keeping them
     * would grow the phone's buffer without bound for data nothing will read.
     */
    fun deleteSamples(sessionUuid: String) {
        writableDatabase.delete("samples", "session_uuid = ?", arrayOf(sessionUuid))
    }

    /** `[812.5,798.0]` → the doubles. Tolerant: a malformed value costs one
     *  notification's intervals, never the wear. */
    private fun parseRrJson(json: String?): List<Double> {
        if (json.isNullOrBlank()) return emptyList()
        return json.trim().removePrefix("[").removeSuffix("]")
            .split(',')
            .mapNotNull { it.trim().toDoubleOrNull() }
    }

    companion object {
        /** 2 = Block 3.4 added `sessions.continuous`. */
        const val DB_VERSION = 2
    }
}
