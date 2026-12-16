package app.phonedropwarning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectorTest {
    private class Trace(level: Sensitivity = Sensitivity.BALANCED) {
        val detector = DropDetector(level)
        var ms = 0L
        val alarms = mutableListOf<Long>()

        fun point(g: Double, stepMs: Long = 10) {
            if (detector.acceleration(ms * 1_000_000L, g)) alarms.add(ms)
            ms += stepMs
        }

        fun runOf(count: Int, g: Double) = repeat(count) { point(g) }
    }

    @Test fun shortSoftLandingWithoutRotationNeedsRestoredSupport() {
        val trace = Trace()
        trace.runOf(14, 0.05) // approximately a 10 cm release at 100 Hz
        trace.runOf(5, 1.04)
        assertTrue(trace.alarms.isEmpty())
        trace.point(1.03)
        assertEquals(listOf(190L), trace.alarms)
    }

    @Test fun longFallAllowsReboundButCannotRingTwiceBeforeReset() {
        val trace = Trace(Sensitivity.CONSERVATIVE)
        trace.runOf(64, 0.12)
        trace.point(4.2)
        trace.runOf(3, 0.2) // rebound
        assertTrue(trace.alarms.isEmpty())
        trace.runOf(20, 1.0)
        trace.runOf(25, 0.05)
        trace.runOf(20, 1.0)
        assertEquals(listOf(730L), trace.alarms)
        trace.detector.reset()
        trace.runOf(25, 0.05)
        trace.runOf(20, 1.0)
        assertEquals(2, trace.alarms.size)
    }

    @Test fun aPartialSlideCanQualifyOnlyOnSensitive() {
        val outcomes = Sensitivity.values().map { sensitivity ->
            val trace = Trace(sensitivity)
            trace.runOf(15, 0.48)
            trace.runOf(30, 1.0)
            trace.alarms.size
        }
        assertEquals(listOf(0, 0, 1), outcomes)
    }

    @Test fun assistedBorderlineFallUsesOnlyRotationFromThisFall() {
        fun replay(spinMs: Long?, landingG: Double = 1.0): Int {
            val trace = Trace()
            if (spinMs == 0L) trace.detector.rotation(0, 6.0)
            trace.runOf(2, 1.0)
            trace.runOf(5, 0.1)
            if (spinMs != null && spinMs > 0) trace.detector.rotation(spinMs * 1_000_000L, 6.0)
            trace.runOf(6, 0.1)
            trace.point(landingG)
            trace.runOf(24, 1.0)
            return trace.alarms.size
        }
        assertEquals(0, replay(null))
        assertEquals(0, replay(0))
        assertEquals(1, replay(65))
        assertEquals(1, replay(null, 2.5))
    }

    @Test fun irregularSamplingAndMissingIndividualPointsUseElapsedTime() {
        val trace = Trace()
        for (step in listOf(8L, 14L, 30L, 9L, 20L, 15L, 22L, 12L)) {
            trace.point(0.04, step)
        }
        trace.runOf(10, 1.0)
        assertEquals(listOf(180L), trace.alarms)
    }

    @Test fun highSampleCountCannotTurnAShortJoltIntoAFall() {
        val trace = Trace(Sensitivity.SENSITIVE)
        repeat(40) { trace.point(0.0, 1) }
        trace.point(4.0)
        trace.runOf(30, 1.0)
        assertTrue(trace.alarms.isEmpty())
    }

    @Test fun ordinaryMotionRotationAndRepeatedDipsAreInsufficient() {
        val trace = Trace(Sensitivity.SENSITIVE)
        repeat(20) {
            trace.runOf(8, 0.72)
            trace.runOf(3, 0.25)
            trace.detector.rotation(trace.ms * 1_000_000L, 12.0)
            trace.point(2.4)
            trace.runOf(10, 1.08)
        }
        assertTrue(trace.alarms.isEmpty())
    }

    @Test fun settledWeakCandidateCannotTakeCreditForAnotherImpact() {
        val trace = Trace()
        trace.runOf(11, 0.1)
        trace.runOf(8, 1.0)
        trace.point(3.0)
        trace.runOf(6, 1.0)
        assertTrue(trace.alarms.isEmpty())
        trace.runOf(14, 0.05)
        trace.runOf(8, 1.0)
        assertEquals(listOf(450L), trace.alarms)
    }

    @Test fun gapsInvalidateBothFlightAndLandingReview() {
        for (beforeGap in listOf(0, 2)) {
            val trace = Trace()
            trace.runOf(17, 0.01)
            trace.runOf(beforeGap, 1.0)
            trace.ms += 200
            trace.runOf(30, 1.0)
            assertTrue(trace.alarms.isEmpty())
        }
        val trace = Trace()
        trace.runOf(7, 0.01)
        trace.ms += 100
        trace.runOf(7, 0.01)
        trace.runOf(30, 1.0)
        assertTrue(trace.alarms.isEmpty())
    }

    @Test fun missingOrInvalidValuesCannotCompleteAFall() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, -0.2)) {
            val trace = Trace()
            trace.runOf(20, 0.02)
            trace.point(bad)
            trace.runOf(20, 1.0)
            assertTrue(trace.alarms.isEmpty())
        }
        val trace = Trace()
        trace.runOf(150, 0.0) // implausibly long zero output
        trace.runOf(30, 1.0)
        assertTrue(trace.alarms.isEmpty())
    }

    @Test fun repeatedAndLateEventsDoNotChangeTheTimeline() {
        val trace = Trace()
        trace.runOf(8, 0.05)
        assertFalse(trace.detector.acceleration(70_000_000L, 4.0))
        assertFalse(trace.detector.acceleration(10_000_000L, 1.0))
        trace.runOf(6, 0.05)
        trace.runOf(10, 1.0)
        assertEquals(listOf(190L), trace.alarms)
    }

    @Test fun resetIsolatesSessionsAndAllowsReplayFromZero() {
        val trace = Trace()
        trace.runOf(20, 0.05)
        trace.detector.reset()
        trace.runOf(30, 1.0)
        assertTrue(trace.alarms.isEmpty())
        repeat(2) {
            trace.detector.reset()
            trace.ms = 0
            trace.runOf(14, 0.05)
            trace.runOf(8, 1.0)
        }
        assertEquals(listOf(190L, 190L), trace.alarms)
    }
}
