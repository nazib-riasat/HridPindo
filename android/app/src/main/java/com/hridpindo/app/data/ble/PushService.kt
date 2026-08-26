package com.hridpindo.app.data.ble

import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.hridpindo.app.data.PatientRepo
import com.hridpindo.app.data.Platform
import com.hridpindo.app.data.Supa
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Block 3.4b — the only thing that can reach this app once Android has killed
 * its process.
 *
 * A doctor's pull-on-demand request inserts a row; a trigger calls the
 * `push-send` Edge Function; FCM delivers a **content-free** data message here;
 * we start the upload worker. Total latency is seconds rather than the
 * 15-minute poll, and it works with the app closed and the screen off.
 *
 * ### The payload carries nothing, deliberately
 * The message is `{reason}` and no more — no name, no reading, no session id,
 * not even a notification title. Google is a delivery pipe; keeping clinical
 * content out of it is what preserves the PDPO position, and it means a push
 * intercepted or logged anywhere is worthless. **This service must never start
 * displaying content that arrived in the payload** — anything shown to a patient
 * has to be resolved on-device from data the app already holds.
 *
 * ### Why it only enqueues work
 * `onMessageReceived` runs on a short-lived background allowance; a 25 MB
 * upload started inline would be killed part-way. Handing to WorkManager means
 * the transfer survives, retries, and respects the governor.
 */
class PushService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val reason = message.data["reason"] ?: "sync"
        Log.i(TAG, "push received ($reason) — checking for work")
        // Both, cheaply: a wake-up may be for a doctor's raw request or for
        // anything else outstanding, and each worker exits in milliseconds when
        // it has nothing to do.
        HrSyncWorker.enqueueNow(applicationContext)
        RawUploadWorker.enqueueNow(applicationContext)
    }

    /**
     * FCM rotates tokens (reinstall, restore, app-data clear). A stale token is
     * a phone that silently stops receiving, so re-register whenever it changes.
     */
    override fun onNewToken(token: String) {
        Log.i(TAG, "FCM token rotated")
        register(applicationContext, token)
    }

    companion object {
        private const val TAG = "PushService"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Fetches the current token and stores it against the signed-in patient.
         * Safe to call on every app open — it upserts on the token, so a device
         * never accumulates rows.
         */
        fun registerCurrentToken(context: android.content.Context) {
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { register(context, it) }
                .addOnFailureListener { Log.w(TAG, "could not obtain an FCM token", it) }
        }

        private fun register(context: android.content.Context, token: String) {
            scope.launch {
                runCatching {
                    val pid = PatientRepo.appUserId() ?: return@launch
                    Supa.client.from("device_tokens").upsert(
                        buildJsonObject {
                            put("patient_id", pid)
                            put("token", token)
                            put("platform", "android")
                            put("device_model", Platform.deviceModel())
                            put("last_seen_at", Platform.isoNow())
                        },
                    ) { onConflict = "token" }
                }.onFailure {
                    // Not fatal: without a token the phone falls back to the
                    // 15-minute poll, which still delivers. Log rather than
                    // surface — the patient can do nothing about it.
                    Log.w(TAG, "token registration failed; polling still applies", it)
                }
            }
        }

        /**
         * Removes this device's token on sign-out. On a shared phone — realistic
         * in this pilot — the next patient's device would otherwise receive the
         * previous patient's wake-ups.
         */
        fun unregister() {
            scope.launch {
                runCatching {
                    val t = com.google.android.gms.tasks.Tasks.await(
                        FirebaseMessaging.getInstance().token,
                    )
                    Supa.client.from("device_tokens").delete { filter { eq("token", t) } }
                }.onFailure { Log.w(TAG, "token cleanup failed", it) }
            }
        }
    }
}
