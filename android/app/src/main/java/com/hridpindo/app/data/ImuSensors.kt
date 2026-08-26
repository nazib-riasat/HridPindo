package com.hridpindo.app.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Streams phone IMU samples: linear acceleration (gravity removed, falls back to raw
 * accelerometer) + gyroscope (rad/s). Motion sensors need NO runtime permission.
 * ~50 Hz (SENSOR_DELAY_GAME); timestamps are nanoseconds. Feeds the movement DSP
 * (sit-to-stand, turn detection) — see mobile_only_CR.md Part 3.
 */
class ImuSensors(context: Context) {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accel: Sensor? =
        sm?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var listener: SensorEventListener? = null

    val available: Boolean get() = accel != null && gyro != null

    /** onAccel/onGyro: (tNanos, x, y, z). Accel is m/s² (gravity removed if linear-accel available). */
    fun start(
        onAccel: (Long, Double, Double, Double) -> Unit,
        onGyro: (Long, Double, Double, Double) -> Unit,
    ) {
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                when (e.sensor.type) {
                    Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER ->
                        onAccel(e.timestamp, e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
                    Sensor.TYPE_GYROSCOPE ->
                        onGyro(e.timestamp, e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        listener = l
        accel?.let { sm?.registerListener(l, it, SensorManager.SENSOR_DELAY_GAME) }
        gyro?.let { sm?.registerListener(l, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        listener?.let { sm?.unregisterListener(it) }
        listener = null
    }
}
