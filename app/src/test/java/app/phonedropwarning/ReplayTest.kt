package app.phonedropwarning

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplayTest {
    @get:Rule val temporary = TemporaryFolder()

    // Keep the first sensor's fractional-millisecond offset from the recording start.
    private fun at(ms: Int) = 372_019L + ms * 1_000_000L

    private fun acceleration(ms: Int, g: Double) =
        MotionSample(false, at(ms), 0f, 0f, (-g * GRAVITY).toFloat())

    private fun softDrop(lowSamples: Int, startMs: Int = 0, spin: Boolean = false) = buildList {
        repeat(lowSamples + 12) { i ->
            val ms = startMs + i * 10
            add(acceleration(ms, if (i in 2 until 2 + lowSamples) 0.1 else 1.03))
            if (spin && i == 6) add(MotionSample(true, at(ms + 5), 2f, -2f, 0f))
        }
    }

    private fun checkReplay(
        samples: List<MotionSample>,
        conservative: Long?,
        balanced: Long?,
        sensitive: Long?,
    ) {
        val id = RecordStore(temporary.root).save(samples)
        val restored = RecordStore(temporary.root).read(id)
        val expected = mapOf(
            Sensitivity.CONSERVATIVE to conservative,
            Sensitivity.BALANCED to balanced,
            Sensitivity.SENSITIVE to sensitive,
        )
        for ((level, time) in expected) {
            assertEquals("original: $level", time, firstDetection(samples, level))
            assertEquals("restored: $level", time, firstDetection(restored, level))
        }
    }

    @Test fun softLandingWithoutGyroscopePreservesFirstMatchingTimeForEachLevel() {
        // The short first fall qualifies for two levels. The later fall qualifies for all.
        val samples = softDrop(14) + softDrop(18, startMs = 400)
        checkReplay(samples, conservative = at(650), balanced = at(210), sensitive = at(210))
    }

    @Test fun rotationDuringShortFallOnlyChangesTheBorderlineDecision() {
        checkReplay(softDrop(11), conservative = null, balanced = null, sensitive = at(180))
        checkReplay(softDrop(11, spin = true), conservative = null, balanced = at(180), sensitive = at(180))
    }

    @Test fun motionAndRotationWithoutFreeFallRemainNegative() {
        val samples = buildList {
            repeat(40) { i ->
                add(acceleration(i * 10, if (i % 2 == 0) 0.75 else 1.25))
                add(MotionSample(true, at(i * 10 + 4), 5f, 1f, 0f))
            }
        }
        checkReplay(samples, conservative = null, balanced = null, sensitive = null)
    }
}
