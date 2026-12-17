package app.phonedropwarning

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*

enum class TestStep { PLAN, PLANS, COUNTDOWN, RECORDING, LIBRARY, REVIEW, EDIT }

data class LibraryItem(val id: Int, val tags: TrialTags?, val matches: List<Boolean>? = null) {
    val hasMiss get() = tags?.outcome == Outcome.DROP && matches?.contains(false) == true
    val liveFalseAlarm get() = tags?.alarm != null && tags.outcome == Outcome.NO_DROP
    val hasFalseAlarm get() = liveFalseAlarm ||
        (tags?.outcome == Outcome.NO_DROP && matches?.contains(true) == true)
}

class TestSession(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Serialize all access, including the temporary file used by atomic writes.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val store by lazy { RecordStore(File(context.noBackupFilesDir, "trials")) }
    private val labelStore by lazy { ActionLabelStore(context.noBackupFilesDir) }
    private val feed by lazy { SensorFeed(context) }
    private var clock: Job? = null
    private val buffer = ArrayList<MotionSample>()
    private var startNs = 0L
    private var lastAccel = -1L
    private var lastGyro = -1L
    private var visible = false
    private var activePlan = TrialPlan()
    private var editAfterEntry: Int? = null
    private var exporting: List<Int>? = null
    val choosingFile get() = exporting != null
    var unlabelled by mutableStateOf(emptyList<Int>())
        private set
    var alarmFailure by mutableStateOf(false)
        private set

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
    var tags by mutableStateOf(TrialTags())
        private set
    var samples by mutableStateOf(emptyList<MotionSample>())
        private set
    var countdown by mutableIntStateOf(3)
        private set
    var elapsedMs by mutableIntStateOf(0)
        private set
    var plan by mutableStateOf(TrialPlan())
        private set
    var plans by mutableStateOf(emptyMap<String, TrialPlan>())
        private set
    var plansUnavailable by mutableStateOf(false)
        private set
    internal var actions by mutableStateOf(ActionLabels())
        private set
    internal var actionsUnavailable by mutableStateOf(false)
        private set
    internal var savingActions by mutableStateOf(false)
        private set
    internal var actionError by mutableStateOf<String?>(null)
        private set
    var name by mutableStateOf<String?>(null)
        private set
    var previous by mutableStateOf<TrialPlan?>(null)
        private set
    val capturing get() = step == TestStep.COUNTDOWN || step == TestStep.RECORDING
    val recording get() = activePlan

    private suspend fun refreshIndex() {
        val (numbers, last) = withContext(disk) {
            val list = store.list()
            list to list.firstNotNullOfOrNull { id ->
                runCatching { store.tags(id).takeIf { it.alarm == null }?.plan }.getOrNull()
            }
        }
        ids = numbers
        unlabelled = unlabelled.intersect(numbers.toSet()).toList()
        previous = last
    }

    fun enter() {
        visible = true
        val edit = editAfterEntry
        editAfterEntry = null
        if (!busy) io {
            refreshIndex()
            try {
                plans = withContext(disk) { store.plans() }
                plansUnavailable = false
            } catch (_: IOException) {
                plans = emptyMap()
                name = null
                plansUnavailable = true
                notice = "保存的配置无法读取，请打开「实验配置」处理"
            }
            try {
                val savedPlans = plans.values
                actions = withContext(disk) { labelStore.load(store, savedPlans) }
                actionsUnavailable = false
                actionError = null
            } catch (_: IOException) {
                actions = ActionLabels()
                actionsUnavailable = true
                actionError = "无法读取动作列表，请重新进入测试页或重置动作列表。"
            }
            if (edit != null && edit in ids && visible) {
                val (meta, data) = withContext(disk) { store.tags(edit) to store.read(edit) }
                if (visible && meta.alarm != null) {
                    show(edit, meta, data)
                    step = TestStep.EDIT
                    notice = null
                }
            }
        }
    }

    fun leave() {
        visible = false
        if (capturing) cancel("离开测试页，已丢弃本次录制")
        clearReview()
        step = if (choosingFile) TestStep.LIBRARY else TestStep.PLAN
    }

    fun requestAlarmEdit(id: Int) {
        if (!busy && id in unlabelled) editAfterEntry = id
    }

    // Service callbacks may arrive during another library operation. Serialize the
    // writes on the same dispatcher, without dropping an alarm when the UI is busy.
    fun saveAlarm(samples: List<MotionSample>, triggerNs: Long, level: Sensitivity) {
        scope.launch {
            try {
                val snapshot = TrialTags(
                    toNs = samples.maxOf { it.ns }, alarm = AlarmInfo(triggerNs, level),
                    recordedVersion = AppVersion.current,
                )
                val id = withContext(disk) { store.save(samples, snapshot) }
                ids = (listOf(id) + ids).distinct()
                unlabelled = listOf(id) + (unlabelled - id)
                alarmFailure = false
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                alarmFailure = true
            }
        }
    }

    internal fun saveActions(next: ActionLabels) = changeActions(next, reset = false)
    internal fun resetActions() = changeActions(ActionLabels(), reset = true)

    // The action list is independent from the editor draft and the recording.
    // A disk write here must not swallow a following tap on "保存标签".
    private fun changeActions(next: ActionLabels, reset: Boolean) {
        if (!visible || busy || savingActions || (step != TestStep.PLAN && step != TestStep.EDIT)) return
        if (reset != actionsUnavailable || (!reset && actions == next)) return
        val previous = actions
        actions = next
        savingActions = true
        actionError = null
        scope.launch {
            try {
                withContext(disk) { labelStore.save(next) }
                actionsUnavailable = false
            } catch (_: IOException) {
                actions = previous
                actionError = "未能保存动作列表，请重试。"
            } finally {
                savingActions = false
            }
        }
    }

    // Freeze the exact selection in memory before handing control to the document
    // picker. Mutating commands are blocked until it returns, including on rotation.
    fun beginExport(numbers: List<Int>): Boolean {
        if (busy || step != TestStep.LIBRARY || numbers.isEmpty() || !ids.toSet().containsAll(numbers)) return false
        exporting = numbers.distinct()
        busy = true
        notice = null
        return true
    }

    fun finishExport(uri: Uri?, launchFailed: Boolean = false) {
        val numbers = exporting ?: return // No request after process death. Never fall back to all.
        exporting = null
        busy = false
        if (uri == null || uri.scheme != "content") {
            notice = if (launchFailed || uri != null) "无法创建文件，请选择本机文件夹重试" else "已取消导出"
            return
        }
        io("导出失败，请删除目标位置可能留下的不完整文件。原记录已保留。") {
            withContext(disk) {
                val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                stream.use { exportTrials(store, numbers, it) }
            }
            notice = "已导出 ${numbers.size} 条记录，文件请自行保管"
        }
    }

    fun navigate(destination: TestStep) {
        if (busy || capturing) return
        if (destination != TestStep.EDIT && destination != TestStep.REVIEW) clearReview()
        notice = null
        step = destination
    }

    fun back() = navigate(when (step) {
        TestStep.EDIT -> TestStep.REVIEW
        TestStep.REVIEW -> TestStep.LIBRARY
        else -> TestStep.PLAN
    })

    private fun clearReview() {
        selected = 0
        tags = TrialTags()
        samples = emptyList()
    }

    fun selectPlan(value: TrialPlan, savedName: String? = null) {
        if (busy || capturing) return
        navigate(TestStep.PLAN)
        plan = value
        name = savedName
    }

    fun revise(value: TrialPlan) {
        if (!capturing && !busy) plan = value
    }

    fun clearUnreadablePlans() {
        if (busy || !plansUnavailable || step != TestStep.PLANS) return
        io("清除失败，请重新进入测试页后重试") {
            withContext(disk) { store.clearPlans() }
            plansUnavailable = false
            notice = "已清除实验配置，历史记录已保留"
        }
    }

    fun savePlan(label: String) {
        if (busy || plansUnavailable || step != TestStep.PLAN) return
        val snapshot = plan
        io("无法保存配置，请重试") {
            withContext(disk) { store.putPlan(label, snapshot) }
            plans = plans + (label to snapshot)
            name = label
            notice = "配置已保存在本机"
        }
    }

    fun deletePlan(label: String) {
        if (busy || step != TestStep.PLANS) return
        io("无法删除配置，请重试") {
            withContext(disk) { store.deletePlan(label) }
            plans = plans - label
            if (name == label) {
                name = null
                plan = TrialPlan()
            }
            notice = "已删除配置，历史记录已保留"
        }
    }

    fun prepare() {
        if (step != TestStep.PLAN || busy || !visible || MonitorService.status.value.running) return
        activePlan = plan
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
                if (elapsed >= limitNs) {
                    finish()
                    return@launch
                }
                elapsedMs = (elapsed / 1_000_000).toInt()
                samples = buffer.toList()
                delay(80)
            }
        }
    }

    private val limitNs get() = activePlan.seconds * 1_000_000_000L

    private fun accept(gyro: Boolean, t: Long, x: Float, y: Float, z: Float) {
        val ns = t - startNs
        if (step != TestStep.RECORDING || ns !in 0..limitNs) return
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
        activePlan = TrialPlan()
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
        val snapshot = TrialTags(
            plan = activePlan, toNs = maxOf(lastAccel, lastGyro), recordedVersion = AppVersion.current,
        )
        endCapture()
        notice = null
        io("保存失败，请检查本机可用空间后重试") {
            val id = withContext(disk) { store.save(data, snapshot) }
            ids = listOf(id) + ids
            previous = snapshot.plan
            notice = "已保存在本机"
            if (visible) show(id, snapshot, data)
        }
    }

    private fun show(id: Int, snapshot: TrialTags, data: List<MotionSample>) {
        selected = id
        tags = snapshot.copy(toNs = minOf(snapshot.toNs, data.maxOf { it.ns }))
        samples = data
        step = TestStep.REVIEW
    }

    fun open(id: Int) {
        if (step != TestStep.LIBRARY || busy) return
        notice = null
        io("这条记录无法读取，可以将它删除") {
            val (meta, data) = withContext(disk) { store.tags(id) to store.read(id) }
            if (visible) show(id, meta, data)
        }
    }

    // Only compute the short summaries while the library is on screen. Never cache
    // waveforms in list rows, or mix predicted results into the user's labels.
    suspend fun library(numbers: List<Int>): List<LibraryItem> = withContext(disk) {
        numbers.map { id ->
            ensureActive()
            try {
                val meta = store.tags(id)
                val results = if (meta.outcome == Outcome.DROP || meta.outcome == Outcome.NO_DROP) {
                    val analysis = analyzeTrial(store.read(id), meta.fromNs, meta.toNs)
                    if (analysis.usable) analysis.hits.map { it != null } else null
                } else null
                LibraryItem(id, meta, results)
            } catch (_: IOException) {
                LibraryItem(id, null)
            }
        }
    }

    fun update(value: TrialTags) {
        if (busy || step !in listOf(TestStep.EDIT, TestStep.REVIEW)) return
        val id = selected
        io("更改未保存，请重试") {
            withContext(disk) { store.updateTags(id, value) }
            if (value.alarm != null) {
                if (value.plan?.action?.let { it != "未分类" } == true || value.outcome != Outcome.UNKNOWN) {
                    unlabelled = unlabelled - id
                }
            } else if (id == ids.firstOrNull()) previous = value.plan
            if (visible && selected == id) {
                tags = value
                step = TestStep.REVIEW
                notice = "更改已保存"
            }
        }
    }

    fun delete(id: Int?) = deleteRecords(id?.let { setOf(it) } ?: ids.toSet())

    fun deleteRecords(numbers: Set<Int>) {
        if (capturing || busy || numbers.isEmpty()) return
        clearReview()
        notice = null
        step = TestStep.LIBRARY
        io("未能完成删除，请检查剩余记录后重试") {
            try {
                withContext(disk) { numbers.forEach { store.delete(it) } }
            } finally {
                refreshIndex()
            }
            notice = "已删除"
        }
    }

    private fun io(error: String = "无法读取测试记录或配置，请重试", task: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                task()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                notice = error
            } finally {
                busy = false
            }
        }
    }
}
