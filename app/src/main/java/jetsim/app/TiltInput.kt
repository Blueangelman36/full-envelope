package jetsim.app

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Turns the phone's tilt into stick commands. Hold the phone in landscape like a
 * steering wheel: turn it to roll, tip the top edge away to push the nose down,
 * towards you to pull up. "Centre" is wherever the phone was when [calibrate] last ran.
 *
 * Uses the gravity sensor (accelerometer as a fallback), which reads the direction
 * of "up" in the phone's own axes.
 */
class TiltInput(private val sensors: SensorManager, private val rotation: () -> Int) : SensorEventListener {
    @Volatile var roll = 0.0; private set
    @Volatile var pitch = 0.0; private set
    @Volatile var available = false; private set

    private var neutralPitch = Double.NaN
    private var calibrateRequested = true
    private var sx = 0.0
    private var sy = 0.0
    private var sz = 0.0
    private var hasReading = false

    fun start() {
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        available = sensor != null
        if (sensor != null) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() = sensors.unregisterListener(this)

    fun calibrate() {
        calibrateRequested = true
    }

    override fun onSensorChanged(event: SensorEvent) {
        val gx = event.values[0].toDouble()
        val gy = event.values[1].toDouble()
        val gz = event.values[2].toDouble()
        // Into screen axes: x right, y up, z out of the screen.
        val (x, y) = when (rotation()) {
            Surface.ROTATION_90 -> Pair(-gy, gx)
            Surface.ROTATION_180 -> Pair(-gx, -gy)
            Surface.ROTATION_270 -> Pair(gy, -gx)
            else -> Pair(gx, gy)
        }
        // Light smoothing; the raw accelerometer fallback is noisy.
        val k = if (event.sensor.type == Sensor.TYPE_GRAVITY) 0.5 else 0.15
        if (!hasReading) {
            sx = x; sy = y; sz = gz; hasReading = true
        } else {
            sx += (x - sx) * k; sy += (y - sy) * k; sz += (gz - sz) * k
        }

        val tiltBack = atan2(sz, sy)                        // 0 upright, +90 deg lying flat
        val wheel = atan2(-sx, sqrt(sy * sy + sz * sz))     // + turned clockwise
        if (calibrateRequested || neutralPitch.isNaN()) {
            neutralPitch = tiltBack
            calibrateRequested = false
        }
        val sensitivity = FlightSession.settings.tiltSensitivity
        roll = shape(wheel / Math.toRadians(sensitivity.rollFullDeg))
        pitch = shape(-(tiltBack - neutralPitch) / Math.toRadians(sensitivity.pitchFullDeg))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** A small dead zone, then a gentle curve: fine control near centre, full deflection at the end. */
    private fun shape(v: Double): Double {
        val a = abs(v)
        if (a < 0.04) return 0.0
        val t = ((a - 0.04) / 0.96).coerceAtMost(1.0)
        return sign(v) * t * (0.45 + 0.55 * t)
    }
}
