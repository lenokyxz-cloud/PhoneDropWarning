package app.phonedropwarning

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun AudioSettings(options: Options, running: Boolean, preview: AlertSound, tonePicker: () -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val profile = options.sound
    val enabled = !running
    fun stopPreview() {
        preview.stop()
        error = false
    }
    Panel {
        Heading("提醒模式", Symbol.BELL, if (options.outdoor) "系统闹钟音量" else "系统媒体音量")
        Choices(listOf("普通模式", "户外模式"), if (profile.outdoor) 1 else 0, enabled) {
            stopPreview()
            if (it == 0) options.useMedia() else if (!profile.outdoor) confirming = true
        }
        Hint(if (running) "正在监测，结束后可修改声音设置。"
            else if (profile.outdoor) "与系统闹钟共用音量，不改变音乐音量。请在出发前试听。"
            else "与音乐共用媒体音量。想让提醒声独立于音乐，请选择户外模式。")
        HorizontalDivider(color = colors.outlineVariant)
        ToneRow(options, running) {
            stopPreview()
            tonePicker()
        }
        Strength(profile.strength, enabled) {
            stopPreview()
            options.setStrength(it)
        }
        Heading("渐强时间", Symbol.LEVEL, "持续响铃至手动停止")
        val times = listOf(0, 3, 5)
        Choices(listOf("关闭", "3 秒", "5 秒"), times.indexOf(profile.rampSeconds), enabled) {
            options.setRamp(times[it])
        }
        if (error) Hint("无法播放，请检查音频输出后重试。", colors.error)
        OutlinedButton({
            error = !preview.play(options.tone, false, profile)
        }, Modifier.fillMaxWidth(), enabled = enabled) {
            Mark(Symbol.PLAY, size = 17)
            Text("  试听设定强度")
        }
    }
    if (confirming && enabled) {
        var draft by remember { mutableIntStateOf(options.outdoorLevel) }
        var failed by remember { mutableStateOf(false) }
        DisposableEffect(preview) { onDispose { preview.stop() } }
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("确认户外提醒音量") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text("户外模式使用系统闹钟音量", fontWeight = FontWeight.Bold, color = colors.primary)
                    Text("将播放「${toneNames[options.tone.ordinal]}」。请先检查系统闹钟音量，应用不会更改闹钟或音乐的音量。")
                    Strength(draft, true) {
                        preview.stop()
                        failed = false
                        draft = it
                    }
                    Hint("建议先摘下耳机。试听会按设定强度播放一次，跳过渐强。勿扰模式及耳机可能影响实际发声。")
                    OutlinedButton({
                        failed = !preview.play(options.tone, false, AlertProfile(true, draft))
                    }, Modifier.fillMaxWidth()) {
                        Mark(Symbol.PLAY, size = 17)
                        Text("  试听户外提醒")
                    }
                    if (failed) Hint("未能播放，请检查音频输出。", colors.error)
                }
            },
            dismissButton = { TextButton({ confirming = false }) { Text("取消") } },
            confirmButton = { TextButton({
                options.confirmOutdoor(draft)
                confirming = false
            }) { Text("确认音量并启用") } },
        )
    }
}

@Composable
private fun Strength(percent: Int, enabled: Boolean, set: (Int) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("提醒强度", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("$percent%", color = colors.primary, fontWeight = FontWeight.Bold)
        }
        Slider(percent.toFloat(), { set(it.roundToInt()) }, Modifier.semantics {
            contentDescription = "提醒强度"
        }, enabled = enabled, valueRange = 10f..100f, steps = 17)
    }
}
