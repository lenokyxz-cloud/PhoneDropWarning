package app.phonedropwarning

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.sqrt

const val GRAVITY = 9.80665

fun magnitude(x: Float, y: Float, z: Float): Double =
    sqrt(x.toDouble() * x + y.toDouble() * y + z.toDouble() * z)

/** Call only on the main thread. Never expose Sensor objects or queue copies of events. */
class SensorFeed(context: Context) {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var active: SensorEventListener? = null
    var hasGyro = false
        private set

    fun start(onSample: (isGyro: Boolean, tNs: Long, x: Float, y: Float, z: Float) -> Unit): Boolean {
        stop()
        val sm = manager ?: return false
        val from = SystemClock.elapsedRealtimeNanos()
        val callback = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (active !== this || event.timestamp < from) return
                val rotation = when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> false
                    Sensor.TYPE_GYROSCOPE -> true
                    else -> return
                }
                val v = event.values
                if (v.size < 3 || !v[0].isFinite() || !v[1].isFinite() || !v[2].isFinite()) return
                onSample(rotation, event.timestamp, v[0], v[1], v[2])
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        fun register(type: Int): Boolean {
            for (wake in listOf(true, false)) {
                try {
                    val sensor = sm.getDefaultSensor(type, wake) ?: continue
                    if (sm.registerListener(callback, sensor, 10_000, 0, main)) return true
                } catch (_: RuntimeException) {
                    // A device may reject one variant. Only try the other variant of this sensor.
                }
            }
            return false
        }
        active = callback
        if (!register(Sensor.TYPE_ACCELEROMETER)) {
            stop()
            return false
        }
        hasGyro = register(Sensor.TYPE_GYROSCOPE)
        return true
    }

    fun stop() {
        val listener = active
        active = null
        hasGyro = false
        if (listener != null) manager?.unregisterListener(listener)
    }
}
