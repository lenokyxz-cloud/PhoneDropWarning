package app.phonedropwarning

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import java.io.File
import kotlinx.coroutines.*

enum class TestStep { PLAN, COUNTDOWN, RECORDING, LIBRARY, REVIEW }

/** Process-local, serialized on main. Only completed, explicitly recorded samples leave RAM. */
class TestSession(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store by lazy { RecordStore(File(context.noBackupFilesDir, "trials")) }
    private val feed by lazy { SensorFeed(context) }
    private var clock: Job? = null
    private val buffer = ArrayList<MotionSample>()
    private var startNs = 0L
    private var lastAccel = -1L
    private var lastGyro = -1L
    private var visible = false

    var step by mutableStateOf(TestStep.PLAN)
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var ids by mutableStateOf(emptyList<Int>())
        private set
    var selected by mutableIntStateOf(0)
        private set
    var samples by mutableStateOf(emptyList<MotionSample>())
        private set
    var countdown by mutableIntStateOf(3)
        private set
    var elapsedMs by mutableIntStateOf(0)
        private set
    var action by mutableIntStateOf(0)
    var surface by mutableIntStateOf(0)
    var height by mutableIntStateOf(30)
    var recentPlan by mutableStateOf(false)
        private set
    val capturing get() = step == TestStep.COUNTDOWN || step == TestStep.RECORDING

    fun enter() {
        visible = true
        if (!busy) io { ids = withContext(Dispatchers.IO) { store.list() } }
    }

    fun leave() {
        visible = false
        if (capturing) cancel("离开测试页，已丢弃本次录制")
        clearReview()
        step = TestStep.PLAN
    }

    fun navigate(destination: TestStep) {
        if (busy || capturing) return
        clearReview()
        notice = null
        step = destination
    }

    private fun clearReview() {
        selected = 0
        recentPlan = false
        samples = emptyList()
    }

    fun prepare() {
        if (step != TestStep.PLAN || busy || !visible || MonitorService.status.value.running) return
        notice = null
        countdown = 3
        step = TestStep.COUNTDOWN
        clock = scope.launch {
            repeat(3) {
                delay(1000)
                countdown--
            }
            if (!visible || MonitorService.status.value.running) {
                this@TestSession.cancel("请先结束日常监测")
                return@launch
            }
            elapsedMs = 0
            step = TestStep.RECORDING
            startNs = SystemClock.elapsedRealtimeNanos()
            if (!feed.start(::accept)) {
                this@TestSession.cancel("加速度计不可用，无法录制")
                return@launch
            }
            if (!feed.hasGyro) notice = "陀螺仪不可用，本次只录制加速度"
            while (isActive) {
                val elapsed = SystemClock.elapsedRealtimeNanos() - startNs
                if (elapsed >= LIMIT_NS) {
                    finish()
                    return@launch
                }
                elapsedMs = (elapsed / 1_000_000).toInt()
                samples = buffer.toList()
                delay(80)
            }
        }
    }

    private fun accept(gyro: Boolean, t: Long, x: Float, y: Float, z: Float) {
        val ns = t - startNs
        if (step != TestStep.RECORDING || ns !in 0..LIMIT_NS) return
        if (ns <= (if (gyro) lastGyro else lastAccel)) return
        if (buffer.size >= 10_000) {
            cancel("采样数量超过上限，本次未保存")
            return
        }
        if (gyro) lastGyro = ns else lastAccel = ns
        buffer.add(MotionSample(gyro, ns, x, y, z))
    }

    private fun endCapture() {
        clock?.cancel()
        clock = null
        feed.stop()
        startNs = 0L
        lastAccel = -1L
        lastGyro = -1L
        elapsedMs = 0
        buffer.clear()
        samples = emptyList()
        step = TestStep.PLAN
    }

    fun cancel(message: String = "本次未保存") {
        if (!capturing) return
        endCapture()
        notice = message
    }

    fun finish() {
        if (step != TestStep.RECORDING) return
        if (lastAccel < 0) {
            cancel("未收到加速度数据，本次未保存")
            return
        }
        val data = buffer.toList()
        endCapture()
        notice = null
        io("保存失败，请检查本机可用空间后重试") {
            val id = withContext(Dispatchers.IO) { store.save(data) }
            ids = listOf(id) + ids
            notice = "已保存在本机"
            if (visible) {
                selected = id
                recentPlan = true
                samples = data
                step = TestStep.REVIEW
            }
        }
    }

    fun open(id: Int) {
        if (step != TestStep.LIBRARY || busy) return
        notice = null
        io("这条记录无法读取，可以将它删除") {
            val data = withContext(Dispatchers.IO) { store.read(id) }
            if (visible) {
                selected = id
                samples = data
                step = TestStep.REVIEW
            }
        }
    }

    fun delete(id: Int?) {
        if (capturing || busy) return
        clearReview()
        notice = null
        step = TestStep.LIBRARY
        io("未能完成删除，请重试") {
            ids = withContext(Dispatchers.IO) {
                if (id == null) store.deleteAll() else store.delete(id)
                store.list()
            }
            notice = "已删除"
        }
    }

    private fun io(error: String = "无法读取测试记录，请重试", task: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                task()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ids = withContext(Dispatchers.IO) { runCatching { store.list() }.getOrDefault(ids) }
                notice = error
            } finally {
                busy = false
            }
        }
    }

    private companion object { const val LIMIT_NS = 15_000_000_000L }
}
