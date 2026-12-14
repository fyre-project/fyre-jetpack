package dev.fyre.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import dev.fyre.bridge.FyreCapabilityID
import dev.fyre.bridge.FyreDeviceMotionSnapshot
import dev.fyre.bridge.FyreMotionCapability
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Opt-in Android `SensorManager` provider implementing [FyreMotionCapability] for
 * `DeviceMotionEvent` and `DeviceOrientationEvent`.
 *
 * Packaged in its own Gradle module (`:fyre-motion`) so apps that do not need device motion
 * sensors never depend on sensor APIs or sensor permissions.
 */
class FyreMotionProvider private constructor(
    override val capabilityID: String,
    val sampleTimeoutMs: Long,
    private val appContext: Context?,
    private val customSampler: (suspend () -> FyreDeviceMotionSnapshot?)?,
) : FyreMotionCapability {

    /** Creates an Android `SensorManager`-backed device motion provider. */
    constructor(
        context: Context,
        capabilityID: String = FyreCapabilityID.MOTION,
        sampleTimeoutMs: Long = 2_000L,
    ) : this(
        capabilityID = capabilityID,
        sampleTimeoutMs = sampleTimeoutMs.coerceAtLeast(100L),
        appContext = context.applicationContext ?: context,
        customSampler = null,
    )

    /**
     * Creates a provider backed by an injectable suspend sampler so unit tests run
     * deterministically on the JVM without hardware sensors or Robolectric.
     */
    constructor(
        capabilityID: String = FyreCapabilityID.MOTION,
        sampleTimeoutMs: Long = 2_000L,
        sample: suspend () -> FyreDeviceMotionSnapshot?,
    ) : this(
        capabilityID = capabilityID,
        sampleTimeoutMs = sampleTimeoutMs.coerceAtLeast(100L),
        appContext = null,
        customSampler = sample,
    )

    /** Whether hardware motion sensors (or an injected sampler) are available. */
    val isAvailable: Boolean
        get() {
            if (customSampler != null) return true
            val manager = appContext?.getSystemService(SensorManager::class.java) ?: return false
            return manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null ||
                manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null ||
                manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null ||
                manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null
        }

    override suspend fun requestCurrentMotion(): FyreDeviceMotionSnapshot? {
        val sampler = customSampler
        if (sampler != null) {
            return withTimeoutOrNull(sampleTimeoutMs) { sampler() }
        }
        val manager = appContext?.getSystemService(SensorManager::class.java) ?: return null
        return withTimeoutOrNull(sampleTimeoutMs) {
            sampleSensorsOnce(manager)
        }
    }

    private suspend fun sampleSensorsOnce(manager: SensorManager): FyreDeviceMotionSnapshot? {
        val accelSensor = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
            ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val gyroSensor = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val rotSensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (accelSensor == null && gyroSensor == null && rotSensor == null) return null

        return suspendCancellableCoroutine { cont ->
            val finished = AtomicBoolean(false)
            val lock = Any()
            val handlerThread = HandlerThread("fyre-motion-sensor").apply { start() }
            val sensorHandler = Handler(handlerThread.looper)
            var ax = 0.0
            var ay = 0.0
            var az = 0.0
            var gx = 0.0
            var gy = 0.0
            var gz = 0.0
            var roll = 0.0
            var pitch = 0.0
            var yaw = 0.0
            var gotAccel = accelSensor == null
            var gotGyro = gyroSensor == null
            var gotRot = rotSensor == null

            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val snapshotToEmit: FyreDeviceMotionSnapshot? = synchronized(lock) {
                        when (event.sensor.type) {
                            Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER -> {
                                if (event.values.size >= 3) {
                                    ax = event.values[0].toDouble()
                                    ay = event.values[1].toDouble()
                                    az = event.values[2].toDouble()
                                }
                                gotAccel = true
                            }

                            Sensor.TYPE_GYROSCOPE -> {
                                if (event.values.size >= 3) {
                                    gx = event.values[0].toDouble()
                                    gy = event.values[1].toDouble()
                                    gz = event.values[2].toDouble()
                                }
                                gotGyro = true
                            }

                            Sensor.TYPE_ROTATION_VECTOR -> {
                                val rotMatrix = FloatArray(9)
                                val orientation = FloatArray(3)
                                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                                SensorManager.getOrientation(rotMatrix, orientation)
                                yaw = orientation[0].toDouble()
                                pitch = orientation[1].toDouble()
                                roll = orientation[2].toDouble()
                                gotRot = true
                            }
                        }

                        if (gotAccel && gotGyro && gotRot) {
                            FyreDeviceMotionSnapshot(
                                accelerationX = ax,
                                accelerationY = ay,
                                accelerationZ = az,
                                rotationRateAlpha = gz,
                                rotationRateBeta = gx,
                                rotationRateGamma = gy,
                                attitudeRoll = roll,
                                attitudePitch = pitch,
                                attitudeYaw = yaw,
                                timestamp = event.timestamp / 1_000_000_000.0,
                            )
                        } else {
                            null
                        }
                    }

                    if (snapshotToEmit != null && finished.compareAndSet(false, true)) {
                        try {
                            manager.unregisterListener(this)
                        } catch (_: Throwable) {
                        }
                        try {
                            handlerThread.quitSafely()
                        } catch (_: Throwable) {
                        }
                        if (cont.isActive) cont.resume(snapshotToEmit)
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }

            fun cleanup() {
                try {
                    manager.unregisterListener(listener)
                } catch (_: Throwable) {
                }
                try {
                    handlerThread.quitSafely()
                } catch (_: Throwable) {
                }
            }

            cont.invokeOnCancellation {
                if (finished.compareAndSet(false, true)) {
                    cleanup()
                }
            }

            try {
                accelSensor?.let { manager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI, sensorHandler) }
                gyroSensor?.let { manager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI, sensorHandler) }
                rotSensor?.let { manager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI, sensorHandler) }
            } catch (_: Throwable) {
                if (finished.compareAndSet(false, true)) {
                    cleanup()
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }
}
