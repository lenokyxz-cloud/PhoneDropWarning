package app.phonedropwarning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic traces. Low acceleration spans 200 ms, followed by first support at 210 ms. */
class SwingFilterTest {
    private val guarded = listOf(Sensitivity.CONSERVATIVE, Sensitivity.BALANCED)
    private fun ns(ms: Int) = ms * 1_000_000L
    private fun accel(ms: Int, g: Double) =
        MotionSample(false, ns(ms), 0f, 0f, (g * GRAVITY).toFloat())

    private fun trace(
        start: Int = 0,
        spin: Float? = 2.5f,
        low: (Int) -> Double = { if (it <= 80) .10 else .40 },
    ) = buildList {
        for (ms in 0..200 step 10) {
            add(accel(start + ms, low(ms)))
            if (ms == 30 && spin != null) add(MotionSample(true, ns(start + 35), spin, 0f, 0f))
        }
        add(accel(start + 210, 2.5))
        for (ms in 220..300 step 10) add(accel(start + ms, 1.0))
    }

    private fun compare(samples: List<MotionSample>, level: Sensitivity): ReplayDecision {
        val result = replayDecision(samples, level, 0, Long.MAX_VALUE)
        val detector = DropDetector(level)
        val live = samples.filter {
            if (it.gyro) {
                detector.rotation(it.ns, it.value)
                false
            } else detector.acceleration(it.ns, it.value)
        }.map { it.ns }
        assertEquals(listOfNotNull(result.hit?.triggerNs), live)
        assertEquals(result.hit?.triggerNs, firstDetection(samples, level))
        assertEquals(result.hit, firstEvidence(samples, level, 0, Long.MAX_VALUE))
        return result
    }

    @Test fun onlyRotatingCandidatesOnTheTwoStricterLevelsAreFiltered() {
        for (level in guarded) {
            val decision = compare(trace(), level)
            assertNull(decision.hit)
            val swing = requireNotNull(decision.filteredSwing)
            assertEquals(0L, swing.startNs)
            assertEquals(ns(210), swing.supportNs)
            assertEquals(swing.supportNs, swing.decisionNs)
            assertEquals(ns(200), swing.lowDurationNs)
            assertEquals(ns(80), swing.deepDurationNs)
            assertEquals(.4, swing.deepRatio, 1e-9)
            assertTrue(swing.rotated)
            for (spin in listOf(null, 2.499f)) {
                val unrotated = compare(trace(spin = spin), level)
                assertNull(unrotated.filteredSwing)
                val hit = requireNotNull(unrotated.hit)
                assertFalse(hit.rotated)
                assertEquals(ns(260), hit.triggerNs)
            }
        }
        val sensitive = compare(trace(), Sensitivity.SENSITIVE)
        assertNull(sensitive.filteredSwing)
        assertEquals(ns(260), sensitive.hit?.triggerNs)
        assertEquals(.4, requireNotNull(sensitive.hit).deepRatio, 1e-9)
    }

    @Test fun exactlyHalfPassesButOneExtraNanosecondOfLowAccelerationDoesNot() {
        val half = trace { if (it <= 100) .10 else .40 }
        val under = half.map {
            if (it.ns == ns(200)) MotionSample(false, it.ns + 1, it.x, it.y, it.z) else it
        }
        for (level in guarded) {
            val pass = compare(half, level)
            assertNull(pass.filteredSwing)
            assertEquals(.5, requireNotNull(pass.hit).deepRatio, 0.0)
            val fail = compare(under, level)
            assertNull(fail.hit)
            assertTrue(requireNotNull(fail.filteredSwing).deepRatio < .5)
        }
    }

    @Test fun separatedRunsDoNotAddUpAndConservativeUsesItsOwnStricterCutoff() {
        val fragmented = trace { if (it in 80..120) .4 else .1 }
        for (level in guarded) {
            val rejected = compare(fragmented, level)
            assertNull(rejected.hit)
            assertEquals(ns(70), rejected.filteredSwing?.deepDurationNs)
        }
        val differentRuns = trace { if (it <= 80) .10 else if (it <= 120) .22 else .40 }
        val strict = compare(differentRuns, Sensitivity.CONSERVATIVE)
        assertNull(strict.hit)
        assertEquals(ns(80), strict.filteredSwing?.deepDurationNs)
        val balanced = compare(differentRuns, Sensitivity.BALANCED)
        assertNull(balanced.filteredSwing)
        assertEquals(ns(120), balanced.hit?.deepDurationNs)
    }

    @Test fun ratioIsCheckedAfterTheOldLowGChecksAndBeforeLandingConfirmation() {
        for (level in guarded) {
            val tooBrief = compare(trace { if (it <= 30) .10 else .40 }, level)
            assertNull(tooBrief.hit)
            assertNull(tooBrief.filteredSwing)
            val samples = trace()
            assertNull(replayDecision(samples, level, 0L, ns(210) - 1).filteredSwing)
            val atSupport = replayDecision(samples, level, 0L, ns(210))
            assertEquals(ns(210), atSupport.filteredSwing?.decisionNs)
            assertNull(atSupport.hit)
        }
    }

    @Test fun firstRejectionDoesNotBlockAnImmediateDropOrLeakIntoAnotherInterval() {
        val first = trace().takeWhile { it.ns <= ns(210) }
        val second = trace(start = 220).takeWhile { it.ns <= ns(430) }
        val drop = trace(start = 440, spin = null) { .05 }
        val samples = first + second + drop
        for (level in guarded) {
            val decision = compare(samples, level)
            assertEquals(ns(210), decision.filteredSwing?.decisionNs)
            val hit = requireNotNull(decision.hit)
            assertEquals(ns(440), hit.startNs)
            assertEquals(ns(700), hit.triggerNs)
            assertFalse(hit.rotated)
            val lastOnly = replayDecision(samples, level, ns(440), ns(700))
            assertNull(lastOnly.filteredSwing)
            assertEquals(hit, lastOnly.hit)
            assertNull(compare(drop + trace(start = 750), level).filteredSwing)
        }
    }

    @Test fun qualifyingRotatingReboundRetainsTheOriginalSupportAndDeadline() {
        val landing = trace { if (it <= 100) .10 else .40 }.takeWhile { it.ns <= ns(210) } +
            (220..460 step 10).map { accel(it, if (it < 410) .35 else 1.0) }
        for (level in Sensitivity.entries) {
            val decision = compare(landing, level)
            assertNull(decision.filteredSwing)
            val hit = requireNotNull(decision.hit)
            assertEquals(ns(210), hit.supportNs)
            assertEquals(ns(250), hit.confirmationNs)
            assertTrue(hit.rotated && hit.usedReboundTime)
        }
    }
}
