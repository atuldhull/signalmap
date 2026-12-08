package org.signalmap.cell

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Short-lived motion evidence for quirk detection; no accelerometer data is stored or exported. */
internal class CellMotion(private val manager: SensorManager?) : SensorEventListener {
    private val evidence = MotionEvidence()
    private var registered = false

    fun start() {
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: return
        registered = manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        if (registered) manager?.unregisterListener(this)
        registered = false
    }

    fun isMovingAt(elapsedMs: Long): Boolean = evidence.isMovingAt(elapsedMs)

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        evidence.record(event.timestamp / 1_000_000L, x * x + y * y + z * z)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

internal class MotionEvidence {
    private data class Pulses(val previous: Long, val latest: Long)
    @Volatile private var pulses = Pulses(-1L, -1L)

    fun record(elapsedMs: Long, accelerationSquared: Float) {
        if (accelerationSquared >= 0.64f && elapsedMs > pulses.latest) {
            pulses = Pulses(pulses.latest, elapsedMs)
        }
    }

    fun isMovingAt(elapsedMs: Long): Boolean {
        val (previous, latest) = pulses
        return previous >= 0 && latest - previous <= 2_000L && elapsedMs in previous..(latest + 3_500L)
    }
}
