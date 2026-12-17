package app.phonedropwarning

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val TrialPlan.heightLabel get() = when (height) {
    -1 -> "不适用"
    0 -> "高度未知"
    else -> "$height cm"
}
val TrialPlan.summary get() = listOfNotNull(action, heightLabel.takeUnless { height == -1 }, surface)
    .joinToString("  ·  ")
private val TrialPlan.expectation get() = if (expected) "预期报警" else "预期不报警"

@Composable
fun TestPage(lab: TestSession, running: Boolean, export: (List<Int>) -> Unit, home: () -> Unit) {
    var deletion by remember { mutableStateOf(emptySet<Int>()) }
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 20.dp)) {
        val title = when (lab.step) {
            TestStep.PLAN -> "测试校正"
            TestStep.PLANS -> "实验配置"
            TestStep.COUNTDOWN -> "准备录制"
            TestStep.RECORDING -> "正在录制"
            TestStep.LIBRARY -> "本机记录"
            TestStep.REVIEW -> "测试回放"
            TestStep.EDIT -> if (lab.tags.alarm == null) "编辑标签" else "标注报警"
        }
        PageHeader(title, Symbol.TEST,
            if (lab.capturing || lab.step == TestStep.PLAN) null else lab::back) {
            when (lab.step) {
                TestStep.PLAN -> TextButton({ lab.navigate(TestStep.LIBRARY) }, enabled = !lab.busy) {
                    Mark(Symbol.FOLDER, size = 18)
                    Text("  记录 · " + lab.ids.size)
                }
                TestStep.REVIEW -> {
                    TextButton({ lab.navigate(TestStep.EDIT) }, enabled = !lab.busy) { Text("编辑标签") }
                    TextButton({ deletion = setOf(lab.selected) }, enabled = !lab.busy) { Text("删除", color = colors.error) }
                }
                TestStep.COUNTDOWN, TestStep.RECORDING -> TextButton({ lab.cancel() }) { Text("取消录制") }
                else -> Unit
            }
        }
        if (lab.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        lab.notice?.let { Hint(it, if ("已保存" in it || "已删除" in it || "已导出" in it) Mint else Peach) }
        when (lab.step) {
            TestStep.PLAN -> PlanPage(lab, running, home)
            TestStep.PLANS -> SavedPlans(lab)
            TestStep.COUNTDOWN, TestStep.RECORDING -> CapturePane(lab)
            TestStep.LIBRARY -> TrialLibrary(lab, export) { deletion = it }
            TestStep.REVIEW -> key(lab.selected) { ReviewPane(lab) }
            TestStep.EDIT -> EditTags(lab)
        }
    }
    if (deletion.isNotEmpty()) {
        AlertDialog(onDismissRequest = { deletion = emptySet() },
            title = { Text(when {
                deletion.size == 1 -> "删除记录 #" + deletion.single() + "？"
                deletion.size == lab.ids.size -> "删除全部 " + deletion.size + " 条记录？"
                else -> "删除选中的 " + deletion.size + " 条记录？"
            }) },
            text = { Text("将永久删除所选记录的原始波形、录制版本和对应标注。独立保存的动作列表和实验配置会保留。") },
            confirmButton = {
                TextButton({
                    lab.deleteRecords(deletion)
                    deletion = emptySet()
                }) { Text("确认删除", color = colors.error) }
            },
            dismissButton = { TextButton({ deletion = emptySet() }) { Text("取消") } })
    }
}

@Composable
private fun ColumnScope.PlanPage(lab: TestSession, running: Boolean, home: () -> Unit) {
    var managingActions by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var instructions by remember { mutableStateOf(false) }
    var overwrite by remember { mutableStateOf<String?>(null) }
    val plan = lab.plan
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (running) Hint("日常监测正在运行。请回到首页结束监测，再开始测试。", Peach)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton({ lab.navigate(TestStep.PLANS) }, modifier = Modifier.weight(1f),
                enabled = !lab.busy) {
                Mark(Symbol.SETTINGS, size = 17)
                Text("  " + (lab.name ?: "实验配置"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton({ naming = true }, enabled = !lab.busy && !lab.plansUnavailable) { Text("保存配置") }
            lab.previous?.let { last ->
                TextButton({ lab.selectPlan(last) }, enabled = !lab.busy) { Text("重复上次") }
            }
        }
        PlanEditor(lab, plan, lab::revise, managingActions, { managingActions = it })
    }
    Column(Modifier.padding(bottom = 8.dp)) {
        if (running) {
            Action("返回监测页", Symbol.HOME, onClick = home)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(plan.summary, Modifier.weight(1f), color = Mint, fontSize = 13.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton({ instructions = true }) {
                    Mark(Symbol.SHIELD, colors.secondary, 15)
                    Hint("  仅存本机")
                    Mark(Symbol.NEXT, colors.secondary, 14)
                }
            }
            Action(if (lab.busy) "处理中" else "开始录制", Symbol.REC,
                !lab.busy && !managingActions, onClick = lab::prepare)
        }
    }
    if (instructions) {
        AlertDialog(onDismissRequest = { instructions = false },
            title = { Text("测试和本机保存") },
            text = { Text("倒计时 3 秒后静音录制一次，离开测试页会取消。请用厚软垫保护手机。\n\n" +
                "录制完成后，在本机保存加速度和角速度波形、相对时间、实验标签和录制时的应用版本。\n\n" +
                "点动作区的「管理」可移除标签。动作列表、实验配置和记录分别保存。请勿填写个人信息。") },
            confirmButton = { TextButton({ instructions = false }) { Text("知道了") } })
    }
    if (naming) {
        LabelDialog("保存实验配置", lab.name.orEmpty(), { naming = false }) { label ->
            naming = false
            if (label in lab.plans) overwrite = label else lab.savePlan(label)
        }
    }
    overwrite?.let { label ->
        AlertDialog(onDismissRequest = { overwrite = null },
            title = { Text("更新同名配置？") },
            text = { Text("将更新「$label」。已录制的测试条件保持不变。") },
            confirmButton = { TextButton({
                lab.savePlan(label)
                overwrite = null
            }) { Text("更新配置") } },
            dismissButton = { TextButton({ overwrite = null }) { Text("取消") } })
    }
}

@Composable
private fun SavedPlans(lab: TestSession) {
    var deleting by remember { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Hint("选择配置后可调整实验条件，再用同名保存来更新。每次只进行一项实验。")
            TextButton({ lab.selectPlan(TrialPlan()) }, enabled = !lab.busy) { Text("新建实验") }
        }
        if (lab.plansUnavailable) item {
            Hint("无法读取配置文件。可以重新进入测试页后重试，或清除配置后重新保存。", Peach)
            TextButton({ clearing = true }, enabled = !lab.busy) { Text("清除无法读取的配置", color = Peach) }
        } else if (lab.plans.isEmpty()) item { Hint("还没有配置。设置好动作和环境后，点「保存配置」。") }
        items(lab.plans.entries.toList(), key = { it.key }) { (name, plan) ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    IconButton({ deleting = name }, Modifier.semantics {
                        contentDescription = "删除配置 $name"
                    }, enabled = !lab.busy) { Mark(Symbol.TRASH, Peach) }
                }
                Hint(plan.summary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint(plan.expectation + " · " + plan.seconds + " 秒")
                    Spacer(Modifier.weight(1f))
                    TextButton({ lab.selectPlan(plan, name) }, enabled = !lab.busy) { Text("使用并调整") }
                }
            }
        }
    }
    if (clearing) {
        AlertDialog(onDismissRequest = { clearing = false },
            title = { Text("清除实验配置？") },
            text = { Text("将永久删除所有已保存的实验配置。录制记录、波形和标签都会保留。") },
            confirmButton = { TextButton({
                clearing = false
                lab.clearUnreadablePlans()
            }) { Text("确认清除", color = colors.error) } },
            dismissButton = { TextButton({ clearing = false }) { Text("取消") } })
    }
    deleting?.let { label ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text("删除配置？") }, text = { Text("将移除「$label」，已录制的测试片段会保留。") },
            confirmButton = { TextButton({
                deleting = null
                lab.deletePlan(label)
            }) { Text("删除配置", color = colors.error) } },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } })
    }
}

@Composable
private fun ColumnScope.CapturePane(lab: TestSession) {
    val waiting = lab.step == TestStep.COUNTDOWN
    val seconds = lab.recording.seconds
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Hint(lab.recording.summary, Mint)
        if (waiting) {
            Spacer(Modifier.height(60.dp))
            Text(lab.countdown.toString(), color = Mint, fontSize = 96.sp, fontWeight = FontWeight.Bold)
            Text("录制开始后再做动作")
            Hint("准备期间不采样")
            Hint("请用厚软垫保护手机。录制后，波形、相对时间和标签仅保存在本机，可随时删除。")
        } else {
            val elapsed = lab.elapsedMs / 1000f
            Text(formatSeconds(seconds - elapsed) + " 后自动结束", fontSize = 24.sp, color = Peach,
                fontWeight = FontWeight.Bold)
            LinearProgressIndicator(progress = { elapsed / seconds }, modifier = Modifier.fillMaxWidth())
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
private fun ColumnScope.EditTags(lab: TestSession) {
    var managingActions by remember(lab.selected) { mutableStateOf(false) }
    val alarm = lab.tags.alarm
    var outcome by remember(lab.selected) { mutableStateOf(lab.tags.outcome) }
    var draft by remember(lab.selected) {
        mutableStateOf(lab.tags.plan ?: TrialPlan(height = 0, action = "未分类", surface = "未分类"))
    }
    Column(Modifier.weight(1f).verticalScroll(remember { ScrollState(0) }),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (alarm != null) {
            Hint("报警 #${lab.selected} · ${levelNames[alarm.level.ordinal]}档 · 已保存原始波形，标签可稍后补充。")
            Panel {
                Heading("实际发生了什么", Symbol.CHECK)
                Choices(listOf("确实掉落", "没有掉落", "实验无效"), outcome.ordinal - 1) {
                    outcome = Outcome.entries[it + 1]
                }
            }
        } else Hint("仅修改这次测试的条件，不改变原始波形、实际结果或已保存的配置。")
        PlanEditor(lab, draft, { draft = it }, managingActions, { managingActions = it },
            showDuration = false, alarm = alarm != null)
    }
    Box(Modifier.padding(vertical = 12.dp)) {
        Action("保存标签", Symbol.CHECK, !lab.busy && !managingActions) {
            lab.update(lab.tags.copy(plan = draft, outcome = outcome))
        }
    }
}

@Composable
private fun ReviewPane(lab: TestSession) {
    val samples = lab.samples
    val tags = lab.tags
    val plan = tags.plan
    val outcome = tags.outcome
    val confirmed = outcome == Outcome.DROP || outcome == Outcome.NO_DROP
    var evidence by remember { mutableStateOf(false) }
    val analysis = remember(samples, tags.fromNs, tags.toNs) {
        analyzeTrial(samples, tags.fromNs, tags.toNs)
    }
    Column(Modifier.fillMaxWidth().verticalScroll(remember { ScrollState(0) }).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val recorded = tags.recordedVersion?.let { "v${it.name} (${it.code})" } ?: "版本未知"
        val current = AppVersion.current
        Hint("录制 $recorded  ·  回放 v${current.name} (${current.code})")
        tags.alarm?.let {
            val actual = if (outcome == Outcome.NO_DROP) "实测误报" else "监测报警"
            Hint("$actual · ${levelNames[it.level.ordinal]}档 · 原触发点 ${formatSeconds(it.triggerNs / 1e9f)}", Peach)
        }
        if (plan == null) Hint("未分类 · 可点「编辑标签」补充这次动作。")
        else {
            Hint(plan.summary, Mint)
            if (tags.alarm == null) Hint(plan.expectation + " · 录制上限 " + plan.seconds + " 秒")
        }
        Panel {
            Heading("实际发生了什么", Symbol.CHECK, "#" + lab.selected)
            Choices(listOf("确实掉落", "没有掉落", "实验无效"), outcome.ordinal - 1, !lab.busy) {
                lab.update(tags.copy(outcome = Outcome.entries[it + 1]))
            }
            when {
                outcome == Outcome.UNKNOWN -> Hint("选择实际结果后，对比三档判断。实际结果与预期分开保存。")
                outcome == Outcome.INVALID -> Hint("无效实验会保留波形，跳过误报和漏报评价。")
                !analysis.usable -> Hint("区间内连续的加速度样本不足，无法评价。请扩大区间或重新录制。", Peach)
                else -> {
                    analysis.hits.forEachIndexed { index, time ->
                        val correct = (time != null) == (outcome == Outcome.DROP)
                        val result = when {
                            time != null -> if (correct) "检出" else "误报"
                            correct -> "正确忽略"
                            else -> "漏报"
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(levelNames[index], Modifier.weight(1f))
                            Hint(when {
                                time != null -> formatSeconds(time / 1e9f)
                                analysis.filteredSwings[index] != null -> "疑似挥舞已过滤"
                                else -> "未触发"
                            })
                            Spacer(Modifier.width(14.dp))
                            Text(result, color = if (correct) Mint else Peach, fontWeight = FontWeight.Bold)
                        }
                    }
                    Hint(if (tags.alarm != null) "以上为当前选区的回放结果。更改选区不会改变实测报警。"
                        else "按已应用区间判定，时间从录制开始算起。回放不响铃。")
                }
            }
            if (confirmed && (analysis.evidence.any { it != null } || analysis.filteredSwings.any { it != null })) {
                TextButton({ evidence = true }) {
                    Text(if (analysis.filteredSwings.any { it != null }) "查看判定依据" else "查看触发依据")
                }
            }
        }
        val shown = if (confirmed) analysis else analysis.copy(evidence = List(3) { null })
        AnalysisPanel(samples, tags.fromNs, tags.toNs, shown) { from, to ->
            lab.update(tags.copy(fromNs = from, toNs = to))
        }
        if (plan != null && tags.alarm == null) Action("重复这次实验", Symbol.REC, !lab.busy) { lab.selectPlan(plan) }
        TextButton({ lab.navigate(TestStep.PLAN) }, Modifier.fillMaxWidth(), enabled = !lab.busy) {
            Text("返回测试")
        }
        Spacer(Modifier.height(8.dp))
    }
    if (evidence) EvidenceDialog(analysis) { evidence = false }
}

@Composable
private fun EvidenceDialog(analysis: TrialAnalysis, close: () -> Unit) {
    val filtered = analysis.filteredSwings.any { it != null }
    AlertDialog(onDismissRequest = close, title = { Text(if (filtered) "挥舞过滤与触发依据" else "首次触发依据") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Hint("每档显示选区内的首次触发及之前首次过滤的疑似挥舞。仅凭波形无法确定手机是否离手。")
                analysis.evidence.forEachIndexed { index, hit ->
                    HorizontalDivider()
                    Heading(levelNames[index], Symbol.LEVEL,
                        if (hit == null) "未触发" else formatSeconds(hit.triggerNs / 1e9f))
                    analysis.filteredSwings[index]?.let { swing ->
                        Hint("${formatSeconds(swing.supportNs / 1e9f)} · 疑似挥舞已过滤", Peach)
                        Hint("转动达到 2.5 rad/s，连续近失重占比低于 50%。")
                        Hint(ratioText(swing.deepDurationNs, swing.lowDurationNs))
                    }
                    if (hit != null) {
                        val cues = listOfNotNull("转动".takeIf { hit.rotated }, "急减速".takeIf { hit.impact },
                            "趋稳".takeIf { hit.settled })
                        Hint("触发时 · " + ratioText(hit.deepDurationNs, hit.lowDurationNs))
                        if (hit.usedReboundTime) {
                            Hint(java.lang.String.format(java.util.Locale.ROOT,
                                "回弹后确认 · 首次承托后 %.1f ms 触发", hit.confirmationNs / 1e6), Mint)
                        }
                        Hint(java.lang.String.format(java.util.Locale.ROOT,
                            "失重积分 %.1f ms ≥ 门槛 %.1f ms", hit.deficitMs, hit.requiredMs), Mint)
                        if (cues.isNotEmpty()) Hint("降低积分门槛的因素 · " + cues.joinToString("、"))
                    }
                }
                Hint("均衡档要求连续 40 ms 不高于 0.24 g，保守档要求连续 60 ms 不高于 0.20 g。灵敏档不限制近失重时长，也不做挥舞过滤。")
            }
        }, confirmButton = { TextButton(close) { Text("知道了") } })
}

private fun ratioText(deepNs: Long, lowNs: Long): String {
    // Truncate fractional percent so that a rejected 49.99% never displays as 50%.
    val tenths = deepNs * 1000 / lowNs
    return "最长连续近失重 ${deepNs / 1_000_000} ms / 低加速度 ${lowNs / 1_000_000} ms" +
        "，占 ${tenths / 10}.${tenths % 10}%"
}
