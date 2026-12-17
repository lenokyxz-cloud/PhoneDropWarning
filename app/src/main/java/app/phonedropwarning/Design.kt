package app.phonedropwarning

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Foam = Color(0xfff5f9f9)
val Pine = Color(0xff04695b)
val Ink = Color(0xff12374b)
val Night = Color(0xff0b1b26)
val Mint = Color(0xff6de6c2)
val Peach = Color(0xffff9669)
val Burnt = Color(0xffb92f14)
val SnowScheme = lightColorScheme(
    background = Foam, onBackground = Ink, surface = Color.White, onSurface = Ink,
    primary = Pine, onPrimary = Color.White, secondary = Color(0xff4e6a7b),
    primaryContainer = Color(0xffd4ebe6), surfaceVariant = Color(0xffe5eef1),
    outlineVariant = Color(0xffd5e3e7), error = Burnt,
)
val NightScheme = darkColorScheme(
    background = Night, onBackground = Color(0xffedf6fa),
    surface = Color(0xff142b39), onSurface = Color(0xffedf6fa),
    primary = Mint, onPrimary = Color(0xff042d29), secondary = Color(0xffa6c2d2),
    primaryContainer = Color(0xff18473f), surfaceVariant = Color(0xff203b4c),
    outlineVariant = Color(0xff294655), error = Peach,
)
val colors: ColorScheme @Composable get() = MaterialTheme.colorScheme

enum class Symbol(val path: String) {
    PEAK("M2 19L9 6L16 19Z M12 11L15 5L22 19H16 M6 12L9 14L12 12"),
    POWER("M12 2V11 M6 5A9 9 0 1 0 18 5"),
    HOME("M5 4Q-2 12 5 20 M19 4Q26 12 19 20 M8 7Q3 12 8 17 M16 7Q21 12 16 17 M10 12A2 2 0 1 0 14 12A2 2 0 1 0 10 12"),
    TEST("M2 12H8L11 3L14 21L17 12H22"),
    SETTINGS("M3 6H7 M11 6H21 M3 12H14 M18 12H21 M3 18H6 M10 18H21 M7 6A2 2 0 1 0 11 6A2 2 0 1 0 7 6 M14 12A2 2 0 1 0 18 12A2 2 0 1 0 14 12 M6 18A2 2 0 1 0 10 18A2 2 0 1 0 6 18"),
    LEVEL("M4 19V16 M9 19V12 M14 19V8 M19 19V4"),
    AUDIO("M2 10V14 M7 6V18 M12 3V21 M17 7V17 M22 10V14"),
    NEXT("M9 6L15 12L9 18"),
    BACK("M15 5L8 12L15 19"),
    CHECK("M4 12L10 18L21 6"),
    ADD("M12 4V20M4 12H20"),
    EDIT("M4 15L16 3Q17.5 1.5 19 3L21 5Q22.5 6.5 21 8L9 20L3 21ZM14 5L19 10"),
    SHIELD("M12 2L21 6V10Q21 18 12 22Q3 18 3 10V6Z M8 12L11 15L16 9"),
    BELL("M4 17Q6 15 6 10A6 6 0 0 1 18 10Q18 15 20 17Z M10 20Q12 22 14 20 M2 9Q2 5 5 3 M22 9Q22 5 19 3"),
    PLAY("M6 4L20 12L6 20Z"),
    REC("M2 12A10 10 0 1 0 22 12A10 10 0 1 0 2 12 M9 12A3 3 0 1 0 15 12A3 3 0 1 0 9 12"),
    STOP("M5 5H19V19H5Z"),
    FOLDER("M2 6Q2 4 4 4H9L12 7H20Q22 7 22 9V18Q22 20 20 20H4Q2 20 2 18Z"),
    TRASH("M3 6H21 M6 6L7 21H17L18 6 M9 6V3H15V6 M10 10V17 M14 10V17"),
}

@Composable
fun Mark(symbol: Symbol, color: Color = LocalContentColor.current, size: Int = 20) {
    val path = remember(symbol) { PathParser().parsePathString(symbol.path).toPath() }
    Canvas(Modifier.size(size.dp)) {
        scale(this.size.width / 24f, this.size.height / 24f, Offset.Zero) {
            drawPath(path, color, style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(21.dp),
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
fun Heading(title: String, symbol: Symbol, info: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Mark(symbol, colors.primary, 18)
        Text(title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (info.isNotEmpty()) Hint(info)
    }
}

@Composable
fun Hint(text: String, color: Color = colors.secondary) {
    Text(text, fontSize = 13.sp, lineHeight = 20.sp, color = color)
}

@Composable
fun Action(
    text: String, icon: Symbol, enabled: Boolean = true, background: Color = colors.primary,
    foreground: Color = colors.onPrimary, large: Boolean = false, onClick: () -> Unit,
) {
    Button(onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = if (large) 76.dp else 58.dp),
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = background, contentColor = foreground)) {
        Mark(icon, size = if (large) 26 else 22)
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = if (large) 22.sp else 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Choices(
    options: List<String>, selected: Int, enabled: Boolean = true,
    columns: Int = options.size, select: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(colors.surfaceVariant)
        .padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        options.indices.chunked(columns).forEach { indexes ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                indexes.forEach { index ->
                    val on = selected == index
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .background(if (on) colors.surface else Color.Transparent)
                        .semantics { this.selected = on }
                        .clickable(enabled, role = Role.RadioButton) { select(index) }
                        .heightIn(min = 43.dp).padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center) {
                        Text(options[index], fontSize = 14.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            color = if (on) colors.primary else colors.secondary)
                    }
                }
                repeat(columns - indexes.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun PageHeader(title: String, icon: Symbol, back: (() -> Unit)? = null, end: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) {
            IconButton(back, Modifier.semantics { contentDescription = "返回" }) { Mark(Symbol.BACK) }
        } else {
            Mark(icon, colors.primary, 23)
            Spacer(Modifier.width(9.dp))
        }
        Text(title, Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold)
        end()
    }
}
