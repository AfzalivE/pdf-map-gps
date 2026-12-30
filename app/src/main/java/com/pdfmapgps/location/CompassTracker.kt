package com.pdfmapgps.location

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Streams smoothed compass azimuth in degrees clockwise from Magnetic North [0, 360).
 * Uses TYPE_ROTATION_VECTOR when available, falling back to accelerometer + magnetometer.
 */
class CompassTracker(private val context: Context) {

    fun azimuthDegreesFlow(): Flow<Float> = callbackFlow {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (sensorManager == null) {
            close()
            return@callbackFlow
        }

        val rotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magnet = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        if (rotationVector == null && (accel == null || magnet == null)) {
            close()
            return@callbackFlow
        }

        val rotationMatrix = FloatArray(9)
        val orientation = FloatArray(3)
        var lastAccel: FloatArray? = null
        var lastMagnet: FloatArray? = null

        // Low-pass filter on unit circle (sin, cos) to avoid 0/360 wraparound jitter
        var smoothedSin = 0.0
        var smoothedCos = 1.0
        var initialized = false
        val alpha = 0.18

        fun emitAzimuth(rad: Float) {
            val s = sin(rad.toDouble())
            val c = cos(rad.toDouble())
            if (!initialized) {
                smoothedSin = s
                smoothedCos = c
                initialized = true
            } else {
                smoothedSin += alpha * (s - smoothedSin)
                smoothedCos += alpha * (c - smoothedCos)
            }
            val deg = (((Math.toDegrees(atan2(smoothedSin, smoothedCos)) % 360.0) + 360.0) % 360.0).toFloat()
            trySend(deg)
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                        SensorManager.getOrientation(rotationMatrix, orientation)
                        emitAzimuth(orientation[0])
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        lastAccel = event.values.clone()
                        val m = lastMagnet ?: return
                        if (SensorManager.getRotationMatrix(rotationMatrix, null, lastAccel, m)) {
                            SensorManager.getOrientation(rotationMatrix, orientation)
                            emitAzimuth(orientation[0])
                        }
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        lastMagnet = event.values.clone()
                        val a = lastAccel ?: return
                        if (SensorManager.getRotationMatrix(rotationMatrix, null, a, lastMagnet)) {
                            SensorManager.getOrientation(rotationMatrix, orientation)
                            emitAzimuth(orientation[0])
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        if (rotationVector != null) {
            sensorManager.registerListener(listener, rotationVector, SensorManager.SENSOR_DELAY_UI)
        } else {
            sensorManager.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
            sensorManager.registerListener(listener, magnet, SensorManager.SENSOR_DELAY_UI)
        }

        awaitClose {
            sensorManager.unregisterListener(listener)
        }
    }
}
