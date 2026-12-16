package app.phonedropwarning

import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.SensorEventBuilder

/** Synthetic sensor events on the Android main looper, never connected to a device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LifecycleTest {
    private val app get() = RuntimeEnvironment.getApplication() as DropApp
    private val sensors get() = shadowOf(app.getSystemService(SensorManager::class.java))
    private val main get() = shadowOf(Looper.getMainLooper())
    private val accel = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)

    private fun emit(g: Float) {
        main.idleFor(10, TimeUnit.MILLISECONDS)
        val e = SensorEventBuilder.newBuilder().setSensor(accel)
            .setTimestamp(SystemClock.elapsedRealtimeNanos())
            .setValues(floatArrayOf(0f, 0f, g * GRAVITY.toFloat())).build()
        sensors.sendSensorEventToListeners(e, accel)
    }

    private fun awaitIO() {
        repeat(400) {
            main.idle()
            if (!app.lab.busy) return
            Thread.sleep(5)
        }
        fail("Recording IO did not finish")
    }

    @Test fun manualCaptureInterruptAndDeletion() {
        sensors.addSensor(accel)
        val lab = app.lab
        lab.enter()
        awaitIO()
        assertTrue(sensors.listeners.isEmpty())
        lab.prepare()
        main.idleFor(2500, TimeUnit.MILLISECONDS)
        assertTrue(sensors.listeners.isEmpty())
        main.idleFor(600, TimeUnit.MILLISECONDS)
        assertEquals(TestStep.RECORDING, lab.step)
        repeat(4) { emit(1f) }
        lab.leave()
        assertTrue(sensors.listeners.isEmpty())
        assertTrue(lab.samples.isEmpty())
        lab.enter()
        awaitIO()
        assertTrue(lab.ids.isEmpty())
        lab.prepare()
        main.idleFor(3100, TimeUnit.MILLISECONDS)
        repeat(16) { emit(.04f) }
        repeat(9) { emit(1f) }
        lab.finish()
        awaitIO()
        assertEquals(TestStep.REVIEW, lab.step)
        assertEquals(25, lab.samples.size)
        assertTrue(sensors.listeners.isEmpty())
        val id = lab.ids.single()
        lab.navigate(TestStep.LIBRARY)
        lab.open(id)
        awaitIO()
        assertNotNull(firstDetection(lab.samples, Sensitivity.BALANCED))
        lab.delete(null)
        awaitIO()
        assertTrue(lab.samples.isEmpty())
        assertTrue(lab.ids.isEmpty())
        lab.leave()
    }

    @Test fun timeoutSavesOnlyTheRecordingAndRejectsStaleCallbacks() {
        sensors.addSensor(accel)
        val lab = app.lab
        lab.enter()
        awaitIO()
        lab.prepare()
        main.idleFor(3100, TimeUnit.MILLISECONDS)
        val old = sensors.listeners.single()
        emit(1f)
        main.idleFor(15, TimeUnit.SECONDS)
        awaitIO()
        assertEquals(TestStep.REVIEW, lab.step)
        assertEquals(1, lab.samples.size)
        assertTrue(sensors.listeners.isEmpty())
        lab.navigate(TestStep.PLAN)
        lab.prepare()
        main.idleFor(3100, TimeUnit.MILLISECONDS)
        old.onSensorChanged(SensorEventBuilder.newBuilder().setSensor(accel)
            .setTimestamp(SystemClock.elapsedRealtimeNanos()).setValues(floatArrayOf(0f, 0f, 0f)).build())
        lab.finish()
        awaitIO()
        assertEquals(1, lab.ids.size)
        assertEquals(TestStep.PLAN, lab.step)
        lab.leave()
    }

    @Test fun unavailableAccelerometerReturnsToPlan() {
        sensors.setForceListenersToFail(true)
        app.lab.enter()
        awaitIO()
        app.lab.prepare()
        main.idleFor(3100, TimeUnit.MILLISECONDS)
        assertFalse(app.lab.capturing)
        assertTrue(sensors.listeners.isEmpty())
        assertTrue(app.lab.ids.isEmpty())
        app.lab.leave()
    }

    @Test fun monitorRearmsAndNeverPersists() {
        sensors.addSensor(accel)
        val controller = Robolectric.buildService(MonitorService::class.java).create()
        val service = controller.get()
        fun deliver() {
            val command = shadowOf(app).nextStartedService
            assertNotNull(command)
            service.onStartCommand(command, 0, 1)
        }
        fun drop() {
            repeat(16) { emit(.05f) }
            repeat(10) { emit(1f) }
            assertTrue(MonitorService.status.value.ringing)
        }
        MonitorService.start(app, Sensitivity.BALANCED, Tone.ECHO)
        deliver()
        emit(1f)
        assertTrue(MonitorService.status.value.ready)
        assertFalse(MonitorService.status.value.hasGyro)
        app.lab.enter()
        awaitIO()
        app.lab.prepare()
        assertFalse(app.lab.capturing)
        app.lab.leave()
        drop()
        MonitorService.silence(app)
        deliver()
        assertFalse(MonitorService.status.value.ringing)
        repeat(55) { emit(1f) }
        drop()
        MonitorService.stop(app)
        deliver()
        assertTrue(sensors.listeners.isEmpty())
        assertFalse(MonitorService.status.value.running)
        assertFalse(File(app.noBackupFilesDir, "trials").exists())
        controller.destroy()
    }
}
