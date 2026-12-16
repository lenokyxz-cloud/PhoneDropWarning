package app.phonedropwarning

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

@Composable
fun Landscape(style: Int, modifier: Modifier = Modifier, plainColor: Color = Color(0xFFB9E1E3)) {
    val palette = remember(style) { AlpinePalette(style) }
    Canvas(modifier.fillMaxSize()) {
        if (style == 3) {
            drawRect(plainColor)
            return@Canvas
        }
        if (size.isEmpty()) return@Canvas

        // Keep the trail and the hiker above a possible overlapping bottom sheet.
        val sx = size.width / 340f
        val sy = size.height / 310f
        val unit = minOf(sx, sy)
        clipRect {
            scale(sx, sy, Offset.Zero) {
                drawRect(palette.sky, size = Size(340f, 330f))
                if (style == 2) drawStars()
                val sun = Offset(261f, 112f)
                scale(unit / sx, unit / sy, sun) {
                    drawCircle(palette.sun, 36f, sun)
                }
                drawPath(Alpine.clouds, Color.White, alpha = if (style == 2) .12f else .45f)
                for (layer in Alpine.layers) drawPath(layer.path, layer.color(style))
                drawPath(Alpine.ice, palette.ice)
                for (layer in Alpine.valley) drawPath(layer.path, layer.color(style))
                drawPath(Alpine.leftTrack, palette.tracks, style = Alpine.leftStep)
                drawPath(Alpine.rightTrack, palette.tracks, style = Alpine.rightStep)
                // Anchor at the boots. Only the landscape stretches with the screen.
                translate(191f, 269f) {
                    scale(unit / sx, unit / sy, Offset.Zero) {
                        translate(0f, -24f) { hiker() }
                    }
                }
            }
        }
    }
}

private class AlpinePalette(style: Int) {
    val sky = Brush.linearGradient(
        0f to shade(style, 0xA4D6DE, 0xEFADA0, 0x0C193E),
        .55f to shade(style, 0xE0F1ED, 0xFFE5BA, 0x345783),
        1f to shade(style, 0xFFF6DF, 0xFFF5D3, 0x92B8D0),
        start = Offset.Zero, end = Offset(51f, 330f),
    )
    val sun = shade(style, 0xFFF5C9, 0xFFF8D3, 0xE1F6FF)
    val ice = Brush.linearGradient(
        listOf(shade(style, 0xFFFDF0, 0xFFFBDB, 0xE3FFFF), shade(style, 0xCBE7EB, 0xF5C4B6, 0x789BC7)),
        Offset(28f, 111f), Offset(206f, 210f),
    )
    val tracks = shade(style, 0x779EAC, 0xAE7883, 0x5B76A2)
}

private fun shade(style: Int, day: Int, sunset: Int, night: Int): Color {
    val rgb = when (style) {
        1 -> sunset
        2 -> night
        else -> day
    }
    return Color(rgb or 0xFF000000.toInt())
}

private fun vector(data: String) = PathParser().parsePathString(data).toPath()

private class Layer(val path: Path, val day: Int, val sunset: Int, val night: Int) {
    constructor(day: Int, sunset: Int, night: Int, data: String) : this(vector(data), day, sunset, night)
    fun color(style: Int) = shade(style, day, sunset, night)
}

// Parse the artwork and build each stand of trees once, including when the theme changes.
private object Alpine {
    val clouds = vector("M-5 160q45 -5 74 -2l47 3 -121 2Z M211 128l62 -6 22 2 56 -5v4l-91 6Z M271 89l84 -8v4Z")
    val layers = listOf(
        Layer(0x88B9C4, 0xCC8D93, 0x456490,
            "M0 189L34 165 46 169 68 159 92 175 101 170 115 178 135 164 150 166 180 136 188 138 202 124 225 150 233 144 238 149 261 137 283 150 314 124 340 130V278H0Z"),
        Layer(0xF5FAFA, 0xFFF2DA, 0xB9D0F6,
            "M0 189L34 165 46 169 68 159 92 175 69 165 72 170 60 166 47 179 40 174 28 178 33 171Z " +
                "M144 171L180 136 188 138 202 124 225 150 203 132 206 145 198 141 191 150 192 143 177 153 180 146 150 172Z " +
                "M276 157L314 124 340 130 313 131 307 141 303 138Z"),
        Layer(0x437F94, 0x925C74, 0x233D6C,
            "M0 209L35 191 64 185 90 163 96 167 104 164 122 183 132 179 146 171 153 170 163 159 180 165 192 154 209 148 226 130 233 126 244 111 255 129 261 132 269 145 283 158 300 160 314 151 340 162V264H0Z"),
    )
    val ice = vector(
        "M28 201L90 163 96 167 104 164 122 183 103 171 95 173 88 168 84 178 76 176 63 188Z " +
            "M89 210L146 171 153 170 163 159 180 165 192 154 209 148 226 130 233 126 244 111 238 135 226 154 230 139 215 166 217 155 176 191 187 171 169 180 154 177 127 198 138 183Z " +
            "M244 111L255 129 261 132 269 145 283 158 265 150 260 139 254 139 252 132 247 133Z"
    )

    private val pine = intArrayOf(
        0,-46, -2,-37, -1,-38, -4,-31, -2,-32, -6,-24, -3,-25, -8,-17, -4,-18, -10,-8, -6,-10, -11,-3,
        -1,-5, -1,0, 1,0, 1,-5, 11,-3, 6,-10, 10,-8, 4,-18, 8,-17, 3,-25, 6,-24, 2,-32, 4,-31, 1,-38, 2,-37,
    )
    private var seed = 1024L
    private fun next(): Float {
        seed = seed * 16807 % 2147483647
        return seed / 2147483647f
    }

    private fun forest(start: Int, end: Int, count: Int, height: Int, ground: (Float) -> Float) = Path().apply {
        repeat(count) { index ->
            val x = start + (end - start) * (index + next() * .4f) / count
            val y = ground(x) + next() * 4
            val scale = height * (.25f + next() * .9f) / 46
            moveTo(x, y - 46 * scale)
            for (i in 2 until pine.size step 2) lineTo(x + pine[i] * scale, y + pine[i + 1] * scale)
            close()
        }
    }

    val valley = listOf(
        Layer(0x70A7B6, 0xBB7981, 0x496B9B,
            "M231 170L247 124 249 143 241 173 242 153Z M255 150L256 171 267 183Z M229 146L206 176 171 207 197 175 187 193Z M115 203L165 166 143 192 164 184 150 199Z M66 189L91 172 88 182Z"),
        Layer(0x2D6479, 0x714B65, 0x192F56,
            "M246 144L243 178 230 200 258 180Z M265 161L271 178 319 199 279 180Z M210 173L174 210 201 195Z M0 211L75 182 84 203 133 210 177 235H0Z"),
        Layer(0xACCFD6, 0xEAB0A3, 0x6683B2,
            "M0 199L39 183 58 194 80 191 103 202 132 205 158 217 188 199 201 202 238 186 277 194 304 184 340 179V290H0Z"),
        Layer(0xE6F2EF, 0xFFE2C5, 0x9DBBE4, "M83 195L145 199 175 193 201 195 239 179 220 195 277 194 192 210 177 228H91Z"),
        Layer(0x357383, 0x714762, 0x203B64, "M-4 186L68 200 135 219 202 235 248 215 299 192 340 171V254H0Z"),
        Layer(forest(0, 135, 36, 22) { 194 + .28f * it }, 0x357383, 0x714762, 0x203B64),
        Layer(forest(216, 350, 44, 24) { 234 - (it - 216) * .43f }, 0x357383, 0x714762, 0x203B64),
        Layer(0xC7E4EA, 0xEFBEBA, 0x84A1CE, "M-1 211Q84 217 145 239T340 204V330H0Z"),
        Layer(0xF7FCF8, 0xFFF4DB, 0xB7D7F0, "M0 245Q126 260 178 234T340 219L340 330H0Z"),
        Layer(0xC5E1E8, 0xEAB9B5, 0x779AC4, "M60 272Q198 236 280 238T340 225V330H0Z"),
        Layer(0xF7FBF6, 0xFFF1DA, 0xC0DFEF, "M20 330Q85 244 238 249T340 233V330Z"),
        Layer(0x86B8C8, 0xCA9392, 0x6888B1, "M186 269L300 259 311 263 199 271Z"),
        Layer(forest(-10, 113, 25, 41) { 218 + .42f * it }, 0x20566A, 0x503955, 0x102B50),
        Layer(forest(241, 355, 26, 48) { 250 - (it - 241) * .25f }, 0x1D596A, 0x553856, 0x133056),
        Layer(forest(-12, 90, 14, 83) { 257 + .42f * it }, 0x113F50, 0x342C47, 0x081A37),
        Layer(forest(280, 358, 12, 79) { 286 - (it - 280) * .16f }, 0x113F50, 0x342C47, 0x081A37),
        Layer(0x164D5C, 0x402F4E, 0x0E2342, "M-1 237Q52 257 90 292T186 330H0Z M340 246L250 304 185 330H340Z"),
        Layer(0xFBFCF7, 0xFFF6E6, 0xD1E6F5, "M-1 274Q100 284 164 302Q269 263 343 268V330H0Z"),
    )
    val leftTrack = vector("M131 309Q172 290 190 269")
    val rightTrack = vector("M146 309Q176 290 193 270")
    private fun step(phase: Float) = Stroke(width = 2.8f, cap = StrokeCap.Round,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 9f), phase))
    val leftStep = step(0f)
    val rightStep = step(6f)
    val legs = vector("M-2 11L-4 18 -3 23 M2 11L4 18 7 22")
    val poles = vector("M-8 8L-11 24 M9 7L11 22")
    val cap = vector("M-4 -5Q-5 -11 0 -11T4 -5Z")
    val coat = vector("M-5 -1Q0 -6 5 -1L10 8 7 10 4 6 5 13H-5L-4 6 -7 10 -10 8Z")
}

private fun DrawScope.hiker() {
    drawOval(Color(0xFF6395A8), Offset(-9f, 22.3f), Size(18f, 3.4f))
    drawPath(Alpine.legs, Color(0xFF143644), style = Stroke(2.9f, cap = StrokeCap.Round))
    drawPath(Alpine.poles, Color(0xFF143644), style = Stroke(1.2f, cap = StrokeCap.Round))
    drawCircle(Color(0xFF182F35), 4f, Offset(0f, -5f))
    drawPath(Alpine.cap, Color(0xFFED5821))
    drawPath(Alpine.coat, Color(0xFFFF6027))
    drawRoundRect(Color(0xFF893F28), Offset(-3.8f, 0f), Size(7.6f, 10f), CornerRadius(2f))
    drawLine(Color(0xFFFF9F4D), Offset(-3f, 6f), Offset(3f, 6f), 2f)
}

private fun DrawScope.drawStars() {
    repeat(60) { i ->
        val x = (i * 127 + 43) % 340
        val y = (i * i * 7 + 23) % 150
        if (x > 145 || y < 45) {
            drawCircle(Color.White, if (i % 5 == 0) 1f else .55f, Offset(x.toFloat(), y.toFloat()), alpha = .7f)
        }
    }
}
