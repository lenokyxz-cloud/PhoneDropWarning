package app.phonedropwarning

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val trials = listOf("直接掉落", "口袋滑落", "手中滑落", "坐起滑落", "正常起身", "主动轻放")
private val surfaces = listOf("软垫", "松雪", "压实雪", "其他")
private val heights = listOf(10, 20, 30, 50, 100, 150, 200)
private val TestSession.plan get() = buildList {
    add(trials[action])
    if (action < 4) add("$height cm")
    if (action != 4) add(surfaces[surface])
}.joinToString("  ·  ")

@Composable
fun TestPage(lab: TestSession, running: Boolean, home: () -> Unit) {
    var deletion by remember { mutableStateOf<Int?>(null) }
    val back = { lab.navigate(TestStep.PLAN) }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 20.dp)) {
        val title = when (lab.step) {
            TestStep.PLAN -> "测试校正"
            TestStep.COUNTDOWN -> "准备录制"
            TestStep.RECORDING -> "正在录制"
            TestStep.LIBRARY -> "本机记录"
            TestStep.REVIEW -> "测试回放"
        }
        PageHeader(title, Symbol.TEST,
            if (lab.capturing || lab.step == TestStep.PLAN) null else back) {
            when (lab.step) {
                TestStep.PLAN -> TextButton({ lab.navigate(TestStep.LIBRARY) }, enabled = !lab.busy) {
                    Mark(Symbol.FOLDER, size = 18)
                    Text("  记录 · " + lab.ids.size)
                }
                TestStep.LIBRARY -> if (lab.ids.isNotEmpty()) {
                    TextButton({ deletion = 0 }, enabled = !lab.busy) { Text("全部删除", color = colors.error) }
                }
                TestStep.REVIEW -> TextButton({ deletion = lab.selected }) { Text("删除", color = colors.error) }
                else -> TextButton({ lab.cancel() }) { Text("取消录制") }
            }
        }
        if (lab.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        lab.notice?.let { Hint(it, if (it == "已保存在本机" || it == "已删除") Mint else Peach) }
        when (lab.step) {
            TestStep.PLAN -> PlanPage(lab, running, home)
            TestStep.COUNTDOWN, TestStep.RECORDING -> CapturePane(lab)
            TestStep.LIBRARY -> Library(lab) { deletion = it }
            TestStep.REVIEW -> key(lab.selected) { ReviewPane(lab) }
        }
    }
    deletion?.let { id ->
        AlertDialog(onDismissRequest = { deletion = null },
            title = { Text(if (id == 0) "删除全部测试记录？" else "删除测试记录 #$id？") },
            text = { Text("本机的原始波形会被永久删除，无法恢复。") },
            confirmButton = {
                TextButton({ deletion = null
                    lab.delete(id.takeIf { it != 0 }) }) { Text("确认删除", color = colors.error) }
            },
            dismissButton = { TextButton({ deletion = null }) { Text("取消") } })
    }
}

@Composable
private fun ColumnScope.PlanPage(lab: TestSession, running: Boolean, home: () -> Unit) {
    var refine by remember { mutableStateOf(lab.height !in heights) }
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (running) Hint("日常监测正在运行。请回到首页结束监测，再开始测试。", Peach)
        Panel {
            Heading("接下来做什么", Symbol.TEST, "单选")
            Choices(trials, lab.action, columns = 3) { lab.action = it }
            if (lab.action < 4) {
                HorizontalDivider(color = colors.outlineVariant)
                Heading("落差", Symbol.LEVEL, lab.height.toString() + " cm")
                Choices(heights.map { it.toString() } + "自定",
                    if (refine) heights.size else heights.indexOf(lab.height), columns = 4) {
                    refine = it == heights.size
                    if (!refine) lab.height = heights[it]
                }
                if (refine) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ lab.height-- }, enabled = lab.height > 10) { Text("−1") }
                        Slider(lab.height.toFloat(), { lab.height = it.roundToInt() },
                            Modifier.weight(1f), valueRange = 10f..200f)
                        TextButton({ lab.height++ }, enabled = lab.height < 200) { Text("+1") }
                    }
                }
            }
            if (lab.action != 4) {
                HorizontalDivider(color = colors.outlineVariant)
                Heading("落地环境", Symbol.PEAK)
                Choices(surfaces, lab.surface) { lab.surface = it }
            }
        }
        Hint("先用厚软垫和带保护壳的测试机。倒计时 3 秒后开始，最多录 15 秒。请保持测试页可见，离开会取消。")
        Hint("本次会完整保存两路传感器的三轴数据和相对时间，未触发的部分也会保留。仅存本机，可随时删除。动作、高度和环境只作本次提示。")
    }
    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (running) {
            Action("返回监测页", Symbol.HOME, onClick = home)
        } else {
            Hint(lab.plan, Mint)
            Action(if (lab.busy) "处理中" else "开始录制", Symbol.REC, !lab.busy, onClick = lab::prepare)
        }
    }
}

@Composable
private fun ColumnScope.CapturePane(lab: TestSession) {
    val waiting = lab.step == TestStep.COUNTDOWN
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Hint(lab.plan, Mint)
        if (waiting) {
            Spacer(Modifier.height(60.dp))
            Text(lab.countdown.toString(), color = Mint, fontSize = 96.sp, fontWeight = FontWeight.Bold)
            Text("录制开始后再做动作")
            Hint("准备期间不采样")
        } else {
            val elapsed = lab.elapsedMs / 1000f
            Text(formatSeconds(15f - elapsed) + " 后自动结束", fontSize = 24.sp, color = Peach,
                fontWeight = FontWeight.Bold)
            LinearProgressIndicator(progress = { elapsed / 15f }, modifier = Modifier.fillMaxWidth())
            Waveforms(lab.samples, elapsed, live = true)
            Hint("录制中不响铃。动作完成后可以提前结束。")
        }
    }
    Column(Modifier.padding(vertical = 16.dp)) {
        if (!waiting) Action("结束并保存", Symbol.STOP, background = Peach, foreground = Night,
            onClick = lab::finish)
        else Action("取消准备", Symbol.BACK) { lab.cancel() }
    }
}

@Composable
private fun Library(lab: TestSession, delete: (Int) -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 10.dp)) {
        item { Hint("记录只保存在这台手机上。轻触查看波形并比较三档灵敏度。") }
        if (lab.ids.isEmpty() && !lab.busy) {
            item {
                Panel {
                    Heading("暂无测试记录", Symbol.FOLDER)
                    TextButton({ lab.navigate(TestStep.PLAN) }) { Text("准备一次测试") }
                }
            }
        }
        items(lab.ids, key = { it }) { id ->
            Row(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(16.dp)),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(enabled = !lab.busy) { lab.open(id) }
                    .padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Mark(Symbol.TEST, Mint)
                    Text("  测试记录  #$id", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Mark(Symbol.NEXT, colors.secondary, 16)
                }
                IconButton({ delete(id) }, enabled = !lab.busy,
                    modifier = Modifier.semantics { contentDescription = "删除记录 $id" }) {
                    Mark(Symbol.TRASH, colors.error)
                }
            }
        }
    }
}

@Composable
private fun ReviewPane(lab: TestSession) {
    val samples = lab.samples
    var truth by remember { mutableIntStateOf(-1) }
    Column(Modifier.fillMaxWidth().verticalScroll(remember { ScrollState(0) }).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (lab.recentPlan) Hint(lab.plan, Mint)
        Panel {
            Heading("实际发生了什么", Symbol.CHECK, "#" + lab.selected)
            Choices(listOf("确实掉落", "没有掉落"), truth) { truth = it }
            if (truth == -1) {
                Hint("确认后再查看算法判断。选择只用于这次比较。")
            } else {
                val hits = remember(samples) { Sensitivity.entries.map { firstDetection(samples, it) } }
                hits.forEachIndexed { index, time ->
                    val correct = (time != null) == (truth == 0)
                    val result = when {
                        time != null -> if (correct) "检出" else "误报"
                        correct -> "正确忽略"
                        else -> "漏报"
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(levelNames[index], Modifier.weight(1f))
                        Hint(if (time == null) "未触发" else formatSeconds(time / 1e9f))
                        Spacer(Modifier.width(14.dp))
                        Text(result, color = if (correct) Mint else Peach, fontWeight = FontWeight.Bold)
                    }
                }
                Hint("显示各档首次触发的相对时间。回放不响铃，不更改当前灵敏度。")
            }
        }
        Waveforms(samples, (samples.maxOfOrNull { it.ns } ?: 0L) / 1e9f, live = false)
        Action("保留记录，返回测试", Symbol.CHECK) { lab.navigate(TestStep.PLAN) }
        Spacer(Modifier.height(8.dp))
    }
}
