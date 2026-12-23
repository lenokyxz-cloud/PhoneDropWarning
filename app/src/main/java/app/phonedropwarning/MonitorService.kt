package app.phonedropwarning

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

data class MonitorStatus(
    val running: Boolean = false,
    val ready: Boolean = false,
    val alarmId: Int = 0,
    val hasGyro: Boolean = false,
    val startedAtMs: Long = 0L,
    val message: String? = null,
    val recordAlarms: Boolean = false,
    val testingKeys: Boolean = false,
    val keyTestResult: String? = null,
) {
    val ringing get() = alarmId != 0
}

/** Commands, sensor events, audio focus changes and the watchdog all run on main. */
class MonitorService : Service() {
    companion object {
        private const val START = "app.phonedropwarning.START"
        private const val SILENCE = "app.phonedropwarning.SILENCE"
        private const val STOP = "app.phonedropwarning.STOP"
        private const val CANCEL_TEST = "app.phonedropwarning.CANCEL_TEST"
        internal const val CHANNEL = "monitor"
        internal const val EXTRA_ALARM = "app.phonedropwarning.ALARM_ID"
        private const val NOTIFICATION_ID = 1
        private const val STALL_NS = 1_500_000_000L
        private const val SETTLE_NS = 450_000_000L
        private const val STALLED = "加速度数据中断，正在等待恢复"
        private const val INTERRUPTED = "提示音播放中断，请检查音频输出"
        private val state = MutableStateFlow(MonitorStatus())
        val status: StateFlow<MonitorStatus> = state.asStateFlow()

        // Only an explicit in-process start can authorize sampling. No intent
        // redelivery, old notification, or process recreation can re-arm it.
        private data class Session(
            val level: Sensitivity?, val tone: Tone, val sound: AlertProfile, val recordAlarms: Boolean,
        )
        private var requested: Session? = null

        fun start(
            context: Context, sensitivity: Sensitivity, tone: Tone,
            sound: AlertProfile = AlertProfile(), recordAlarms: Boolean = false,
        ) = requestStart(context, Session(sensitivity, tone, sound, recordAlarms))

        fun testKeys(context: Context, tone: Tone, sound: AlertProfile) {
            if ((context.applicationContext as DropApp).lab.capturing) return
            requestStart(context, Session(null, tone, sound, false))
        }

        fun dismissTestResult() {
            if (!state.value.running) state.value = state.value.copy(keyTestResult = null)
        }

        private fun requestStart(context: Context, session: Session) {
            if (state.value.running) return
            requested = session
            state.value = MonitorStatus(
                running = true, startedAtMs = SystemClock.elapsedRealtime(), recordAlarms = session.recordAlarms,
                testingKeys = session.level == null,
            )
            try {
                checkNotNull(context.startForegroundService(command(context, START)))
            } catch (_: RuntimeException) {
                requested = null
                state.value = if (session.level == null) MonitorStatus(keyTestResult = "无法启动测试，请重新尝试。")
                    else MonitorStatus(message = "无法启动监测，请在应用内重试")
            }
        }

        fun silence(context: Context, alarmId: Int = state.value.alarmId) {
            if (alarmId != 0 && state.value.alarmId == alarmId) send(context, SILENCE, alarmId)
        }

        fun stop(context: Context) {
            if (state.value.running) send(context, if (state.value.testingKeys) CANCEL_TEST else STOP)
        }

        private fun command(context: Context, action: String, alarmId: Int = 0) =
            Intent(context, MonitorService::class.java).setAction(action).putExtra(EXTRA_ALARM, alarmId)

        private fun send(context: Context, action: String, alarmId: Int = 0) {
            try {
                checkNotNull(context.startService(command(context, action, alarmId)))
            } catch (_: RuntimeException) {
                // If command delivery fails, still give the user a way to stop audio.
                context.stopService(command(context, STOP))
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var feed: SensorFeed? = null
    private var detector: DropDetector? = null
    private var alarmBuffer: AlarmBuffer? = null
    private val captureTimeout = Runnable { submitAlarm() }
    private var tone = Tone.ECHO
    private var profile = AlertProfile()
    private val sound by lazy {
        AlertSound(this).apply { onInterrupted = { reportAudioFailure(INTERRUPTED) } }
    }
    private var acceptFromNs = 0L
    private var lastAccelNs = 0L
    private var stableFromNs = 0L
    private var settling = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.action == START && requested != null -> begin()
            !active -> stopSelf(startId)
            intent?.action == SILENCE && intent.getIntExtra(EXTRA_ALARM, 0) == state.value.alarmId -> silenceAlarm()
            intent?.action == STOP && !state.value.testingKeys -> finishMonitoring()
            intent?.action == CANCEL_TEST && state.value.testingKeys -> finishMonitoring()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        val (level, selectedTone, selectedSound, recordAlarms) = requested ?: return
        requested = null
        tone = selectedTone
        profile = selectedSound
        active = true
        try {
            val channel = NotificationChannel(CHANNEL, "掉落监测", NotificationManager.IMPORTANCE_DEFAULT)
            channel.setSound(null, null)
            channel.enableVibration(false)
            checkNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(channel)
            if (!publish(state.value)) return
            if (level == null) {
                // Standalone key check: never register sensors or start a recording.
                handler.postDelayed({
                    if (!active || !state.value.testingKeys) return@postDelayed
                    ring()
                    if (active) handler.postDelayed({
                        finishMonitoring(testResult = "15 秒内没有收到停响指令，测试音已自动停止。实际报警仍需手动停响。")
                    }, 15_000L)
                }, 5_000L)
                return
            }
            val current = DropDetector(level)
            detector = current
            val sensors = SensorFeed(this)
            feed = sensors
            acceptFromNs = SystemClock.elapsedRealtimeNanos()
            alarmBuffer = if (recordAlarms) AlarmBuffer(acceptFromNs) else null
            val started = sensors.start sample@{ gyro, ns, x, y, z ->
                if (detector !== current || SystemClock.elapsedRealtimeNanos() - ns >= STALL_NS) return@sample
                if (state.value.ringing) {
                    // The detector window was reset on trigger. A pending clip still
                    // accepts post-trigger data, including delayed sensor batches.
                    val buffer = alarmBuffer
                    if (buffer?.capturing == true) buffer.add(gyro, ns, x, y, z)
                    return@sample
                }
                if (ns < acceptFromNs) return@sample
                if (!settling) alarmBuffer?.add(gyro, ns, x, y, z)
                val norm = magnitude(x, y, z)
                if (gyro) {
                    if (!settling) current.rotation(ns, norm)
                } else if (norm.isFinite()) {
                    acceleration(current, ns, norm / GRAVITY)
                }
            }
            if (!started) {
                finishMonitoring("加速度计不可用，无法开始监测")
                return
            }
            state.value = state.value.copy(hasGyro = sensors.hasGyro)
            handler.postDelayed(watchdog, 500L)
        } catch (_: RuntimeException) {
            finishMonitoring("监测启动失败，请稍后重试")
        }
    }

    private fun acceleration(current: DropDetector, ns: Long, g: Double) {
        if (ns <= lastAccelNs) return
        val gap = ns - lastAccelNs
        if (gap >= STALL_NS) current.reset()
        lastAccelNs = ns
        if (!state.value.ready) {
            val message = if (settling) "等待手机稳定后继续监测" else null
            if (!publish(state.value.copy(ready = true, message = message))) return
        }
        if (settling) {
            // Discontinuous data and a phone still tumbling do not count as rest.
            if (gap > 60_000_000L || g !in 0.8..1.2) stableFromNs = 0L
            if (g !in 0.8..1.2) return
            if (stableFromNs == 0L) stableFromNs = ns
            if (ns - stableFromNs < SETTLE_NS) return
            settling = false
            stableFromNs = 0L
            if (!publish(state.value.copy(message = null))) return
        }
        if (current.acceleration(ns, g)) {
            alarmBuffer?.let { buffer ->
                buffer.trigger(ns)
                if (buffer.capturing) handler.postDelayed(captureTimeout, AlarmBuffer.POST_NS / 1_000_000L)
            }
            clearWindow()
            ring()
        }
    }

    private fun ring() {
        // Every control, including deferred volume callbacks, belongs to one alarm.
        val id = Random.nextInt(1, Int.MAX_VALUE)
        val alert = state.value.copy(alarmId = id, message = null)
        if (!publish(alert)) return
        val playing = sound.play(tone, true, profile) {
            if (active && state.value.alarmId == id) silenceAlarm(fromSession = true)
        }
        if (!playing) reportAudioFailure("无法播放提示音，请检查音频输出")
        if (state.value.alarmId == id) AlarmNotifications.post(this, alert, silenceIntent(id))
    }

    private val watchdog = object : Runnable {
        override fun run() {
            if (detector == null) return
            val snapshot = state.value
            alarmBuffer?.expire(SystemClock.elapsedRealtimeNanos())
            if (!snapshot.ringing && snapshot.message != STALLED &&
                SystemClock.elapsedRealtimeNanos() - maxOf(lastAccelNs, acceptFromNs) >= STALL_NS
            ) {
                clearWindow()
                if (!publish(snapshot.copy(ready = false, message = STALLED))) return
            }
            handler.postDelayed(this, 500L)
        }
    }

    private fun clearWindow() {
        detector?.reset()
        lastAccelNs = 0L
        stableFromNs = 0L
        acceptFromNs = SystemClock.elapsedRealtimeNanos()
    }

    private fun reportAudioFailure(message: String) {
        if (state.value.testingKeys) {
            finishMonitoring(testResult = message)
            return
        }
        // Keep the visual alert until acknowledged, even when audio focus was denied.
        if (state.value.ringing) publish(state.value.copy(message = message))
    }

    private fun submitAlarm() {
        val buffer = alarmBuffer ?: return
        handler.removeCallbacks(captureTimeout)
        val clip = buffer.take() ?: return
        val level = detector?.sensitivity ?: return
        (application as DropApp).lab.saveAlarm(clip.samples, clip.triggerNs, level)
    }

    private fun silenceAlarm(fromSession: Boolean = false) {
        if (!state.value.ringing) return
        if (state.value.testingKeys) {
            finishMonitoring(testResult = if (fromSession) "已收到系统转交的音量指令，测试音已停止。"
                else "已通过页面或通知停响。要测试后台按键，请先锁屏或回到桌面，再短按音量键。")
            return
        }
        sound.stop()
        AlarmNotifications.cancel(this)
        submitAlarm()
        clearWindow()
        settling = true
        publish(state.value.copy(alarmId = 0, message = "等待手机稳定后继续监测"))
    }

    private fun finishMonitoring(error: String? = null, testResult: String? = null) {
        release()
        state.value = if (state.value.testingKeys) MonitorStatus(keyTestResult = testResult ?: error)
            else MonitorStatus(message = error)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun release() {
        active = false
        AlarmNotifications.cancel(this)
        submitAlarm()
        alarmBuffer = null
        detector?.reset()
        detector = null
        handler.removeCallbacksAndMessages(null)
        sound.stop()
        feed?.stop()
        feed = null
        settling = false
        acceptFromNs = 0L
        lastAccelNs = 0L
        stableFromNs = 0L
    }

    override fun onDestroy() {
        if (active) {
            release()
            state.value = MonitorStatus()
        }
        super.onDestroy()
    }

    private fun publish(next: MonitorStatus): Boolean {
        try {
            val notification = notification(next)
            if (Build.VERSION.SDK_INT >= 29) {
                var types = if (Build.VERSION.SDK_INT >= 34 && !next.testingKeys)
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
                if (next.ringing || next.testingKeys) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                startForeground(NOTIFICATION_ID, notification, types)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            state.value = next
            return true
        } catch (_: RuntimeException) {
            finishMonitoring("系统无法维持前台监测，请重新开启")
            return false
        }
    }

    private fun notification(next: MonitorStatus): Notification {
        val tap = if (next.ringing) silenceIntent(next.alarmId) else
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE)
        val text = when {
            next.ringing && next.message != null -> "点此确认提醒 · " + next.message
            next.ringing -> "点此停止响铃"
            next.testingKeys -> "即将播放测试音，请锁屏或返回桌面"
            next.message != null -> next.message
            next.ready -> "正在监测手机掉落"
            else -> "正在等待加速度数据"
        }
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (next.testingKeys) "后台停响测试" else getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(tap)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        if (next.ringing) {
            builder.addAction(AlarmNotifications.stopButton(this, tap))
        } else {
            val stop = PendingIntent.getService(this, 0, command(this, if (next.testingKeys) CANCEL_TEST else STOP),
                PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notification),
                if (next.testingKeys) "取消测试" else "结束监测", stop).build())
        }
        return builder.build()
    }

    private fun silenceIntent(id: Int) =
        PendingIntent.getService(this, id, command(this, SILENCE, id), PendingIntent.FLAG_IMMUTABLE)
}
