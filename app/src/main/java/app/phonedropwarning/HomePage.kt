package app.phonedropwarning

import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun HomePage(
    state: MonitorStatus, options: Options, access: AlarmAccess,
    toggle: () -> Unit, tonePicker: () -> Unit,
    lab: TestSession, recordNext: Boolean, setRecording: (Boolean) -> Unit, editAlarm: (Int) -> Unit,
) {
    val running = state.running
    val recording = if (running) state.recordAlarms else recordNext
    val pending = lab.unlabelled.firstOrNull()
    var explain by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heroHeight = (maxHeight - (if (pending == null) 362.dp else 413.dp)).coerceIn(255.dp, 570.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(heroHeight)) {
                Landscape(options.style, plainColor = options.plainColor)
                val tint = if (options.darkSky) Color.White else Ink
                Column(Modifier.statusBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Mark(Symbol.PEAK, tint, 25)
                        Spacer(Modifier.width(8.dp))
                        Text("掉落提醒", Modifier.weight(1f), color = tint,
                            fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.background(tint.copy(alpha = .09f), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).background(
                                if (running && state.ready) (if (options.darkSky) Mint else Pine)
                                else tint.copy(alpha = .6f), CircleShape))
                            Spacer(Modifier.width(6.dp))
                            Text(if (running) "已开启" else "待机", color = tint, fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.height((heroHeight * .07f).coerceAtMost(32.dp)))
                    val title = when {
                        !running -> "准备出发"
                        !state.ready -> "等待信号"
                        state.message != null -> "等待稳定"
                        else -> "监测中"
                    }
                    Text(title, color = tint, fontSize = 32.sp, lineHeight = 39.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    if (running) RunningTimer(state.startedAtMs, tint)
                    else Text("手机掉落时，听声找回", color = tint, fontSize = 14.sp)
                }
            }
            Column(Modifier.offset(y = (-22).dp).fillMaxWidth()
                .background(colors.background, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                .padding(horizontal = 20.dp).padding(top = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Action(if (running) "结束监测" else "开始监测",
                    if (running) Symbol.STOP else Symbol.POWER,
                    background = if (running) colors.primaryContainer else colors.primary,
                    foreground = if (running) colors.primary else colors.onPrimary, onClick = toggle)
                state.message?.let { Hint(it, colors.error) }
                if (state.ready && !state.hasGyro) Hint("陀螺仪不可用，仅用加速度计监测", colors.error)
                if (running) access.warning?.let { Hint("$it。请查看「设置 → 锁屏停响」。", colors.error) }
                if (lab.alarmFailure) Hint("上一次报警未能保存，请检查本机剩余空间。", colors.error)
                if (pending != null) {
                    OutlinedButton({ editAlarm(pending) }, Modifier.fillMaxWidth(), enabled = !lab.busy) {
                        Mark(Symbol.TEST, size = 18)
                        Text("  标注报警 #$pending  ·  ${lab.unlabelled.size} 条待标注")
                    }
                }
                Panel {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Mark(Symbol.BELL, colors.primary, 18)
                        Spacer(Modifier.width(8.dp))
                        Text("记录报警", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Hint(if (recording) "仅本次监测" else "关闭")
                        Spacer(Modifier.width(10.dp))
                        Switch(recording, {
                            if (it) explain = true else setRecording(false)
                        }, Modifier.semantics { contentDescription = "记录报警" }, enabled = !running)
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                    val level = options.level.ordinal
                    Heading("灵敏度", Symbol.LEVEL, if (running) "结束监测后可调整"
                        else listOf("减少误报", "适合日常", "优先短距离")[level])
                    Choices(levelNames, level, enabled = !running) { options.level = Sensitivity.entries[it] }
                    HorizontalDivider(color = colors.outlineVariant)
                    ToneRow(options, running, tonePicker)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Mark(Symbol.SHIELD, colors.secondary, 15)
                    Spacer(Modifier.width(5.dp))
                    Hint(if (recording) "只存报警前 2 秒、后 1 秒内的波形" else "本机判断 · 本次监测不保存波形")
                }
            }
        }
    }
    if (explain && !running) {
        AlertDialog(onDismissRequest = { explain = false },
            title = { Text("仅本次监测记录报警？") },
            text = { Text("监测时只在内存保留最近 2 秒。每次报警会把触发前最多 2 秒、后最多 1 秒的加速度和角速度、相对触发时间、灵敏度及应用版本保存到本机。提前停响会缩短片段。\n\n停响后可补标签，也可稍后在「测试校正 → 记录」中查看、导出或删除。下次监测默认关闭。") },
            confirmButton = { TextButton({ explain = false; setRecording(true) }) { Text("本次开启") } },
            dismissButton = { TextButton({ explain = false }) { Text("取消") } })
    }
}

@Composable
private fun RunningTimer(start: Long, tint: Color) {
    var seconds by remember(start) { mutableLongStateOf(0L) }
    LaunchedEffect(start) {
        while (true) {
            seconds = (SystemClock.elapsedRealtime() - start).coerceAtLeast(0) / 1000
            delay(1000)
        }
    }
    Text(String.format(Locale.ROOT, "已开启  %02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60),
        color = tint, fontSize = 15.sp)
}

@Composable
internal fun ToneRow(options: Options, running: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(!running, onClick = pick)
        .heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(Symbol.AUDIO, colors.primary, 18)
        Spacer(Modifier.width(8.dp))
        Text("提醒音效", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text((if (options.outdoor) "户外 · " else "") + toneNames[options.tone.ordinal],
            color = colors.secondary, fontSize = 14.sp)
        if (!running) Mark(Symbol.NEXT, colors.secondary, 18)
    }
}

@Composable
fun SettingsPage(options: Options, running: Boolean, preview: AlertSound, access: AlarmAccess, tonePicker: () -> Unit) {
    var reset by remember { mutableStateOf(false) }
    DisposableEffect(preview) { onDispose { preview.stop() } }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeader("设置", Symbol.SETTINGS)
        AudioSettings(options, running, preview, tonePicker)
        val context = LocalContext.current
        LockScreenControls(access, running, options) {
            preview.stop()
            MonitorService.testKeys(context, options.tone, options.sound)
        }
        Panel {
            Heading("首页背景", Symbol.PEAK)
            Box(Modifier.fillMaxWidth().height(156.dp).clip(RoundedCornerShape(15.dp))) {
                Landscape(options.style, plainColor = options.plainColor)
            }
            Choices(listOf("雪岭", "夕照", "星夜", "纯色"), options.style) { options.style = it }
            if (options.style == 3) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint("色相")
                    Slider(options.hue, { options.hue = it }, Modifier.weight(1f), valueRange = 0f..359f)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint("明暗")
                    Slider(options.light, { options.light = it }, Modifier.weight(1f), valueRange = .18f..1f)
                }
            }
        }
        Panel {
            Heading("隐私与使用", Symbol.SHIELD, "v${AppVersion.current.name}")
            Hint("只使用加速度计和陀螺仪。不读取手机型号、位置或个人文件，不联网。日常监测不保存动作。")
            Hint("记录报警每次需主动开启。报警片段和测试记录包含录制时的应用版本，可在「测试校正」中管理。")
            Hint("可使用系统截图。截图可能含自填标签和波形，分享前请检查。删除记录不会清除截图和导出副本。")
            Hint("锁屏和系统省电可能延迟提醒。请在出发前测试锁屏响铃和停响。")
        }
        TextButton(onClick = { reset = true }, enabled = !running) { Text("恢复默认设置") }
        Spacer(Modifier.height(8.dp))
    }
    if (reset) AlertDialog(onDismissRequest = { reset = false },
        title = { Text("恢复默认设置？") },
        text = { Text("将恢复雪岭、均衡档和普通模式等默认设置。实验配置和测试记录会保留。") },
        confirmButton = { TextButton({
            preview.stop()
            options.reset()
            reset = false
        }) { Text("恢复默认") } },
        dismissButton = { TextButton({ reset = false }) { Text("取消") } })
}

@Composable
private fun LockScreenControls(access: AlarmAccess, running: Boolean, options: Options, test: () -> Unit) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    Panel {
        Heading("锁屏停响", Symbol.BELL, if (access.notifications) "通知已开启" else "通知已关闭")
        Hint("响铃时短按音量加或减。若只改变音量，请点任一掉落通知停响。耳机上的音量键也可能停响。")
        Button({ confirm = true }, Modifier.fillMaxWidth(), enabled = !running) {
            Mark(Symbol.AUDIO, size = 18)
            Spacer(Modifier.width(8.dp))
            Text("测试后台停响")
        }
        if (running) Hint("请先结束监测再测试。")
        access.warning?.let { Hint(it, colors.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({ AlarmNotifications.openSettings(context, false) }, Modifier.weight(1f)) {
                Text("通知设置")
            }
            if (Build.VERSION.SDK_INT >= 34) {
                OutlinedButton({ AlarmNotifications.openSettings(context, true) }, Modifier.weight(1f)) {
                    Text(if (access.fullScreen) "全屏通知已允许" else "允许全屏通知")
                }
            }
        }
    }
    if (confirm && !running) {
        val stream = if (options.outdoor) "闹钟" else "媒体"
        AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("测试后台停响") },
            text = { Text("请先调低系统${stream}音量，摘下耳机。\n\n开始后请在 5 秒内锁屏或回到桌面。听到「${toneNames[options.tone.ordinal]}」后，短按任一音量键，再回来看结果。\n\n测试不弹出锁屏页，不采集动作。测试音最多响 15 秒。") },
            confirmButton = { TextButton({ confirm = false; test() }) { Text("开始测试") } },
            dismissButton = { TextButton({ confirm = false }) { Text("取消") } })
    }
}

@Composable
fun KeyTestCountdown(startedAtMs: Long, cancel: () -> Unit) {
    var seconds by remember(startedAtMs) { mutableIntStateOf(5) }
    LaunchedEffect(startedAtMs) {
        while (seconds > 0) {
            seconds = (5 - (SystemClock.elapsedRealtime() - startedAtMs) / 1000).coerceIn(0, 5).toInt()
            delay(100)
        }
    }
    Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
        Column(Modifier.safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
            Mark(Symbol.BELL, colors.primary, 38)
            Text("现在请锁屏或回到桌面", fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(if (seconds > 0) "$seconds 秒后响铃" else "正在准备测试音", color = colors.primary, fontSize = 20.sp)
            Hint("听到测试音后，短按音量加或减。")
            OutlinedButton(cancel, Modifier.fillMaxWidth()) { Text("取消测试") }
        }
    }
}

@Composable
fun ToneDialog(options: Options, preview: AlertSound, close: () -> Unit) {
    var error by remember { mutableStateOf(false) }
    DisposableEffect(preview) { onDispose { preview.stop() } }
    AlertDialog(onDismissRequest = close, title = { Text("提醒音效") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint("试听使用系统" + (if (options.outdoor) "闹钟" else "媒体") + "音量。请先调低音量。")
                Tone.entries.forEach { tone ->
                    val active = options.tone == tone
                    Row(Modifier.fillMaxWidth().clickable {
                        preview.stop()
                        options.tone = tone
                    }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = active, onClick = null)
                        Spacer(Modifier.width(10.dp))
                        Text(toneNames[tone.ordinal], Modifier.weight(1f))
                        TextButton(onClick = { error = !preview.play(tone, loop = false, profile = options.sound) }) {
                            Mark(Symbol.PLAY, size = 16)
                            Text("试听")
                        }
                    }
                }
                if (error) Hint("无法播放，请稍后重试", colors.error)
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("完成") } })
}

@Composable
fun AlarmPage(tone: Tone, error: String?, testingKeys: Boolean = false, silence: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Color(0xfffff1e7)).safeDrawingPadding()
        .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("掉落提醒", color = Burnt, fontWeight = FontWeight.Bold)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
            Box(Modifier.size(204.dp).background(Burnt.copy(alpha = .06f), CircleShape),
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(158.dp).background(Burnt.copy(alpha = .09f), CircleShape))
                Box(Modifier.size(114.dp).background(Burnt, CircleShape), contentAlignment = Alignment.Center) {
                    Mark(Symbol.BELL, Color.White, 52)
                }
            }
            Text(if (testingKeys) "后台停响测试" else "手机可能掉落",
                color = Color(0xff77280f), fontSize = 31.sp, fontWeight = FontWeight.Bold)
            Text(error ?: (toneNames[tone.ordinal] + " · 正在响铃"), color = Burnt)
        }
        Action(if (error == null) "停止响铃" else "确认提醒", Symbol.CHECK, background = Burnt, foreground = Color.White,
            large = true, onClick = silence)
        Text(if (testingKeys) "请锁屏或回到桌面，再短按音量键\n测试音最多响 15 秒"
            else "也可按音量键确认\n手机稳定后继续监测", color = Burnt, textAlign = TextAlign.Center)
    }
}
