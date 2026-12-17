package app.phonedropwarning

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlin.math.roundToInt

private val dropActions = listOf("直接掉落", "口袋滑落", "手中滑落", "坐起滑落", "贴衣滑落", "翻滚掉落")
private val noLandingActions = listOf("上下挥舞", "放入口袋", "小臂放下", "正常起身", "快速挥舞", "跑步", "跳跃")
internal val allActions = dropActions + "主动轻放" + noLandingActions
internal val allSurfaces = listOf(
    "软垫", "松雪", "压实雪", "冰面", "泥土路", "草地", "沙地",
    "水泥地", "木地板", "地毯", "床铺", "手掌接住", "无落地",
)
private val heightPresets = listOf(10, 20, 30, 50, 100, 150, 200)
private val durations = listOf(5, 10, 15)

// Apply defaults only when switching actions. A manual override survives all other edits.
private fun TrialPlan.selectAction(next: String): TrialPlan {
    if (action == next) return this
    val landing = if (surface == "无落地") "软垫" else surface
    return when (next) {
        in noLandingActions -> copy(action = next, expected = false, height = -1, surface = "无落地")
        "主动轻放" -> copy(action = next, expected = false, height = -1, surface = landing)
        in dropActions -> copy(action = next, expected = true,
            height = if (height == -1) 30 else height, surface = landing)
        else -> copy(action = next)
    }
}

@Composable
fun PlanEditor(
    plan: TrialPlan, onChange: (TrialPlan) -> Unit, showDuration: Boolean = true,
    alarm: Boolean = false, recent: List<String> = emptyList(),
) {
    Panel {
        val common = if (alarm) listOf("上下挥舞", "放入口袋", "小臂放下", "口袋滑落", "手中滑落")
            else dropActions.take(4) + "正常起身"
        PlanChoices(
            if (alarm) "报警时的动作" else "接下来做什么", Symbol.TEST, "动作", plan.action,
            common, allActions, columns = 3, recent = recent,
        ) { onChange(plan.selectAction(it)) }
        HeightEditor(plan.height) { onChange(plan.copy(height = it)) }
        PlanChoices(
            "落地环境", Symbol.PEAK, "环境", plan.surface,
            allSurfaces.take(3), allSurfaces, columns = 4,
        ) { onChange(plan.copy(surface = it)) }
        if (!alarm) HorizontalDivider(color = colors.outlineVariant)
        if (!alarm) PlanRow("预期", Symbol.BELL) {
            Choices(listOf("应报警", "不报警"), if (plan.expected) 0 else 1) {
                onChange(plan.copy(expected = it == 0))
            }
        }
        if (showDuration) {
            PlanRow("时长", Symbol.REC) {
                Choices(durations.map { "$it 秒" }, durations.indexOf(plan.seconds)) {
                    onChange(plan.copy(seconds = durations[it]))
                }
            }
        }
    }
}

@Composable
private fun PlanRow(title: String, icon: Symbol, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Mark(icon, colors.primary, 18)
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun PlanChoices(
    title: String, icon: Symbol, kind: String, current: String, shortcuts: List<String>,
    options: List<String>, columns: Int, recent: List<String> = emptyList(), select: (String) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val unset = current == "未分类"
    val custom = current !in options && !unset
    val visible = if (current in shortcuts || unset) shortcuts
        else shortcuts.dropLast(1) + if (custom) "自定义" else current
    val selected = if (custom) visible.lastIndex else visible.indexOf(current)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(title, icon)
        Choices(visible + "更多$kind", selected, columns = columns) { index ->
            when {
                index == visible.size -> picking = true
                custom && index == selected -> editing = true
                else -> select(visible[index])
            }
        }
        if (custom) Hint("自定义$kind · $current", colors.primary)
        if (recent.isNotEmpty()) {
            Hint("最近使用 · 自定义动作")
            val quick = recent.take(3)
            Choices(quick, quick.indexOf(current), columns = quick.size) { select(quick[it]) }
        }
    }
    if (picking || editing) {
        LabelDialog(
            title = "自定义$kind", initial = if (custom) current else "",
            onDismiss = { editing = false; picking = false },
            presets = if (picking) recent + options else emptyList(), current = current, kind = kind,
        ) {
            editing = false
            picking = false
            select(it)
        }
    }
}

@Composable
private fun HeightEditor(height: Int, onChange: (Int) -> Unit) {
    // Stepping across a preset (e.g. 49 → 50) must not make the adjustment controls disappear.
    var adjusted by remember { mutableStateOf<Int?>(null) }
    val refining = height > 0 && (height == adjusted || height !in heightPresets)
    fun adjust(next: Int) {
        adjusted = next
        onChange(next)
    }
    val custom = heightPresets.size
    val selected = when {
        height == 0 -> custom + 1
        height == -1 -> custom + 2
        refining -> custom
        else -> heightPresets.indexOf(height)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading("落差", Symbol.LEVEL, if (height > 0) "$height cm" else "")
        Choices(heightPresets.map { "$it" } + listOf("自定", "未知", "不适用"), selected, columns = 5) {
            adjusted = null
            when (it) {
                custom -> adjust(if (height > 0) height else 30)
                custom + 1 -> onChange(0)
                custom + 2 -> onChange(-1)
                else -> onChange(heightPresets[it])
            }
        }
        if (refining) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ adjust(height - 1) }, enabled = height > 10) { Text("−1") }
                Slider(height.toFloat(), { adjust(it.roundToInt()) },
                    Modifier.weight(1f), valueRange = 10f..200f)
                TextButton({ adjust(height + 1) }, enabled = height < 200) { Text("+1") }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LabelDialog(
    title: String, initial: String, onDismiss: () -> Unit,
    presets: List<String> = emptyList(), current: String = "", kind: String = "",
    onSave: (String) -> Unit,
) {
    var enterText by remember { mutableStateOf(presets.isEmpty()) }
    var draft by remember(title, initial) { mutableStateOf(initial) }
    fun validLine(value: String) = value.length <= 24 &&
        value.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }
    val valid = draft.isNotBlank() && validLine(draft)
    // Constrain the host window independently of the field and keyboard. Resizing
    // a wrap-content dialog as the field measures can cause repeated layouts.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(20.dp),
            contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 360.dp).fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(if (enterText) title else "选择$kind", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    if (!enterText) {
                        Choices(presets, presets.indexOf(current), columns = 3) { onSave(presets[it]) }
                    } else {
                        Hint("只填写测试条件。请勿输入姓名、位置、联系方式等个人信息。")
                        PrivateLabelField(draft) { if (validLine(it)) draft = it }
                        Hint("${draft.length} / 24")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onDismiss) { Text("取消") }
                        if (enterText) Button({ onSave(draft.trim()) }, enabled = valid) { Text("保存") }
                        else Button({ enterText = true }) { Text(title) }
                    }
                }
            }
        }
    }
}

// Keep drafts out of saved state and ask the keyboard not to learn from these labels.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PrivateLabelField(draft: String, onChange: (String) -> Unit) {
    CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
        InterceptPlatformTextInput(interceptor = { request, next ->
            next.startInputMethod { info ->
                request.createInputConnection(info).also {
                    info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            }
        }) {
            BasicTextField(
                value = draft,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 16.dp),
                cursorBrush = SolidColor(colors.primary),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                singleLine = true,
                decorationBox = { field ->
                    Box {
                        if (draft.isEmpty()) Text("输入名称", color = colors.secondary)
                        field()
                    }
                },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            )
        }
    }
}
