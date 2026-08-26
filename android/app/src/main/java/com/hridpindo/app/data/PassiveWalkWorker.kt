package com.hridpindo.app.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Best-effort background recompute of the passive 6-minute peak walk, so the metric keeps updating
 * even when the patient hasn't opened the app today. This is intentionally low-stakes: if the user
 * isn't signed in, Health Connect isn't ready, or no walking is found, it's a clean no-op.
 *
 * Caveat (OEM-fragile): periodic WorkManager jobs are throttled and may be killed on aggressive
 * battery-saver OEMs, so the app-open path ([WalkTestViewModel.refreshPassive]) remains the reliable
 * one. Dedup with [SettingsStore] keeps this idempotent against that path.
 */
class PassiveWalkWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            // Not signed in (or session not yet loaded in this process) → nothing to write.
            PatientRepo.appUserId() ?: return Result.success()

            val hc = HealthConnectManager(applicationContext)
            if (hc.status() != HcStatus.READY) return Result.success()

            val store = SettingsStore(applicationContext)
            val zone = ZoneId.systemDefault()
            val now = Instant.now()
            val startOfDay = LocalDate.now(zone).atStartOfDay(zone).toInstant()
            val peak = hc.peakWalk(startOfDay, now, WINDOW_MIN) ?: return Result.success()

            val stepLen = store.stepLengthFlow.first()
            val dist = if (stepLen != null) peak.steps * stepLen else null
            val today = LocalDate.now(zone).toString()
            val lastDate = store.passiveWalkDateFlow.first()
            val lastSteps = store.passiveWalkStepsFlow.first()
            if (today != lastDate || peak.steps > lastSteps) {
                PatientRepo.logPassiveWalk(peak.steps, dist, stepLen, peak.windowStart.toString())
                store.setPassiveWalkLast(today, peak.steps)
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE = "passive_walk_daily"
        private const val WINDOW_MIN = 6

        /** Idempotent (KEEP): safe to call on every app open once Health Connect is granted. */
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<PassiveWalkWorker>(6, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE, ExistingPeriodicWorkPolicy.KEEP, req,
            )
        }
    }
}
