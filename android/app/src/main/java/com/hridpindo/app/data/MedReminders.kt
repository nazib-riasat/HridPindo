package com.hridpindo.app.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.hridpindo.app.MainActivity
import com.hridpindo.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Medication reminders — entirely on-device.
 *
 * No server, no push, no network. The schedule is already known, so a reminder
 * fires with no signal, no sync and a flat data balance. That matters in this
 * pilot's setting far more than it would elsewhere, and it means the product's
 * most-used notification never depends on its most fragile subsystem.
 *
 * ### Why inexact alarms
 * `setWindow` with a 15-minute tolerance needs no permission. `setExactAndAllowWhileIdle`
 * would need `SCHEDULE_EXACT_ALARM`, which Android 13+ treats as a
 * high-friction permission reserved for alarms and calendars — disproportionate
 * for "take your morning tablet", where a quarter-hour either way is clinically
 * irrelevant and the OS batching saves real battery over an 18-hour wear.
 *
 * ### Claims discipline
 * The notification names the medicine and the dose and stops. It does not say
 * whether a dose was missed, does not interpret adherence, and carries no
 * clinical judgement (BLOCK3 §6). Tapping opens the app, where the patient logs
 * what they actually took.
 */
object MedReminders {

    private const val TAG = "MedReminders"
    private const val CHANNEL_ID = "med_reminders"
    const val EXTRA_NAME = "med_name"
    const val EXTRA_DOSE = "med_dose"
    const val EXTRA_ID = "med_id"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Reads the patient's active medications and (re)schedules every reminder.
     * Safe to call on every app open: each alarm uses a stable request code per
     * (medication, time), so rescheduling REPLACES rather than stacking — six
     * duplicate alarms for one tablet is the classic failure here.
     */
    fun rescheduleAll(context: Context) {
        scope.launch {
            runCatching {
                ensureChannel(context)
                // Wait for the auth session before asking who the patient is.
                //
                // supabase-kt restores the session from storage ASYNCHRONOUSLY, so
                // at MainActivity.onCreate `currentUserOrNull()` is usually still
                // null. Without this wait, `medications()` returns an empty list
                // and we schedule ZERO reminders — and nothing ever retries,
                // because the re-arm lives in the alarm receiver and no alarm was
                // ever set. The patient then silently gets no reminders at all.
                // Observed on device 2026-08-06 (IMPROVEMENTS C23).
                if (!awaitSession()) {
                    Log.w(TAG, "no session after waiting; reminders not scheduled")
                    return@runCatching
                }
                val meds = PatientRepo.medications().filter { it.active != false }
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                var scheduled = 0
                val unreadable = mutableListOf<String>()

                for (med in meds) {
                    val id = med.id ?: continue
                    val parsed = MedSchedule.parse(med.time_of_day)
                    if (parsed.unreadable.isNotEmpty()) {
                        unreadable += "${med.name}: ${parsed.unreadable.joinToString()}"
                    }
                    for (slot in parsed.slots) {
                        schedule(context, am, id, med.name ?: "Medicine", med.dosage, slot)
                        scheduled++
                    }
                }
                // A time we could not read means a patient silently gets no
                // reminder for that medicine. Log it loudly; the Medication
                // screen surfaces it too.
                if (unreadable.isNotEmpty()) {
                    Log.w(TAG, "unreadable medication times (no reminder set): $unreadable")
                }
                Log.i(TAG, "scheduled $scheduled reminders across ${meds.size} medications")
            }.onFailure { Log.w(TAG, "could not schedule reminders", it) }
        }
    }

    /**
     * Poll briefly for a restored session. Returns false if none arrives, which
     * is the legitimate signed-out case; the caller then does nothing rather
     * than scheduling an empty schedule and calling it success.
     */
    private suspend fun awaitSession(timeoutMs: Long = 8_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (PatientRepo.appUserId() != null) return true
            kotlinx.coroutines.delay(250)
        }
        return PatientRepo.appUserId() != null
    }

    private fun schedule(
        context: Context,
        am: AlarmManager,
        medId: Int,
        name: String,
        dose: String?,
        slot: MedSchedule.Slot,
    ) {
        val now = Calendar.getInstance()
        val nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val delayMin = MedSchedule.minutesUntil(slot, nowMinutes)
        val triggerAt = System.currentTimeMillis() + delayMin * 60_000L

        val intent = Intent(context, MedReminderReceiver::class.java).apply {
            putExtra(EXTRA_ID, medId)
            putExtra(EXTRA_NAME, name)
            putExtra(EXTRA_DOSE, dose)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            MedSchedule.requestCode(medId, slot),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Repeat daily. setWindow needs no special permission; ±15 min is
        // clinically irrelevant for a daily tablet and lets the OS batch wakeups.
        am.setWindow(AlarmManager.RTC_WAKEUP, triggerAt, 15 * 60_000L, pi)
    }

    private fun ensureChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Medication reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Reminds you when a medicine is due"
                enableVibration(true)
            },
        )
    }

    /** Posts the reminder and re-arms tomorrow's. */
    fun show(context: Context, medId: Int, name: String, dose: String?) {
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, medId,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = if (!dose.isNullOrBlank()) "$name · $dose" else name
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Time for your medicine")
            // Names the medicine and the dose. Nothing about adherence, nothing
            // interpreted — the patient logs what they actually took in the app.
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(medId, notification)
        }.onFailure {
            // Notifications denied (33+) — nothing we can do, and nagging would
            // be worse. The in-app medication list still shows what is due.
            Log.w(TAG, "could not post reminder", it)
        }
    }
}

/** Fires at the scheduled time; posts the notification and re-arms for tomorrow. */
class MedReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(MedReminders.EXTRA_ID, 0)
        val name = intent.getStringExtra(MedReminders.EXTRA_NAME) ?: "Medicine"
        val dose = intent.getStringExtra(MedReminders.EXTRA_DOSE)
        MedReminders.show(context, id, name, dose)
        // Re-arm from the alarm itself rather than relying on the app being
        // opened: a patient who never opens the app still needs tomorrow's dose.
        MedReminders.rescheduleAll(context)
    }
}

/**
 * Alarms do not survive a reboot — Android drops them all. Without this, a
 * patient who restarts their phone silently stops being reminded, and would have
 * no way of knowing.
 */
class BootRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            MedReminders.rescheduleAll(context)
            // Strap presence observation is dropped by the reboot too (Block
            // 3.11). Same reasoning as the alarms above: a patient who restarts
            // their phone must not silently stop being monitored.
            com.hridpindo.app.data.ble.AutoWear.reArm(context)
        }
    }
}
