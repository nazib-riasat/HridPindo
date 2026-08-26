package com.hridpindo.app.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Wraps the hardware `TYPE_STEP_COUNTER` (cumulative since boot, near-zero battery) and
 * streams **steps-since-start** to a callback. Step COUNT is the reliable phone metric
 * (bias ≈ −7%); distance is derived elsewhere as steps × calibrated step length.
 * Requires the ACTIVITY_RECOGNITION runtime permission (API 29+).
 */
class StepCounter(context: Context) {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val sensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private var baseline = -1L
    private var listener: SensorEventListener? = null

    val available: Boolean get() = sensor != null

    fun start(onSteps: (Int) -> Unit) {
        val s = sensor ?: return
        baseline = -1L
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val total = e.values.firstOrNull()?.toLong() ?: return
                if (baseline < 0) baseline = total
                onSteps((total - baseline).toInt().coerceAtLeast(0))
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        listener = l
        sm?.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        listener?.let { sm?.unregisterListener(it) }
        listener = null
    }
}
