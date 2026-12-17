package app.phonedropwarning

import android.content.Context
import androidx.core.content.edit
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** Only user-controlled preferences. Never store volume readings or session state. */
class Options(context: Context) {
    private val prefs = context.getSharedPreferences("controls", Context.MODE_PRIVATE)
    private var savedTone by mutableStateOf(Tone.entries.firstOrNull {
        it.name == prefs.getString("tone", null)
    } ?: Tone.ECHO)
    private var savedLevel by mutableStateOf(Sensitivity.entries.firstOrNull {
        it.name == prefs.getString("level", null)
    } ?: Sensitivity.BALANCED)
    private var scene by mutableIntStateOf(prefs.getInt("style", 0).coerceIn(0, 3))
    private var tint by mutableFloatStateOf(prefs.getFloat("hue", 184f).coerceIn(0f, 359f))
    private var brightness by mutableFloatStateOf(prefs.getFloat("light", .89f).coerceIn(.18f, 1f))

    var tone: Tone
        get() = savedTone
        set(value) {
            savedTone = value
            prefs.edit { putString("tone", value.name) }
        }
    var level: Sensitivity
        get() = savedLevel
        set(value) {
            savedLevel = value
            prefs.edit { putString("level", value.name) }
        }
    var style: Int
        get() = scene
        set(value) {
            scene = value.coerceIn(0, 3)
            prefs.edit { putInt("style", scene) }
        }
    var hue: Float
        get() = tint
        set(value) {
            tint = value.coerceIn(0f, 359f)
            prefs.edit { putFloat("hue", tint) }
        }
    var light: Float
        get() = brightness
        set(value) {
            brightness = value.coerceIn(.18f, 1f)
            prefs.edit { putFloat("light", brightness) }
        }
    val plainColor get() = Color.hsv(hue, .23f, light)
    val darkSky get() = style == 2 || (style == 3 && plainColor.luminance() < .32f)

    var outdoor by mutableStateOf(prefs.getBoolean("outdoorConfirmed", false))
        private set
    private var normalLevel by mutableIntStateOf(prefs.getInt("mediaGain", 100).coerceIn(10, 100))
    var outdoorLevel by mutableIntStateOf(prefs.getInt("alarmGain", 80).coerceIn(10, 100))
        private set
    private var fade by mutableIntStateOf(prefs.getInt("ramp", 0).takeIf { it == 3 || it == 5 } ?: 0)
    val sound get() = AlertProfile(outdoor, if (outdoor) outdoorLevel else normalLevel, fade)

    fun confirmOutdoor(percent: Int) {
        outdoorLevel = percent.coerceIn(10, 100)
        outdoor = true
        prefs.edit {
            putInt("alarmGain", outdoorLevel)
            putBoolean("outdoorConfirmed", true)
        }
    }

    fun useMedia() {
        outdoor = false
        prefs.edit { putBoolean("outdoorConfirmed", false) }
    }

    fun setStrength(percent: Int) {
        if (outdoor) {
            outdoorLevel = percent.coerceIn(10, 100)
            prefs.edit { putInt("alarmGain", outdoorLevel) }
        } else {
            normalLevel = percent.coerceIn(10, 100)
            prefs.edit { putInt("mediaGain", normalLevel) }
        }
    }

    fun setRamp(seconds: Int) {
        require(seconds == 0 || seconds == 3 || seconds == 5)
        fade = seconds
        prefs.edit { putInt("ramp", fade) }
    }

    fun reset() {
        prefs.edit { clear() }
        savedTone = Tone.ECHO
        savedLevel = Sensitivity.BALANCED
        scene = 0
        tint = 184f
        brightness = .89f
        outdoor = false
        normalLevel = 100
        outdoorLevel = 80
        fade = 0
    }
}
