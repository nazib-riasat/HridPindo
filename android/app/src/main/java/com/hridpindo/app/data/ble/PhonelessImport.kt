package com.hridpindo.app.data.ble

import android.content.Context
import android.util.Log
import java.util.UUID

/**
 * Block 3.8b — imports a wear the strap recorded on its own.
 *
 * ### Why this writes into the local buffer instead of uploading directly
 * The obvious implementation is "fetch the recording, build rollups, upload". It
 * would also be a second copy of a pipeline that is already built and validated:
 * summarise → rollups + features → segments → archive → prune → retry on failure.
 * Instead the import writes the recording into [HrSampleStore] as a **closed
 * continuous session**, and [HrSyncWorker] then treats it exactly like a wear the
 * phone recorded — because from that point on, it *is* one.
 *
 * That buys the offline-first behaviour for free: an import that happens with no
 * connectivity simply sits in the buffer, and the same worker that retries a live
 * wear retries this one. No new failure modes, no second code path to keep in
 * step when the pipeline changes.
 *
 * ### Order of operations, and why deletion comes last
 * The strap holds **one recording at a time**, so its memory has to be freed
 * before the next phoneless wear. But deleting before the import is durably
 * written would lose the wear outright, and there is no second copy anywhere.
 * So: fetch → write to the local buffer → close the session → *then* delete from
 * the strap. If anything fails in between, the recording is still on the strap
 * and the import can simply be retried.
 */
object PhonelessImport {

    private const val TAG = "PhonelessImport"

    data class Result(
        val sessionId: String?,
        val beats: Int,
        val durationMs: Long,
        val clockWarning: String?,
        val error: String? = null,
    ) {
        val ok: Boolean get() = error == null && sessionId != null
    }

    /**
     * @param removeAfterImport frees the strap's single recording slot. Defaults
     *   to true because a strap left full silently refuses the next wear — but
     *   only ever runs after the session is closed in the local buffer.
     */
    suspend fun import(
        context: Context,
        patientId: Int,
        recording: PolarH10.StoredRecording,
        recordedRr: Boolean = true,
        driftMs: Long? = null,
        removeAfterImport: Boolean = true,
    ): Result {
        val fetched = PolarH10.fetchRecording(recording, recordedRr)
            ?: return Result(null, 0, 0, null, "Could not read the recording off the strap.")

        val ticks = PhonelessRecording.toTicks(
            samples = fetched.samples,
            startMs = fetched.startedMs,
            intervalSec = fetched.intervalSec,
            isRrSeries = fetched.isRrSeries,
        )
        if (ticks.isEmpty()) {
            // An empty recording is not an error worth keeping on the strap, but
            // it is also not a session — do not create a zero-length wear.
            if (removeAfterImport) PolarH10.removeRecording(recording)
            return Result(null, 0, 0, null, "That recording was empty.")
        }

        val durationMs = PhonelessRecording.durationMs(fetched.samples, fetched.intervalSec, fetched.isRrSeries)
        val warning = PhonelessRecording.clockWarning(driftMs)

        // Reuse the exercise id the strap carried if it is one of ours (we stamp
        // the session UUID at startRecording), so a wear fetched days later keeps
        // the identity it was created with instead of getting a fresh one.
        val sessionId = fetched.exerciseId.takeIf { isUuid(it) } ?: UUID.randomUUID().toString()

        return runCatching {
            val store = HrRecorder.store(context)
            store.openSession(
                uuid = sessionId,
                patientId = patientId,
                context = "phoneless",
                deviceName = PolarH10.info.value.name ?: "Polar H10",
                deviceSource = "ble_strap_internal",
                startedMs = fetched.startedMs,
                targetLow = null,
                targetHigh = null,
                continuous = true,
            )
            ticks.forEachIndexed { i, t ->
                val rrJson = if (t.rrMs.isEmpty()) null
                else t.rrMs.joinToString(",", "[", "]") { it.toInt().toString() }
                store.appendSample(sessionId, i, t.tMs, t.hr, rrJson)
            }
            // Closed with no live stats: HrSyncWorker recomputes everything from
            // the samples on its summary pass, so nothing is derived twice.
            store.closeSession(
                uuid = sessionId,
                endedMs = fetched.startedMs + durationMs,
                stats = null,
                hrr1Min = null,
                inZoneSec = null,
                notes = listOfNotNull(
                    "Recorded on the strap without the phone.",
                    warning,
                ).joinToString(" "),
            )

            // Only now is the strap's copy expendable.
            if (removeAfterImport) {
                if (!PolarH10.removeRecording(recording)) {
                    Log.w(TAG, "imported $sessionId but could not free the strap's memory")
                }
            }
            HrSyncWorker.enqueueNow(context)
            Result(sessionId, ticks.size, durationMs, warning)
        }.getOrElse {
            Log.w(TAG, "import failed", it)
            Result(null, 0, 0, warning, it.message ?: "Import failed.")
        }
    }

    private fun isUuid(s: String): Boolean =
        s.length == 36 && s.count { it == '-' } == 4 && s.all { it.isLetterOrDigit() || it == '-' }
}
