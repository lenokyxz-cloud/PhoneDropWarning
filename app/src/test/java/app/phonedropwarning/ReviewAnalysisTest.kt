package app.phonedropwarning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewAnalysisTest {
    private fun at(ms: Int) = 372_019L + ms * 1_000_000L
    private fun accel(ms: Int, g: Double = 1.0) =
        MotionSample(false, at(ms), 0f, (-g * GRAVITY).toFloat(), 0f)

    private fun spin(ms: Int) = MotionSample(true, at(ms), 3f, 4f, 0f)
    private fun drop(start: Int, lows: Int) = List(lows + 12) {
        accel(start + it * 10, if (it < lows) 0.1 else 1.0)
    }

    @Test fun appliedIntervalIsInclusiveAndPreservesOffsetsAndSensitivityOrder() {
        val samples = drop(10, 18) + drop(700, 14) + drop(1200, 18)
        val all = analyzeTrial(samples, 0, at(1600))
        assertEquals(Sensitivity.entries.map { firstDetection(samples, it) }, all.hits)
        val selected = analyzeTrial(samples, at(700), at(890))
        assertTrue(selected.usable)
        assertEquals(listOf(null, at(890), at(890)), selected.hits)
        assertEquals(at(890), selected.hits[Sensitivity.BALANCED.ordinal])
        assertTrue(analyzeTrial(samples, at(700), at(890) - 1).hits.all { it == null })
        assertTrue(analyzeTrial(samples, at(840), at(990)).hits.all { it == null })
    }

    @Test fun timeFilterRespectsOriginalDeliveryOrderOfTheTwoStreams() {
        val samples = drop(500, 11).toMutableList()
        samples.add(4, spin(900)) // newer gyro timestamp delivered before remaining accelerometer events
        val selected = analyzeTrial(samples, at(500), at(700))
        assertEquals(listOf(null, null, at(660)), selected.hits)
        assertNull(selected.peakRadPerSec)
        samples[4] = spin(535)
        assertEquals(listOf(null, at(660), at(660)), analyzeTrial(samples, at(500), at(700)).hits)
    }

    @Test fun stillPhoneCanBeEvaluatedButSparseDataCannot() {
        val still = List(13) { accel(10 * it) }
        val result = analyzeTrial(still, 0, at(120))
        assertTrue(result.usable)
        assertEquals(listOf(null, null, null), result.hits)
        assertNull(result.rotationHz)
        assertEquals(100.0, result.accelerationHz!!, 1e-8)
        assertEquals(0L, result.longestLowNs)
        assertFalse(analyzeTrial(still, 0, at(119)).usable)
        val split = List(20) { accel(10 * it + if (it < 10) 0 else 100) }
        assertFalse(analyzeTrial(split, 0, at(300)).usable)
    }

    @Test fun emptyReversedSinglePointAndGyroOnlyHaveNoUsableAcceleration() {
        val cases = listOf(
            analyzeTrial(emptyList(), 0, at(300)),
            analyzeTrial(drop(0, 18), at(300), at(100)),
            analyzeTrial(listOf(accel(40)), 0, at(300)),
            analyzeTrial(List(20) { spin(it * 10) }, 0, at(300)),
        )
        for (result in cases) {
            assertFalse(result.usable)
            assertEquals(listOf(null, null, null), result.hits)
            assertNull(result.accelerationHz)
        }
        assertNull(cases.first().minimumG)
        assertNull(cases.first().peakG)
    }

    @Test fun metricsUseOnlySelectedSamplesAndEachStreamsOwnDuration() {
        val samples = listOf(
            accel(0, 6.0), accel(20, .6), spin(23), accel(30, .2), accel(40, .6),
            spin(43), accel(60, .1), accel(70, 2.0), accel(80, .0),
        )
        val selection = analyzeTrial(samples, at(20), at(70))
        assertEquals(80.0, selection.accelerationHz!!, 1e-8)
        assertEquals(50.0, selection.rotationHz!!, 1e-8)
        assertEquals(.1, selection.minimumG!!, 1e-6)
        assertEquals(2.0, selection.peakG!!, 1e-6)
        assertEquals(5.0, selection.peakRadPerSec!!, 1e-8)
        // 0.6 g cannot start a run but does continue one. Both intervals use
        // the higher endpoint, giving (10 + 20) * (1 - 0.6) equivalent ms.
        assertEquals(30_000_000L, selection.longestLowNs)
        assertEquals(12.0, selection.maxDeficitMs, 1e-5)
    }

    @Test fun aGapSplitsLowGravityAndSeparateRunsAreNeverAdded() {
        val samples = listOf(
            accel(0, 0.0), accel(40, 0.0), accel(81, .5), accel(111, .5),
            accel(141, .5), accel(151), accel(161, 0.0), accel(181, 0.0),
        )
        val result = analyzeTrial(samples, 0, at(181))
        assertEquals(1, result.gaps)
        assertEquals(60_000_000L, result.longestLowNs)
        assertEquals(40.0, result.maxDeficitMs, 1e-8)
        assertTrue(result.hits.all { it == null })
    }
}
