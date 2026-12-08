package org.signalmap.position

import android.Manifest.permission.ACTIVITY_RECOGNITION
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build

/**
 * The phone's step detector plus its heading. Heading comes from the game rotation vector (gyro + accelerometer,
 * no compass): steel and wiring indoors bend the compass, and StepTracker learns the plan's rotation from taps
 * anyway, so true north is not needed. [onStep] gets elapsedRealtime ms and the heading in radians.
 */
class StepSensors(private val ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val stepSensor = sm?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
    private val rotSensor = sm?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val m = FloatArray(9)
    private val o = FloatArray(3)
    @Volatile private var heading = Double.NaN
    private var onStep: ((Long, Double) -> Unit)? = null

    val available: Boolean get() = stepSensor != null && rotSensor != null

    fun permitted(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || ctx.checkSelfPermission(ACTIVITY_RECOGNITION) == PERMISSION_GRANTED

    /** False (and taps only) if the phone has no step detector or the permission was refused. */
    fun start(onStep: (elapsedMs: Long, heading: Double) -> Unit): Boolean {
        if (!available || !permitted()) return false
        this.onStep = onStep; heading = Double.NaN
        sm!!.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_GAME)
        sm.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_FASTEST)
        return true
    }

    fun stop() { sm?.unregisterListener(this); onStep = null }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_STEP_DETECTOR) {
            if (!heading.isNaN()) onStep?.invoke(e.timestamp / 1_000_000, heading)
        } else {
            SensorManager.getRotationMatrixFromVector(m, e.values)
            SensorManager.getOrientation(m, o)
            heading = o[0].toDouble()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
}
