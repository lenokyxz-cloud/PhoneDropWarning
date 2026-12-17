package app.phonedropwarning

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private fun decimal(value: Double) = String.format(Locale.ROOT, "%.2f", value)
fun formatSeconds(time: Float) = decimal(time.toDouble()) + " s"

private const val ZOOM_NS = 2_000_000_000L
private data class Cursors(val left: Long, val right: Long, val marks: List<Long>)

private fun rangeLabel(left: Long, right: Long) =
    String.format(Locale.ROOT, "%.3f – %.3f s", left / 1e9, right / 1e9)

/** Only onApply commits a selection. Zoom, pan and draft handles are transient. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnalysisPanel(
    samples: List<MotionSample>,
    fromNs: Long,
    toNs: Long,
    analysis: TrialAnalysis,
    onApply: (Long, Long) -> Unit,
) {
    val end = remember(samples) { samples.maxOfOrNull { it.ns } ?: 0L }
    val accel = remember(samples) { samples.filterNot { it.gyro } }
    val gyro = remember(samples) { samples.filter { it.gyro } }
    var left by remember(samples, fromNs, toNs) { mutableLongStateOf(fromNs.coerceIn(0L, end)) }
    var right by remember(samples, fromNs, toNs) { mutableLongStateOf(toNs.coerceIn(left, end)) }
    var zoomed by remember(samples) { mutableStateOf(false) }
    var pan by remember(samples) { mutableLongStateOf(0L) }
    val viewStart = if (zoomed) pan else 0L
    val span = if (zoomed) ZOOM_NS else end.coerceAtLeast(1L)
    val marks = remember(analysis.hits) { analysis.hits.filterNotNull().distinct() }
    val cursors = Cursors(left, right, marks)
    val changed = left != fromNs || right != toNs
    // Keep the same pointer handler throughout a drag, even as its two bounds move.
    val drag = Modifier.pointerInput(samples, fromNs, toNs, viewStart, span) {
        fun timeAt(x: Float): Long =
            viewStart + ((x.toDouble() / size.width.coerceAtLeast(1)).coerceIn(0.0, 1.0) * span).roundToLong()
        var moveLeft = false
        detectHorizontalDragGestures(
            onDragStart = { p ->
                val ns = timeAt(p.x)
                moveLeft = if (left == right) ns < left else abs(ns - left) <= abs(ns - right)
            },
            onHorizontalDrag = { change, _ ->
                val ns = timeAt(change.position.x)
                if (moveLeft) left = ns.coerceAtMost(right) else right = ns.coerceIn(left, end)
            },
        )
    }
    Panel {
        Heading("波形与选区", Symbol.TEST, if (changed) "尚未应用" else "已应用")
        if (end > ZOOM_NS) {
            Choices(listOf("完整片段", "局部 · 2 秒"), if (zoomed) 1 else 0) {
                zoomed = it == 1
                if (zoomed) {
                    val center = if (changed) (left + right) / 2 else marks.minOrNull() ?: (left + right) / 2
                    pan = (center - ZOOM_NS / 2).coerceIn(0L, end - ZOOM_NS)
                }
            }
        }
        val startSec = viewStart / 1e9f
        val spanSec = span / 1e9f
        Trace(accel, startSec, spanSec, colors.primary, "合加速度", "g", false, drag, cursors)
        Trace(gyro, startSec, spanSec, colors.error, "角速度", "rad/s", false, drag, cursors)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Hint(formatSeconds(startSec))
            Hint(formatSeconds(startSec + spanSec / 2))
            Hint(formatSeconds(startSec + spanSec))
        }
        if (zoomed) {
            val limit = end - ZOOM_NS
            Slider((pan.toDouble() / limit).toFloat(), { pan = (it.toDouble() * limit).roundToLong() },
                Modifier.semantics { contentDescription = "平移局部波形" })
        }
        if (marks.isNotEmpty()) Hint("虚线标出已应用区间内各档的首次触发，重合时只画一条。")
        HorizontalDivider(color = colors.outlineVariant)
        Heading("选区", Symbol.LEVEL, rangeLabel(left, right))
        if (end > 0L) {
            val startFraction = (left.toDouble() / end).toFloat()
            val endFraction = (right.toDouble() / end).toFloat()
            RangeSlider(
                value = startFraction..endFraction,
                onValueChange = { next ->
                    if (next.start != startFraction) {
                        left = (next.start.toDouble() * end).roundToLong().coerceIn(0L, right)
                    }
                    if (next.endInclusive != endFraction) {
                        right = (next.endInclusive.toDouble() * end).roundToLong().coerceIn(left, end)
                    }
                },
                modifier = Modifier.semantics { contentDescription = "全段选区起点与终点" },
            )
        }
        Hint("横拖波形或滑块调整起止点。应用后重新分析，原始记录保持完整。")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({
                left = 0L
                right = end
                zoomed = false
            }, Modifier.weight(1f), enabled = left != 0L || right != end || zoomed) { Text("恢复全段") }
            Button({ onApply(left, right) }, Modifier.weight(1f),
                enabled = changed && left < right) { Text("应用区间") }
        }
        HorizontalDivider(color = colors.outlineVariant)
        Heading("已应用区间", Symbol.CHECK, rangeLabel(fromNs, toNs))
        AnalysisMetrics(analysis)
    }
}

@Composable
private fun AnalysisMetrics(analysis: TrialAnalysis) {
    fun number(value: Double?, unit: String) = value?.let { decimal(it) + " " + unit } ?: "—"
    val readings = listOf(
        "加速度采样率" to number(analysis.accelerationHz, "Hz"),
        "角速度采样率" to number(analysis.rotationHz, "Hz"),
        "最低合加速度" to number(analysis.minimumG, "g"),
        "峰值合加速度" to number(analysis.peakG, "g"),
        "最大角速度" to number(analysis.peakRadPerSec, "rad/s"),
        "最长连续低重力" to number(analysis.minimumG?.let { analysis.longestLowNs / 1e6 }, "ms"),
        "最大等效失重积分" to number(analysis.minimumG?.let { analysis.maxDeficitMs }, "ms"),
    )
    readings.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { (name, reading) ->
                Column(Modifier.weight(1f)) {
                    Hint(name)
                    Text(reading, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                }
            }
        }
    }
    if (!analysis.usable) Hint("连续加速度样本不足，建议扩大区间或重新录制。", colors.error)
    if (analysis.gaps > 0) Hint("加速度断档 ${analysis.gaps} 次，断档两侧分开计算。", colors.error)
    val start = decimal(DropDetector.START_G)
    val support = decimal(DropDetector.SUPPORT_G)
    val gap = DropDetector.MAX_GAP_NS / 1_000_000L
    Hint("采样率是各路平均值。低重力从 ≤ $start g 起算，到 ≥ $support g 或间隔超过 $gap ms 时断开。")
    Hint("每对相邻读数取较小的失重量积分。持续 0.20 g 达 10 ms，折合完全失重 8 ms。时长和积分分别取单段最大值，含未落地的片段。")
    if (analysis.longestLowNs >= DropDetector.MAX_FALL_NS) {
        Hint("低重力持续过久。超过 ${DropDetector.MAX_FALL_NS / 1_000_000L} ms 仍未恢复承托时，检测器会放弃这次判定。", colors.error)
    }
}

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
    modifier: Modifier = Modifier, cursors: Cursors? = null,
) {
    val grid = colors.outlineVariant
    val handle = colors.primary
    val hit = colors.onSurface
    val to = from + span
    val visible = remember(source, from, span) { source.filter { it.ns / 1e9f in from..to } }
    val peak = remember(visible) { visible.maxOfOrNull { it.value } }
    val hz = if (visible.size > 1) {
        val duration = visible.last().ns - visible.first().ns
        if (duration > 0L) ((visible.size - 1) * 1e9 / duration).roundToInt() else null
    } else null
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Mark(if (unit == "g") Symbol.TEST else Symbol.AUDIO, tint, 17)
        Text(name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Spacer(Modifier.weight(1f))
        if (peak != null) {
            Hint(if (cursors == null) "峰值" else "视窗峰值")
            Text(decimal(peak) + " " + unit, color = tint, fontFamily = FontFamily.Monospace,
                fontSize = 15.sp, fontWeight = FontWeight.Bold)
        } else Hint(if (live) "等待信号" else "此区间无数据")
    }
    Canvas(modifier.fillMaxWidth().height(82.dp)) {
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
            fun xAt(ns: Long) = (ns / 1e9f - from) / span * size.width
            if (cursors != null) {
                val x = xAt(cursors.left)
                drawRect(handle.copy(alpha = 0.09f), Offset(x, 0f), Size(xAt(cursors.right) - x, size.height))
            }
            for (sample in visible) {
                val x = xAt(sample.ns)
                val y = (1f - (sample.value / top).toFloat()) * (size.height - 4f) + 2f
                if (last < 0 || sample.ns - last > DropDetector.MAX_GAP_NS) {
                    path.moveTo(x, y)
                    drawCircle(tint, 1.2.dp.toPx(), Offset(x, y))
                } else path.lineTo(x, y)
                last = sample.ns
            }
            drawPath(path, tint, style = Stroke(1.6.dp.toPx()))
            if (cursors != null) {
                for (ns in listOf(cursors.left, cursors.right)) {
                    val x = xAt(ns)
                    drawLine(handle, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                    drawCircle(handle, 4.dp.toPx(), Offset(x, 4.dp.toPx()))
                }
                for (ns in cursors.marks) {
                    val x = xAt(ns)
                    drawLine(hit, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())))
                }
            }
        }
    }
    if (hz != null && cursors == null) {
        val low = if (unit == "g") "    最低 " + decimal(visible.minOf { it.value }) + " g" else ""
        Hint("区间均值 $hz Hz" + low)
    }
}
