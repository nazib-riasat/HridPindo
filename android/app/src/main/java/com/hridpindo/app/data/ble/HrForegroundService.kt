package com.hridpindo.app.data.ble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import android.os.IBinder
import com.hridpindo.app.MainActivity
import com.hridpindo.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Foreground service of type `connectedDevice` (plan §4.1) — keeps the process
 * and the BLE link alive while a strap session records with the screen off or
 * the phone pocketed (6MWT, exercise). Started/stopped by [HrRecorder]; shows
 * a live-HR notification. Android 14/15 require exactly this service type for
 * background BLE to keep working.
 */
class HrForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    private var watcherStarted = false

    /**
     * Held for the duration of a wear (defect C53).
     *
     * The foreground service keeps the process alive; it does not keep the CPU
     * awake. Between BLE frames the device is free to sleep, and on this hardware
     * the app was observed being restarted mid-wear twice in one day — six
     * sessions across 2026-08-11 closed as `recovered_after_restart` with zero
     * bytes captured.
     *
     * A partial wake lock will not survive an out-of-memory kill, and nothing in
     * an app can override a manufacturer's memory manager. What it does fix is the
     * cheaper failure beneath it: the CPU idling between frames while a capture is
     * meant to be writing to disk.
     *
     * **Time-limited on purpose.** A wake lock leaked by a crash would drain a
     * patient's battery silently, which is a worse failure than the one it
     * prevents, so it expires on its own after [WAKE_LOCK_TIMEOUT_MS] even if
     * release is never reached.
     */
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A wear keeps this process alive, so a doctor's request made DURING the
        // wear is answered in about a second — the case where "instant" matters
        // most. Idempotent, so repeated starts are harmless.
        SignalRequestWatcher.start(this)
        acquireWakeLock()
        val context = intent?.getStringExtra(EXTRA_CONTEXT) ?: "session"
        createChannel()
        val notification = buildNotification(getString(R.string.hr_service_running), context)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        // Update the notification with the live HR (throttled to ~5 s).
        scope.launch {
            var lastNotify = 0L
            HrBle.latest.collect { s ->
                val now = System.currentTimeMillis()
                if (s != null && now - lastNotify >= 5_000) {
                    lastNotify = now
                    notify(buildNotification("${s.hr} bpm", context))
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        wakeLock = pm.newWakeLock(
            android.os.PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG,
        ).apply {
            setReferenceCounted(false)
            runCatching { acquire(WAKE_LOCK_TIMEOUT_MS) }
                .onFailure { Log.w(TAG, "could not acquire wake lock: ${it.message}") }
        }
        Log.i(TAG, "wake lock acquired for up to ${WAKE_LOCK_TIMEOUT_MS / 3_600_000} h")
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
            .onFailure { Log.w(TAG, "could not release wake lock: ${it.message}") }
        wakeLock = null
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.hr_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun buildNotification(text: String, context: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.hr_service_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun notify(n: Notification) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
    }

    companion object {
        private const val TAG = "HrForegroundService"
        private const val WAKE_LOCK_TAG = "hridpindo:wear"

        /** A wear is capped at well under this; the limit exists so a leaked lock
         *  expires rather than draining a patient's phone. */
        private const val WAKE_LOCK_TIMEOUT_MS = 20L * 60 * 60 * 1000

        private const val CHANNEL_ID = "hr_monitor"
        private const val NOTIF_ID = 71
        private const val EXTRA_CONTEXT = "session_context"

        fun start(context: Context, sessionContext: String) {
            val i = Intent(context, HrForegroundService::class.java).putExtra(EXTRA_CONTEXT, sessionContext)
            context.startForegroundService(i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, HrForegroundService::class.java))
        }
    }
}
