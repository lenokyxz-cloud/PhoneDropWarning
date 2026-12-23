package app.phonedropwarning

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowMediaSession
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

    @Implements(NotificationManager::class)
    class AlarmManagerShadow : ShadowNotificationManager() {
        companion object { var allowed = true }

        @Implementation(minSdk = 34)
        protected fun canUseFullScreenIntent(): Boolean = allowed
    }

    // Robolectric's MediaSession constructor is empty. Simulate the system handing
    // a request to our provider; actual hardware routing still needs a device test.
    @Implements(MediaSession::class)
    class KeySession : ShadowMediaSession() {
        companion object {
            var last: KeySession? = null
            var refuse = false
        }
        var controls: VolumeProvider? = null
        var enabled = false
        var released = false
        var listener: MediaSession.Callback? = null
        var playback = PlaybackState.STATE_NONE

        @Implementation
        protected fun setCallback(value: MediaSession.Callback?, handler: Handler?) {
            check(handler?.looper == Looper.getMainLooper())
            listener = value
            last = this
        }
        @Implementation protected fun setCallback(value: MediaSession.Callback?) { listener = value }
        @Implementation protected fun setPlaybackToRemote(value: VolumeProvider) {
            if (refuse) throw UnsupportedOperationException()
            controls = value
        }
        @Implementation protected fun setActive(value: Boolean) { enabled = value }
        @Implementation protected fun setPlaybackState(value: PlaybackState) { playback = value.state }
        @Implementation protected fun release() { released = true }

        fun provider(): VolumeProvider {
            assertTrue(enabled)
            assertNotNull(listener)
            assertEquals(PlaybackState.STATE_PLAYING, playback)
            return requireNotNull(controls).also { assertEquals(VolumeProvider.VOLUME_CONTROL_RELATIVE, it.volumeControl) }
        }

        fun assertReleased() {
            assertNull(listener)
            assertFalse(enabled)
            assertTrue(released)
        }
    }

    private val manager get() = requireNotNull(app.getSystemService(NotificationManager::class.java))
    private val alert get() = shadowOf(manager).getNotification(AlarmNotifications.ID)

    private fun deliver(service: MonitorService) {
        service.onStartCommand(requireNotNull(shadowOf(app).nextStartedService), 0, 1)
        main.idle()
    }

    private fun triggerAlarm() {
        repeat(55) { emit(1f) }
        repeat(16) { emit(.05f) }
        repeat(10) { emit(1f) }
        assertTrue(MonitorService.status.value.ringing)
    }

    private fun whileMonitoring(fullScreen: Boolean, test: (MonitorService) -> Unit) {
        AlarmManagerShadow.allowed = fullScreen
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        sensors.addSensor(accel)
        val controller = Robolectric.buildService(MonitorService::class.java).create()
        try {
            MonitorService.start(app, Sensitivity.BALANCED, Tone.ECHO)
            deliver(controller.get())
            assertNull(alert)
            test(controller.get())
        } finally {
            controller.destroy()
        }
        assertNull(alert)
    }

    @Test
    @Config(shadows = [AlarmManagerShadow::class, AudioOptionsTest.PcmTrack::class])
    fun lockedAlarmWindowHandlesBothVolumeKeysAndClosesAfterEachAlarm() = whileMonitoring(true) { service ->
        assertTrue(AlarmAccess.read(app).fullScreen)
        for (key in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN)) {
            triggerAlarm()
            val alarm = requireNotNull(alert)
            assertEquals(Notification.CATEGORY_ALARM, alarm.category)
            assertEquals(Notification.VISIBILITY_PUBLIC, alarm.visibility)
            assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(alarm.channelId).importance)
            assertNull(manager.getNotificationChannel(alarm.channelId).sound)
            val pending = requireNotNull(alarm.fullScreenIntent)
            val monitor = shadowOf(service).lastForegroundNotification
            assertEquals(alarm.contentIntent, monitor.contentIntent)
            assertEquals(alarm.contentIntent, monitor.actions.single().actionIntent)
            assertTrue(monitor.contentIntent.isService)
            val intent = shadowOf(pending).savedIntent
            assertEquals(AlarmActivity::class.java.name, intent.component?.className)
            Robolectric.buildActivity(AlarmActivity::class.java, intent).use { window ->
                val page = window.setup().windowFocusChanged(false).get()
                assertTrue(shadowOf(page).showWhenLocked)
                assertTrue(shadowOf(page).turnScreenOn)
                assertFalse(page.isFinishing)
                page.onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key))
                assertNull(shadowOf(app).nextStartedService)
                window.windowFocusChanged(true)
                page.onKeyDown(KeyEvent.KEYCODE_POWER, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_POWER))
                assertNull(shadowOf(app).nextStartedService)
                assertTrue(page.onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key)))
                assertTrue(page.onKeyUp(key, KeyEvent(KeyEvent.ACTION_UP, key)))
                deliver(service)
                assertTrue(page.isFinishing)
                assertNull(alert)
                assertFalse(MonitorService.status.value.ringing)
                assertTrue(MonitorService.status.value.running)
            }
        }
    }

    @Test
    @Config(shadows = [AlarmManagerShadow::class, AudioOptionsTest.PcmTrack::class])
    fun deniedFullScreenStillAllowsOneTapSilenceAndRejectsStaleControls() = whileMonitoring(false) { service ->
        assertFalse(AlarmAccess.read(app).fullScreen)
        triggerAlarm()
        val alarm = requireNotNull(alert)
        assertNull(alarm.fullScreenIntent)
        val stalePage = shadowOf(AlarmNotifications.page(app, MonitorService.status.value.alarmId)).savedIntent
        val monitor = shadowOf(service).lastForegroundNotification
        assertEquals(alarm.contentIntent, monitor.contentIntent)
        assertEquals(alarm.contentIntent, alarm.actions.single().actionIntent)
        assertTrue(alarm.contentIntent.isService)
        assertTrue(alarm.contentIntent.isImmutable)
        monitor.contentIntent.send()
        deliver(service)
        assertNull(alert)
        assertTrue(MonitorService.status.value.running)
        assertFalse(MonitorService.status.value.ringing)
        triggerAlarm()
        val next = requireNotNull(alert)
        alarm.actions.single().actionIntent.send()
        deliver(service)
        assertTrue(MonitorService.status.value.ringing)
        Robolectric.buildActivity(AlarmActivity::class.java, stalePage).use {
            val expired = it.create().get()
            assertTrue(expired.isFinishing)
            assertFalse(shadowOf(expired).turnScreenOn)
        }
        next.actions.single().actionIntent.send()
        deliver(service)
        assertFalse(MonitorService.status.value.ringing)
        assertNull(alert)
    }

    @Test
    @Config(shadows = [AlarmManagerShadow::class, AudioOptionsTest.PcmTrack::class, KeySession::class])
    fun backgroundVolumeRequestsStopOnlyTheCurrentAlarmWithoutWindowOrNotifications() = whileMonitoring(false) { service ->
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val audio = requireNotNull(app.getSystemService(AudioManager::class.java))
        val streams = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM)
        val before = streams.map(audio::getStreamVolume)
        var old: VolumeProvider? = null
        for (direction in listOf(AudioManager.ADJUST_LOWER, AudioManager.ADJUST_RAISE)) {
            triggerAlarm()
            assertNull(alert)
            val session = requireNotNull(KeySession.last)
            val provider = session.provider()
            old?.onAdjustVolume(direction)
            provider.onAdjustVolume(AudioManager.ADJUST_SAME)
            provider.onAdjustVolume(AudioManager.ADJUST_MUTE)
            provider.onSetVolumeTo(0)
            main.idle()
            assertTrue(MonitorService.status.value.ringing)
            provider.onAdjustVolume(direction)
            provider.onAdjustVolume(direction)
            main.idle()
            session.assertReleased()
            assertTrue(MonitorService.status.value.running)
            assertFalse(MonitorService.status.value.ringing)
            assertEquals(before, streams.map(audio::getStreamVolume))
            assertNull(shadowOf(app).nextStartedActivity)
            old = provider
        }
        MonitorService.stop(app)
        deliver(service)
    }

    @Test
    @Config(shadows = [AlarmManagerShadow::class, AudioOptionsTest.PcmTrack::class, KeySession::class])
    fun sessionFailureNeverStopsAudioOrNotificationControl() = whileMonitoring(true) { service ->
        KeySession.refuse = true
        try {
            triggerAlarm()
            requireNotNull(KeySession.last).assertReleased()
            assertNull(MonitorService.status.value.message)
            assertTrue(MonitorService.status.value.ringing)
            requireNotNull(alert).contentIntent.send()
            deliver(service)
            assertFalse(MonitorService.status.value.ringing)
        } finally {
            KeySession.refuse = false
        }
    }

    @Test
    @Config(shadows = [AlarmManagerShadow::class, AudioOptionsTest.PcmTrack::class, KeySession::class])
    fun audioInterruptionReleasesVolumeControlsAndOldCallbacksCannotStopResumedPlayback() {
        val audio = shadowOf(requireNotNull(app.getSystemService(AudioManager::class.java)))
        KeySession.last = null
        val preview = AlertSound(app)
        assertTrue(preview.play(Tone.ECHO, false, AlertProfile()) { fail("Preview handled a key") })
        assertNull(KeySession.last)
        preview.stop()
        whileMonitoring(false) { service ->
            assertNull(KeySession.last)
            triggerAlarm()
            val focus = audio.lastAudioFocusRequest.listener
            val first = requireNotNull(KeySession.last)
            val old = first.provider()
            focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            first.assertReleased()
            assertTrue(MonitorService.status.value.ringing)
            focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            val resumed = requireNotNull(KeySession.last)
            resumed.provider()
            assertNotSame(first, resumed)
            old.onAdjustVolume(AudioManager.ADJUST_LOWER)
            main.idle()
            assertTrue(MonitorService.status.value.ringing)
            focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            resumed.assertReleased()
            assertNotNull(MonitorService.status.value.message)
            requireNotNull(alert).contentIntent.send()
            deliver(service)
            assertFalse(MonitorService.status.value.ringing)
            triggerAlarm()
            requireNotNull(KeySession.last).provider()
        }
        requireNotNull(KeySession.last).assertReleased()
    }

    @Test
    @Config(shadows = [AlarmManagerShadow::class, AudioOptionsTest.PcmTrack::class, KeySession::class])
    fun keyTestNeverSamplesOrRequestsFullScreenAndCanBeCancelledOrTimeOut() {
        AlarmManagerShadow.allowed = true
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        sensors.addSensor(accel)
        val controller = Robolectric.buildService(MonitorService::class.java).create()
        val service = controller.get()
        fun start() {
            KeySession.last = null
            MonitorService.testKeys(app, Tone.DOUBLE, AlertProfile(true, 70, 0))
            deliver(service)
            main.idleFor(4900, TimeUnit.MILLISECONDS)
            assertTrue(MonitorService.status.value.testingKeys)
            assertNull(MonitorService.status.value.keyTestResult)
            assertFalse(MonitorService.status.value.ringing)
            assertTrue(sensors.listeners.isEmpty())
            assertNull(KeySession.last)
        }
        try {
            start()
            MonitorService.stop(app)
            deliver(service)
            main.idleFor(1, TimeUnit.SECONDS)
            assertFalse(MonitorService.status.value.running)
            assertNull(KeySession.last)
            start()
            main.idleFor(150, TimeUnit.MILLISECONDS)
            assertTrue(MonitorService.status.value.ringing)
            assertTrue(sensors.listeners.isEmpty())
            assertNull(requireNotNull(alert).fullScreenIntent)
            val first = requireNotNull(KeySession.last)
            first.provider().onAdjustVolume(AudioManager.ADJUST_RAISE)
            main.idle()
            first.assertReleased()
            assertFalse(MonitorService.status.value.running)
            assertTrue(MonitorService.status.value.keyTestResult!!.contains("已收到"))
            MonitorService.dismissTestResult()
            assertNull(MonitorService.status.value.keyTestResult)
            assertNull(alert)
            start()
            main.idleFor(15, TimeUnit.SECONDS)
            assertTrue(MonitorService.status.value.ringing)
            main.idleFor(200, TimeUnit.MILLISECONDS)
            assertFalse(MonitorService.status.value.running)
            assertTrue(MonitorService.status.value.keyTestResult!!.contains("自动停止"))
            requireNotNull(KeySession.last).assertReleased()
            assertNull(alert)
            assertTrue(sensors.listeners.isEmpty())
            assertFalse(File(app.noBackupFilesDir, "trials").exists())
        } finally {
            MonitorService.dismissTestResult()
            controller.destroy()
        }
    }

    @Test
    @Config(shadows = [AlarmManagerShadow::class, AudioOptionsTest.PcmTrack::class])
    fun blockedNotificationsDoNotDisableAudioAndStopRemovesActiveAlert() = whileMonitoring(true) { service ->
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        triggerAlarm()
        assertNull(alert)
        assertNull(MonitorService.status.value.message)
        MonitorService.silence(app)
        deliver(service)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        triggerAlarm()
        assertNotNull(alert)
        MonitorService.stop(app)
        deliver(service)
        assertFalse(MonitorService.status.value.running)
        assertNull(alert)
    }

    private fun emit(g: Float) {
        main.idleFor(10, TimeUnit.MILLISECONDS)
        val e = SensorEventBuilder.newBuilder().setSensor(accel)
            .setTimestamp(SystemClock.elapsedRealtimeNanos())
            .setValues(floatArrayOf(0f, 0f, g * GRAVITY.toFloat())).build()
        sensors.sendSensorEventToListeners(e, accel)
    }

    private fun awaitIO(lab: TestSession = app.lab) {
        repeat(400) {
            main.idle()
            if (!lab.busy) return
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
        assertEquals(AppVersion.current, lab.tags.recordedVersion)
        assertTrue(sensors.listeners.isEmpty())
        val id = lab.ids.single()
        lab.navigate(TestStep.LIBRARY)
        lab.open(id)
        awaitIO()
        assertNotNull(firstDetection(lab.samples, Sensitivity.BALANCED))
        assertEquals(AppVersion.current, lab.tags.recordedVersion)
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

    @Test fun configuredSingleRecordingPersistsAcrossSessionsAndCanBeReclassified() {
        sensors.addSensor(accel)
        val lab = app.lab
        lab.enter()
        awaitIO()
        val plan = TrialPlan("动作1", "土路", 31, true, 5)
        lab.selectPlan(plan)
        lab.savePlan("口袋测试")
        awaitIO()
        lab.prepare()
        main.idleFor(3100, TimeUnit.MILLISECONDS)
        assertEquals(TestStep.RECORDING, lab.step)
        repeat(24) { emit(1f) }
        repeat(16) { emit(.05f) }
        repeat(20) { emit(1f) }
        main.idleFor(4500, TimeUnit.MILLISECONDS)
        awaitIO()
        assertEquals(TestStep.REVIEW, lab.step)
        assertEquals(plan, lab.tags.plan)
        assertEquals(Outcome.UNKNOWN, lab.tags.outcome)
        assertTrue(sensors.listeners.isEmpty())
        val original = lab.samples
        val changed = lab.tags.copy(outcome = Outcome.NO_DROP, fromNs = 100_000_000L, toNs = 330_000_000L)
        lab.update(changed)
        awaitIO()
        assertEquals(changed, lab.tags)
        val id = lab.selected
        lab.leave()
        val next = TestSession(app)
        next.enter()
        awaitIO(next)
        assertEquals(plan, next.plans["口袋测试"])
        assertEquals(plan, next.previous)
        next.navigate(TestStep.LIBRARY)
        next.open(id)
        awaitIO(next)
        assertEquals(changed, next.tags)
        assertEquals(original.size, next.samples.size)
        assertEquals(original.last().ns, next.samples.last().ns)
        assertNull(firstDetection(next.samples, Sensitivity.BALANCED, changed.fromNs, changed.toNs))
        assertNotNull(firstDetection(next.samples, Sensitivity.BALANCED))
        next.delete(id)
        awaitIO(next)
        assertTrue(next.ids.isEmpty())
        assertNull(next.previous)
        assertEquals(plan, next.plans["口袋测试"])
        next.leave()
        assertTrue(sensors.listeners.isEmpty())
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

    @Test
    @Config(shadows = [AudioOptionsTest.PcmTrack::class])
    fun outdoorAlarmStaysActiveUntilAcknowledged() {
        sensors.addSensor(accel)
        val audio = shadowOf(requireNotNull(app.getSystemService(AudioManager::class.java)))
        val controller = Robolectric.buildService(MonitorService::class.java).create()
        val service = controller.get()
        fun deliver() = service.onStartCommand(shadowOf(app).nextStartedService, 0, 1)
        try {
            MonitorService.start(app, Sensitivity.BALANCED, Tone.DOUBLE, AlertProfile(true, 80, 5))
            deliver()
            emit(1f)
            repeat(16) { emit(.05f) }
            repeat(10) { emit(1f) }
            val focus = audio.lastAudioFocusRequest.audioFocusRequest
            assertEquals(AudioAttributes.USAGE_ALARM, focus.audioAttributes.usage)
            main.idleFor(2, TimeUnit.MINUTES)
            assertTrue(MonitorService.status.value.ringing)
            assertNull(MonitorService.status.value.message)
            assertNull(audio.lastAbandonedAudioFocusRequest)
            MonitorService.silence(app)
            deliver()
            assertEquals(focus, audio.lastAbandonedAudioFocusRequest)
            assertFalse(MonitorService.status.value.ringing)
            assertTrue(MonitorService.status.value.running)
        } finally {
            controller.destroy()
        }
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

    @Test fun recordingIsSessionScopedAndSavesOncePerAlarmEvenWhenSilencedEarly() {
        sensors.addSensor(accel)
        val controller = Robolectric.buildService(MonitorService::class.java).create()
        val service = controller.get()
        fun deliver() = service.onStartCommand(shadowOf(app).nextStartedService, 0, 1)
        fun awaitAlarm(count: Int) {
            repeat(500) {
                main.idle()
                if (app.lab.unlabelled.size == count) return
                Thread.sleep(5)
            }
            fail("Alarm clip was not submitted")
        }
        val store = RecordStore(File(app.noBackupFilesDir, "trials"))
        try {
            MonitorService.start(app, Sensitivity.BALANCED, Tone.ECHO, recordAlarms = true)
            deliver()
            assertTrue(MonitorService.status.value.recordAlarms)
            repeat(255) { emit(1f) }
            repeat(32) { emit(3.1f / GRAVITY.toFloat()) }
            repeat(15) { emit(1f) }
            assertFalse(MonitorService.status.value.ringing)
            assertTrue(store.list().isEmpty())
            repeat(16) { emit(.05f) }
            repeat(7) { emit(1f) }
            assertTrue(MonitorService.status.value.ringing)
            repeat(105) { emit(1f) }
            awaitAlarm(1)
            val id = store.list().single()
            val first = store.tags(id)
            assertEquals(AppVersion.current, first.recordedVersion)
            assertEquals(AlarmInfo(2_000_000_000L, Sensitivity.BALANCED), first.alarm)
            assertEquals(Outcome.UNKNOWN, first.outcome)
            assertNull(first.plan)
            assertTrue(first.toNs in 2_950_000_000L..3_000_000_000L)
            assertEquals(first.alarm?.triggerNs, firstDetection(store.read(id), Sensitivity.BALANCED))
            MonitorService.silence(app)
            deliver()
            repeat(60) { emit(1f) }
            repeat(16) { emit(.06f) }
            repeat(7) { emit(1f) }
            assertTrue(MonitorService.status.value.ringing)
            MonitorService.silence(app)
            deliver()
            awaitAlarm(2)
            val early = store.tags(store.list().first())
            assertEquals(AppVersion.current, early.recordedVersion)
            assertTrue(early.toNs - early.alarm!!.triggerNs in 0L..20_000_000L)
            main.idleFor(2, TimeUnit.SECONDS)
            MonitorService.stop(app)
            deliver()
            assertFalse(MonitorService.status.value.recordAlarms)
            assertEquals(2, store.list().size)
            assertEquals(store.list(), app.lab.unlabelled)
        } finally {
            controller.destroy()
        }
    }

    @Test fun exportKeepsTheOriginalSelectionAcrossFilePickerAndNeverRetriesWithoutConsent() {
        val store = RecordStore(File(app.noBackupFilesDir, "trials"))
        val data = listOf(MotionSample(false, 0, 1f, 2f, 3f))
        val other = store.save(data)
        val wanted = store.save(data, TrialTags(TrialPlan("放入口袋", "无落地", -1, false)))
        val lab = app.lab
        lab.enter()
        awaitIO()
        lab.navigate(TestStep.LIBRARY)
        assertFalse(lab.beginExport(emptyList()))
        assertTrue(lab.beginExport(listOf(wanted)))
        lab.leave()
        lab.enter()
        assertTrue(lab.choosingFile)
        assertEquals(TestStep.LIBRARY, lab.step)
        lab.delete(wanted)
        assertFalse(lab.beginExport(listOf(other)))
        val output = java.io.ByteArrayOutputStream()
        val target = android.net.Uri.parse("content://test.local/example")
        shadowOf(app.contentResolver).registerOutputStream(target, output)
        lab.finishExport(target)
        awaitIO()
        val lines = output.toString("UTF-8").trim().lines()
        assertEquals(2, lines.size)
        assertTrue("放入口袋" in lines.first())
        assertTrue("complete" in lines.last())
        output.reset()
        lab.finishExport(target)
        TestSession(app).finishExport(target)
        assertTrue(lab.beginExport(listOf(other)))
        lab.finishExport(null)
        assertFalse(lab.busy)
        assertFalse(lab.choosingFile)
        assertEquals(0, output.size())
        assertEquals(listOf(wanted, other), store.list())
    }
}
