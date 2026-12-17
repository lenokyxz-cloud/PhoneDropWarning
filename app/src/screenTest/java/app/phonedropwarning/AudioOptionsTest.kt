package app.phonedropwarning

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioOptionsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun checkDefaults(options: Options) {
        assertEquals(Tone.ECHO, options.tone)
        assertEquals(Sensitivity.BALANCED, options.level)
        assertEquals(0, options.style)
        assertEquals(184f, options.hue, 0f)
        assertEquals(.89f, options.light, 0f)
        assertFalse(options.outdoor)
        assertEquals(80, options.outdoorLevel)
        assertEquals(AlertProfile(), options.sound)
        assertEquals(AudioAttributes.USAGE_MEDIA, options.sound.usage)
    }

    @Test fun settingsReloadFromPreferencesAndResetClearsBothMemoryAndStorage() {
        val original = Options(app)
        checkDefaults(original)
        original.tone = Tone.WHISTLE
        original.level = Sensitivity.SENSITIVE
        original.style = 3
        original.hue = 48f
        original.light = .42f
        original.setStrength(37)
        original.confirmOutdoor(76)
        original.setRamp(5)

        // A fresh Options instance reconstructs state without using the old Compose state.
        val restored = Options(app)
        assertEquals(Tone.WHISTLE, restored.tone)
        assertEquals(Sensitivity.SENSITIVE, restored.level)
        assertEquals(3, restored.style)
        assertEquals(48f, restored.hue, 0f)
        assertEquals(.42f, restored.light, 0f)
        assertEquals(AlertProfile(true, 76, 5), restored.sound)
        restored.reset()
        checkDefaults(restored)
        checkDefaults(Options(app))
        assertTrue(app.getSharedPreferences("controls", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test fun outdoorConfirmationSwitchesStreamWithoutOverwritingMediaStrength() {
        val media = Options(app)
        media.setStrength(32)
        media.setRamp(3)
        assertEquals(AudioAttributes.USAGE_MEDIA, media.sound.usage)
        assertEquals(.32f, media.sound.gain, 1e-6f)

        media.confirmOutdoor(75)
        assertEquals(AudioAttributes.USAGE_ALARM, media.sound.usage)
        assertEquals(.75f, media.sound.gain, 1e-6f)
        media.setStrength(68)
        val alarm = Options(app)
        assertEquals(AlertProfile(true, 68, 3), alarm.sound)
        alarm.useMedia()
        assertEquals(AlertProfile(false, 32, 3), alarm.sound)
        alarm.setStrength(54)
        val restored = Options(app)
        assertEquals(AlertProfile(false, 54, 3), restored.sound)
        assertEquals(68, restored.outdoorLevel)
        restored.confirmOutdoor(restored.outdoorLevel)
        assertEquals(AlertProfile(true, 68, 3), restored.sound)
    }

    @Test fun strengthIsBoundedAndOnlySupportedRampLengthsAreAccepted() {
        val options = Options(app)
        options.setStrength(-1)
        assertEquals(10, options.sound.strength)
        options.confirmOutdoor(110)
        assertEquals(100, options.sound.strength)
        options.setStrength(0)
        assertEquals(10, Options(app).outdoorLevel)
        assertThrows(IllegalArgumentException::class.java) { options.setRamp(4) }
        assertThrows(IllegalArgumentException::class.java) { AlertProfile(strength = 101) }
        assertThrows(IllegalArgumentException::class.java) { AlertProfile(rampSeconds = 2) }
    }

    @Test fun rampRunsOnlyOnceAndEveryRepeatedPhraseMatchesTheFullStrengthPreview() {
        for (tone in Tone.entries) {
            val plain = alertSignal(tone, loop = true, profile = AlertProfile())
            assertEquals(0, plain.loopStart)
            val phrase = plain.samples
            val loud = phrase.indices.first { abs(phrase[it].toInt()) > 10_000 }
            for (seconds in listOf(0, 3, 5)) {
                val profile = AlertProfile(outdoor = true, strength = 61, rampSeconds = seconds)
                val preview = alertSignal(tone, loop = false, profile = profile)
                val alarm = alertSignal(tone, loop = true, profile = profile)
                assertEquals(0, preview.loopStart)
                assertArrayEquals(phrase, preview.samples)
                val rampFrames = seconds * 24_000
                assertTrue(alarm.loopStart in rampFrames until rampFrames + phrase.size)
                assertEquals(0, alarm.loopStart % phrase.size)
                assertArrayEquals(
                    preview.samples,
                    alarm.samples.copyOfRange(alarm.loopStart, alarm.samples.size),
                )
                if (seconds > 0) {
                    val initial = abs(alarm.samples[loud].toInt())
                    val later = abs(alarm.samples[loud + phrase.size].toInt())
                    val full = abs(phrase[loud].toInt())
                    assertTrue(initial > 0 && initial < later && later < full)
                }
            }
        }
    }

    // Robolectric 4.16 implements native byte writes but not the PCM short[] overload.
    // Supply only that native acknowledgement. Keep the real AudioTrack state transitions.
    @Implements(AudioTrack::class)
    class PcmTrack : ShadowAudioTrack() {
        @Implementation
        @Suppress("UNUSED_PARAMETER", "FunctionName")
        protected fun native_write_short(
            samples: ShortArray, offset: Int, count: Int, format: Int, blocking: Boolean,
        ): Int {
            check(offset >= 0 && count > 0 && offset + count <= samples.size)
            return count
        }
    }

    @Test
    @Config(shadows = [PcmTrack::class])
    fun previewAndLoopRespectBothSystemStreamVolumes() {
        val audio = requireNotNull(app.getSystemService(AudioManager::class.java))
        val streams = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM)
        // Seed only the sandbox's simulated mixer, away from its maximum volume.
        shadowOf(audio).setStreamVolume(2)
        val before = streams.map(audio::getStreamVolume)
        val player = AlertSound(app)
        for (profile in listOf(AlertProfile(false, 36, 0), AlertProfile(true, 85, 3))) {
            for (repeat in listOf(false, true)) {
                try {
                    assertTrue(player.play(Tone.DOUBLE, repeat, profile))
                    val request = shadowOf(audio).lastAudioFocusRequest.audioFocusRequest
                    assertEquals(profile.usage, request.audioAttributes.usage)
                    assertEquals(before, streams.map(audio::getStreamVolume))
                } finally {
                    player.stop()
                }
                assertEquals(before, streams.map(audio::getStreamVolume))
            }
        }
    }
}
