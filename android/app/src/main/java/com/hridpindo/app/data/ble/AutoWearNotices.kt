package com.hridpindo.app.data.ble

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.hridpindo.app.MainActivity
import com.hridpindo.app.R

/**
 * The few things the automatic path must *tell* the patient about.
 *
 * Deliberately sparse. The value of automatic capture is that it is silent, and
 * a feature that notifies on every wear teaches people to swipe it away — at
 * which point the one notification that mattered goes with it. So there are
 * exactly two, and both mean **"we did not record, and here is the one thing
 * that would fix it"**:
 *
 * - consent has never been given (or could not be read), so recording is blocked;
 * - the recording was refused, essentially always for storage.
 *
 * A successful automatic wear says nothing here at all: the foreground-service
 * notification the platform already requires is the honest, continuous signal
 * that recording is happening, and duplicating it would be noise.
 */
object AutoWearNotices {

    private const val TAG = "AutoWear"
    private const val CHANNEL_ID = "auto_wear"
    private const val ID_CONSENT = 81
    private const val ID_REFUSED = 82
    private const val ID_DETECTED = 83

    private fun ensureChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.auto_wear_channel),
                // DEFAULT, not HIGH: these are "you may want to act" messages, not
                // anything urgent. Nothing clinical is ever delivered this way.
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    private fun post(context: Context, id: Int, title: String, body: String) {
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
            .onFailure {
                // Notifications denied. Nothing to be done, and nagging would be
                // worse; the Device screen shows the same state when opened.
                Log.w(TAG, "could not post notice", it)
            }
    }

    fun needsConsent(context: Context) = post(
        context,
        ID_CONSENT,
        context.getString(R.string.auto_wear_consent_title),
        context.getString(R.string.auto_wear_consent_body),
    )

    /**
     * "We noticed you were active — was that your session?"
     *
     * Fired when a wear yields activity bouts nobody has reviewed. Asking while
     * the memory is fresh gets a truthful answer; asking a week later gets a
     * guess. It carries no clinical content, only a question.
     */
    fun activityDetected(context: Context, bouts: Int) = post(
        context,
        ID_DETECTED,
        context.getString(R.string.auto_detect_title),
        context.resources.getQuantityString(R.plurals.auto_detect_body, bouts, bouts),
    )

    fun captureRefused(context: Context, reason: String?) = post(
        context,
        ID_REFUSED,
        context.getString(R.string.auto_wear_refused_title),
        reason ?: context.getString(R.string.auto_wear_refused_body),
    )
}
