package app.phonedropwarning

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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun HomePage(
    state: MonitorStatus, options: Options, notifications: Boolean,
    toggle: () -> Unit, tonePicker: () -> Unit,
) {
    val running = state.running
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heroHeight = (maxHeight - 290.dp).coerceIn(302.dp, 570.dp)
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
                if (running && !notifications) Hint("通知已关闭，锁屏时可能看不到停响按钮。", colors.error)
                Panel {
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
                    Hint("本机判断 · 日常监测不留记录")
                }
            }
        }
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
private fun ToneRow(options: Options, running: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(!running, onClick = pick)
        .heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Mark(Symbol.AUDIO, colors.primary, 18)
        Spacer(Modifier.width(8.dp))
        Text("提醒音效", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(toneNames[options.tone.ordinal], color = colors.secondary, fontSize = 14.sp)
        if (!running) Mark(Symbol.NEXT, colors.secondary, 18)
    }
}

@Composable
fun SettingsPage(options: Options, running: Boolean, tonePicker: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeader("设置", Symbol.SETTINGS)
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
            ToneRow(options, running, tonePicker)
            Hint(if (running) "结束监测后可切换和试听音效。"
                else "使用媒体音量。出发前请试听，确认戴耳机时也能听见。")
        }
        Panel {
            Heading("隐私与使用", Symbol.SHIELD)
            Hint("只使用加速度计和陀螺仪。不读取手机型号、位置或个人文件，不联网。日常监测不保存动作。")
            Hint("只有主动录制的测试片段会留在本机。可在「测试校正」中逐条或全部删除。")
            Hint("锁屏和系统省电可能延迟提醒。应用在前台响铃时，可按任一音量键停响。")
        }
        Hint("本次选择只在当前进程内有效。进程结束后恢复默认设置。")
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun ToneDialog(options: Options, preview: AlertSound, close: () -> Unit) {
    var error by remember { mutableStateOf(false) }
    DisposableEffect(preview) { onDispose { preview.stop() } }
    AlertDialog(onDismissRequest = close, title = { Text("提醒音效") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint("请先调低媒体音量，再试听。")
                Tone.entries.forEach { tone ->
                    val active = options.tone == tone
                    Row(Modifier.fillMaxWidth().clickable {
                        preview.stop()
                        options.tone = tone
                    }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = active, onClick = null)
                        Spacer(Modifier.width(10.dp))
                        Text(toneNames[tone.ordinal], Modifier.weight(1f))
                        TextButton(onClick = { error = !preview.play(tone, loop = false) }) {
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
fun AlarmPage(tone: Tone, error: String?, silence: () -> Unit) {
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
            Text("手机可能掉落", color = Color(0xff77280f), fontSize = 31.sp, fontWeight = FontWeight.Bold)
            Text(error ?: (toneNames[tone.ordinal] + " · 正在响铃"), color = Burnt)
        }
        Action(if (error == null) "停止响铃" else "确认提醒", Symbol.CHECK, background = Burnt, foreground = Color.White,
            large = true, onClick = silence)
        Text("也可按音量键确认\n手机稳定后继续监测", color = Burnt, textAlign = TextAlign.Center)
    }
}
