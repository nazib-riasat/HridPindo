package com.hridpindo.app.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.hridpindo.app.MainActivity
import com.hridpindo.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Reminders for functional tests a doctor assigned.
 *
 * ### Why this exists
 * A doctor could assign a test and the patient had no way to learn of it except
 * by opening the app and scrolling. `rehab_functional_tests` recorded *that* a
 * test was assigned but never *when* it was due, so nothing could be scheduled.
 * MIGRATION 2026-08-19 (B) adds `due_on`; this turns that date into a
 * notification that opens the screen which performs the test.
 *
 * ### Deliberately on-device, like [MedReminders]
 * No server, no network, no data cost. A patient with no connectivity for a
 * week still gets reminded, and Google is never told that a cardiac patient has
 * a walk test on Tuesday.
 *
 * ### Why `setWindow` rather than an exact alarm
 * Exact alarms need `SCHEDULE_EXACT_ALARM`, which Play restricts and which this
 * does not warrant: a rehabilitation test is a thing to do today, not at 09:00
 * precisely. A 30-minute window needs no permission and survives Doze better.
 *
 * ### What it does NOT do
 * It never says the test is overdue, and it never repeats. One reminder, on the
 * day. Nagging a cardiac patient about a missed test is the behaviour that makes
 * people put the phone in a drawer, and the dashboard card is always there for
 * anyone who wants to catch up.
 */
object TestReminders {

    private const val TAG = "TestReminders"
    private const val CHANNEL_ID = "test_reminders"

    /** Local hour used when the doctor set a date but no time. */
    const val DEFAULT_HOUR = 9

    const val EXTRA_ID = "rft_id"
    const val EXTRA_NAME = "test_name"
    const val EXTRA_ROUTE = "route"

    /**
     * Alarm request codes are shared across the whole app, so test reminders are
     * offset well clear of medication ones (which use the medication row id).
     */
    private const val REQUEST_BASE = 900_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Re-reads the assignments and arms one alarm per test that is due today or
     * later. Safe to call repeatedly: each alarm is keyed on the assignment id,
     * so re-arming replaces rather than duplicates.
     */
    fun rescheduleAll(context: Context) {
        scope.launch {
            // Runs at app start and after boot, both of which can beat the
            // session restore. Without waiting, this silently schedules nothing
            // — the same race that C23/C29 produced on the auto-wear path.
            if (!awaitSession()) {
                Log.i(TAG, "no session yet; skipping test reminder scheduling")
                return@launch
            }
            val due = runCatching { PatientRepo.outstandingTests() }.getOrElse {
                Log.w(TAG, "could not read assigned tests", it); return@launch
            }
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            var armed = 0
            for (a in due) {
                val id = a.id ?: continue
                val date = a.due_on ?: continue          // no date = no reminder
                val at = triggerAtMillis(date, a.due_hour ?: DEFAULT_HOUR) ?: continue
                if (at <= System.currentTimeMillis()) continue   // never fire in the past
                val name = a.functional_tests?.test_type ?: "your test"
                schedule(context, am, id, name, routeFor(name), at)
                armed++
            }
            Log.i(TAG, "scheduled $armed test reminder(s) of ${due.size} assigned")
        }
    }

    /** Polls briefly for a restored Supabase session. */
    private suspend fun awaitSession(timeoutMs: Long = 8_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (PatientRepo.appUserId() != null) return true
            delay(500)
        }
        return PatientRepo.appUserId() != null
    }

    /**
     * `yyyy-MM-dd` plus a local hour, as epoch millis. Returns null on anything
     * unparseable rather than guessing a date, because a reminder on the wrong
     * day is worse than no reminder.
     */
    fun triggerAtMillis(dueOn: String, hour: Int, now: Calendar = Calendar.getInstance()): Long? {
        val parts = dueOn.trim().split("-")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        val c = now.clone() as Calendar
        c.set(Calendar.YEAR, y)
        c.set(Calendar.MONTH, m - 1)
        c.set(Calendar.DAY_OF_MONTH, d)
        c.set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /**
     * Which screen performs a given test. Matched on the catalogue's free-text
     * `test_type`, which is clinician-entered with no controlled vocabulary, so
     * anything unrecognised goes to the movement picker rather than nowhere.
     */
    fun routeFor(testType: String): String {
        val t = testType.lowercase()
        return when {
            "6mwt" in t || "2mwt" in t || "walk" in t || "minute" in t -> "walk_test"
            "sit" in t || "sts" in t || "stand" in t || "tug" in t ||
                "timed" in t || "gait" in t -> "movement_test"
            "resting" in t || "heart rate" in t -> "measure_hr"
            else -> "movement_test"
        }
    }

    private fun schedule(
        context: Context,
        am: AlarmManager,
        rftId: Int,
        name: String,
        route: String,
        triggerAt: Long,
    ) {
        val intent = Intent(context, TestReminderReceiver::class.java).apply {
            putExtra(EXTRA_ID, rftId)
            putExtra(EXTRA_NAME, name)
            putExtra(EXTRA_ROUTE, route)
        }
        val pi = PendingIntent.getBroadcast(
            context, REQUEST_BASE + rftId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.setWindow(AlarmManager.RTC_WAKEUP, triggerAt, 30 * 60_000L, pi)
    }

    private fun ensureChannel(context: Context) {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Test reminders",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Reminds you when your doctor has asked for a test"
                enableVibration(true)
            },
        )
    }

    /**
     * Posts the reminder. Tapping it opens the screen that performs the test,
     * not a list: the whole point is that the patient does not have to find it.
     */
    fun show(context: Context, rftId: Int, name: String, route: String) {
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, REQUEST_BASE + rftId,
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(EXTRA_ROUTE, route)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Your doctor asked for a test")
            // Names the test and nothing else. No result, no interpretation, no
            // suggestion that anything is wrong.
            .setContentText(name)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(REQUEST_BASE + rftId, notification)
        }.onFailure {
            // Notifications denied on 33+. The dashboard card still lists it,
            // which is why that card is not conditional on this working.
            Log.w(TAG, "could not post test reminder", it)
        }
    }
}

/** Fires on the due date and posts the reminder. Deliberately does not re-arm. */
class TestReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(TestReminders.EXTRA_ID, 0)
        val name = intent.getStringExtra(TestReminders.EXTRA_NAME) ?: "your test"
        val route = intent.getStringExtra(TestReminders.EXTRA_ROUTE) ?: "movement_test"
        TestReminders.show(context, id, name, route)
    }
}
