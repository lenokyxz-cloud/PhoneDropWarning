package app.phonedropwarning

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.sin

enum class Tone { ECHO, DOUBLE, WHISTLE }

data class AlertProfile(val outdoor: Boolean = false, val strength: Int = 100, val rampSeconds: Int = 0) {
    init {
        require(strength in 10..100)
        require(rampSeconds == 0 || rampSeconds == 3 || rampSeconds == 5)
    }
    val usage get() = if (outdoor) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA
    val gain get() = strength / 100f
}

/** Main-thread player shared by the preview and alarm implementations. */
class AlertSound(context: Context) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val keys = AlarmVolumeKeys(context.applicationContext, handler)
    private var track: AudioTrack? = null
    private var focus: AudioFocusRequest? = null
    internal var onInterrupted: (() -> Unit)? = null

    fun play(tone: Tone, loop: Boolean, profile: AlertProfile, onVolume: (() -> Unit)? = null): Boolean {
        stop()
        val manager = audio ?: return false
        try {
            val signal = alertSignal(tone, loop, profile)
            val samples = signal.samples
            val attributes = AudioAttributes.Builder()
                .setUsage(profile.usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val output = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.size * Short.SIZE_BYTES)
                .build()
            track = output
            check(output.write(samples, 0, samples.size) == samples.size)
            check(output.setVolume(profile.gain) == AudioTrack.SUCCESS)
            if (loop) check(output.setLoopPoints(signal.loopStart, samples.size, -1) == AudioTrack.SUCCESS)
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener({ change ->
                    // A queued callback for an old preview must never affect a new alarm.
                    if (track === output) handleFocus(output, change, loop, profile.gain, onVolume)
                }, handler)
                .build()
            focus = request
            check(manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            output.play()
            if (loop && onVolume != null) keys.start(onVolume)
            if (!loop) handler.postDelayed({ if (track === output) stop() }, DURATION_MS + 100L)
            return true
        } catch (_: RuntimeException) {
            stop()
            return false
        }
    }

    private fun handleFocus(output: AudioTrack, change: Int, loop: Boolean, gain: Float, onVolume: (() -> Unit)?) {
        try {
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    output.setVolume(gain)
                    if (output.playState == AudioTrack.PLAYSTATE_PAUSED) output.play()
                    if (loop && onVolume != null) keys.start(onVolume)
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> output.setVolume(gain * 0.25f)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (loop) {
                    keys.stop()
                    output.pause()
                } else stop()
                AudioManager.AUDIOFOCUS_LOSS -> interrupt()
            }
        } catch (_: IllegalStateException) {
            interrupt()
        }
    }

    private fun interrupt() {
        stop()
        onInterrupted?.invoke()
    }

    fun stop() {
        keys.stop()
        handler.removeCallbacksAndMessages(null)
        val output = track
        val request = focus
        track = null
        focus = null
        if (output != null) {
            runCatching { output.pause() }
            runCatching { output.release() }
        }
        if (request != null) runCatching { audio?.abandonAudioFocusRequest(request) }
    }
}

private const val SAMPLE_RATE = 24_000
private const val DURATION_MS = 1_600

internal class AlertSignal(val samples: ShortArray, val loopStart: Int)

// The one-off ramp precedes a full, endlessly repeating phrase. A preview plays
// just that final phrase so the selected maximum can be checked without waiting.
internal fun alertSignal(tone: Tone, loop: Boolean, profile: AlertProfile): AlertSignal {
    val phrase = synthesize(tone)
    if (!loop || profile.rampSeconds == 0) return AlertSignal(phrase, 0)
    val rampFrames = profile.rampSeconds * SAMPLE_RATE
    val start = ((rampFrames + phrase.size - 1) / phrase.size) * phrase.size
    val samples = ShortArray(start + phrase.size) { frame ->
        val raw = phrase[frame % phrase.size]
        if (frame >= rampFrames) raw else (raw * (.4f + .6f * frame / rampFrames)).toInt().toShort()
    }
    return AlertSignal(samples, start)
}

// Generate one complete phrase including a silent gap. Hardware loops this buffer
// without repeated main-thread timers, file reads, or changes to system volume.
private fun synthesize(tone: Tone): ShortArray {
    val pcm = ShortArray(SAMPLE_RATE * DURATION_MS / 1000)
    fun note(atMs: Int, lengthMs: Int, hz: Int, endHz: Int = hz, gain: Double = 1.0) {
        val offset = atMs * SAMPLE_RATE / 1000
        val size = lengthMs * SAMPLE_RATE / 1000
        var phase = 0.0
        for (i in 0 until size) {
            val progress = i.toDouble() / size
            phase += 2 * PI * (hz + (endHz - hz) * progress) / SAMPLE_RATE
            // Gentle attack and release avoid clicks at note boundaries.
            val envelope = minOf(1.0, i / 240.0, (size - 1 - i) / 960.0)
            val wave = sin(phase) + 0.18 * sin(2 * phase)
            pcm[offset + i] = (wave * envelope * gain * 22_000).toInt().toShort()
        }
    }
    when (tone) {
        Tone.ECHO -> {
            note(0, 190, 880)
            note(200, 300, 1320)
            note(560, 300, 1320, gain = 0.65)
            note(920, 300, 1320, gain = 0.4)
        }
        Tone.DOUBLE -> {
            note(0, 180, 1150)
            note(240, 180, 1150)
            note(680, 180, 1540)
            note(920, 180, 1540)
        }
        Tone.WHISTLE -> {
            note(0, 530, 980, 2150)
            note(600, 610, 2150, 1150)
        }
    }
    return pcm
}
