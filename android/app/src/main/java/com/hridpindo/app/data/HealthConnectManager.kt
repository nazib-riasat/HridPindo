package com.hridpindo.app.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant

/** Health Connect availability + permission state, surfaced to the UI. */
enum class HcStatus { UNKNOWN, UNAVAILABLE, NEEDS_PERMISSION, READY }

/** Best contiguous walking window: total [steps] and when that window began. */
data class PeakWalk(val steps: Int, val windowStart: Instant)

/**
 * Reads the phone's **step history** from Health Connect (the OS already counts steps all day at
 * near-zero battery, no foreground test needed) and derives the patient's best sustained walking
 * window — the basis for the *passive* 6-minute-walk estimate. This is wellness-grade and is stored
 * separately from the supervised, timed 6MWT (see [PatientRepo.logPassiveWalk]); it must never be
 * conflated with it.
 *
 * We only ever READ steps. Health Connect has no sit-to-stand data type, so the stand/sit (STS)
 * test cannot be auto-detected this way — it stays a supervised, pose-based test.
 */
class HealthConnectManager(private val context: Context) {

    /** The single read permission this feature needs. */
    val permissions: Set<String> = setOf(HealthPermission.getReadPermission(StepsRecord::class))

    private fun sdkStatus(): Int = HealthConnectClient.getSdkStatus(context)

    private fun clientOrNull(): HealthConnectClient? =
        if (sdkStatus() == HealthConnectClient.SDK_AVAILABLE) HealthConnectClient.getOrCreate(context) else null

    /** UNAVAILABLE (not installed / unsupported), NEEDS_PERMISSION, or READY. */
    suspend fun status(): HcStatus {
        val client = clientOrNull() ?: return HcStatus.UNAVAILABLE
        return try {
            val granted = client.permissionController.getGrantedPermissions()
            if (granted.containsAll(permissions)) HcStatus.READY else HcStatus.NEEDS_PERMISSION
        } catch (_: Exception) {
            HcStatus.UNAVAILABLE
        }
    }

    /**
     * The best [windowMin]-minute stretch of steps between [start] and [end], or null when Health
     * Connect is unavailable / unpermissioned, the range is shorter than the window, or no walking
     * is detected. Builds a dense per-minute array (gaps filled with 0) and runs [WalkWindow.peak].
     */
    suspend fun peakWalk(start: Instant, end: Instant, windowMin: Int = 6): PeakWalk? {
        val client = clientOrNull() ?: return null
        return try {
            val totalMin = Duration.between(start, end).toMinutes().toInt()
            if (totalMin < windowMin) return null
            val perMinute = IntArray(totalMin)
            val buckets = client.aggregateGroupByDuration(
                AggregateGroupByDurationRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                    timeRangeFilter = TimeRangeFilter.between(start, end),
                    timeRangeSlicer = Duration.ofMinutes(1),
                ),
            )
            for (b in buckets) {
                val idx = Duration.between(start, b.startTime).toMinutes().toInt()
                if (idx in 0 until totalMin) {
                    perMinute[idx] = (b.result[StepsRecord.COUNT_TOTAL] ?: 0L).toInt()
                }
            }
            val (peakSteps, startIdx) = WalkWindow.peak(perMinute, windowMin)
            if (startIdx < 0 || peakSteps <= 0) return null
            PeakWalk(peakSteps, start.plus(Duration.ofMinutes(startIdx.toLong())))
        } catch (_: Exception) {
            null
        }
    }
}
