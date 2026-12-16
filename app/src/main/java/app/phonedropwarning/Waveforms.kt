package app.phonedropwarning

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

private fun decimal(value: Double) = String.format(Locale.ROOT, "%.2f", value)
fun formatSeconds(time: Float) = decimal(time.toDouble()) + " s"

@Composable
fun Waveforms(samples: List<MotionSample>, elapsed: Float, live: Boolean) {
    var zoom by remember { mutableStateOf(false) }
    var cursor by remember { mutableFloatStateOf(0f) }
    val span = if (live || zoom) 2f else elapsed.coerceAtLeast(.01f)
    val from = when {
        live -> (elapsed - span).coerceAtLeast(0f)
        zoom -> cursor
        else -> 0f
    }
    val acceleration = remember(samples) { samples.filterNot { it.gyro } }
    val rotation = remember(samples) { samples.filter { it.gyro } }
    Panel {
        if (!live && elapsed > 2f) {
            Choices(listOf("完整片段", "局部 · 2 秒"), if (zoom) 1 else 0) { zoom = it == 1 }
        }
        Trace(acceleration, from, span, Mint, "合加速度", "g", live)
        Trace(rotation, from, span, Peach, "角速度", "rad/s", live)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Hint(formatSeconds(from))
            Hint(formatSeconds(from + span / 2))
            Hint(formatSeconds(from + span))
        }
        if (zoom) {
            Slider(cursor, { cursor = it }, valueRange = 0f..elapsed - 2f)
        }
    }
}

@Composable
private fun Trace(
    source: List<MotionSample>, from: Float, span: Float, tint: Color,
    name: String, unit: String, live: Boolean,
) {
    val grid = colors.outlineVariant
    val to = from + span
    val visible = remember(source, from, span) { source.filter { it.ns / 1e9f in from..to } }
    val peak = visible.maxOfOrNull { it.value }
    val hz = if (visible.size > 1) {
        val duration = visible.last().ns - visible.first().ns
        if (duration > 0L) ((visible.size - 1) * 1e9 / duration).roundToInt() else null
    } else null
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Mark(if (unit == "g") Symbol.TEST else Symbol.AUDIO, tint, 17)
        Text(name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        if (peak != null) {
            Hint("峰值")
            Text(decimal(peak) + " " + unit, color = tint, fontFamily = FontFamily.Monospace,
                fontSize = 15.sp, fontWeight = FontWeight.Bold)
        } else Hint(if (live) "等待信号" else "此区间无数据")
    }
    Canvas(Modifier.fillMaxWidth().height(82.dp)) {
        val top = maxOf(if (unit == "g") 1.8 else 1.0, (peak ?: 0.0) * 1.1)
        for (i in 0..10) {
            val x = size.width * i / 10
            drawLine(grid, Offset(x, 0f), Offset(x, size.height), .65.dp.toPx())
        }
        for (i in 0..4) {
            val y = size.height * i / 4
            drawLine(grid, Offset(0f, y), Offset(size.width, y), .65.dp.toPx())
        }
        val path = Path()
        var last = -1L
        // A gap is missing data, not a measured line between two distant points.
        clipRect {
            for (sample in visible) {
                val x = (sample.ns / 1e9f - from) / span * size.width
                val y = (1f - (sample.value / top).toFloat()) * (size.height - 4f) + 2f
                if (last < 0 || sample.ns - last > 40_000_000L) {
                    path.moveTo(x, y)
                    drawCircle(tint, 1.2.dp.toPx(), Offset(x, y))
                } else path.lineTo(x, y)
                last = sample.ns
            }
            drawPath(path, tint, style = Stroke(1.6.dp.toPx()))
        }
    }
    if (hz != null) {
        val low = if (unit == "g") "    最低 " + decimal(visible.minOf { it.value }) + " g" else ""
        Hint("区间均值 $hz Hz" + low)
    }
}
