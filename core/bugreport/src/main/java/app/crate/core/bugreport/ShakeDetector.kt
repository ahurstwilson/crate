package app.crate.core.bugreport

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/** Calls [onShake] after three firm shakes within a second. */
class ShakeDetector(context: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var windowStart = 0L
    private var peaks = 0
    private var lastPeak = 0L
    private var lastShake = 0L

    fun start() {
        accelerometer?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() = sensors.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        if (g < THRESHOLD_G) return
        val now = System.currentTimeMillis()
        if (now - lastPeak < 150) return // same jolt
        lastPeak = now
        if (now - windowStart > 1000) { windowStart = now; peaks = 0 }
        peaks++
        if (peaks >= 3 && now - lastShake > 3000) {
            lastShake = now
            peaks = 0
            onShake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val THRESHOLD_G = 2.5f
    }
}
