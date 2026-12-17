package app.phonedropwarning

import org.junit.Assert.*
import org.junit.Test

/** Synthetic 100 Hz traces. The first recovery of support is always at 200 ms. */
class ReboundTest {
    private fun ns(ms: Int) = ms * 1_000_000L

    private fun trace(
        steadyAt: Int = 200,
        impact: Double = 2.5,
        flight: (Int) -> Double = { .05 },
        landing: (Int) -> Double = { elapsed ->
            when {
                elapsed == 0 -> impact
                elapsed in 100..120 -> 1.3
                elapsed >= steadyAt -> 1.0
                else -> .35
            }
        },
    ) = (0..520 step 10).map { ms ->
        val g = if (ms < 200) flight(ms) else landing(ms - 200)
        MotionSample(false, ns(ms), 0f, 0f, (g * GRAVITY).toFloat())
    }

    private fun replay(samples: List<MotionSample>, level: Sensitivity = Sensitivity.BALANCED) =
        firstEvidence(samples, level, 0L, Long.MAX_VALUE)

    @Test fun bouncingLandingUsesExtraTimeAcrossAllLevelsAndOnlyRingsOnce() {
        val samples = trace()
        for (level in Sensitivity.entries) {
            val hit = requireNotNull(replay(samples, level))
            assertEquals(ns(200), hit.supportNs)
            assertEquals(ns(250), hit.confirmationNs)
            assertTrue(hit.usedReboundTime)
            val detector = DropDetector(level)
            assertEquals(listOf(ns(450)), samples.filter { detector.acceleration(it.ns, it.value) }.map { it.ns })
            assertNull(firstEvidence(samples, level, 0, hit.triggerNs - 1))
        }
    }

    @Test fun noExtraDelayForOrdinaryLandingOrEarlyRecovery() {
        val ordinary = requireNotNull(replay(trace(landing = { if (it == 0) 2.5 else 1.0 })))
        assertEquals(ns(50), ordinary.confirmationNs)
        assertFalse(ordinary.usedReboundTime)
        val early = requireNotNull(replay(trace(steadyAt = 150)))
        assertEquals(ns(200), early.confirmationNs)
        assertFalse(early.usedReboundTime)
    }

    @Test fun aDipAloneKeepsTheOriginalDeadlineInclusive() {
        val hit = requireNotNull(replay(trace(steadyAt = 170, impact = 1.79)))
        assertEquals(ns(220), hit.confirmationNs)
        assertFalse(hit.usedReboundTime)
        assertNull(replay(trace(steadyAt = 180, impact = 1.79)))
    }

    @Test fun aLaterImpactCannotCountAnEarlierDipAsARebound() {
        val samples = trace(landing = {
            when {
                it == 0 -> 1.0
                it < 190 -> .4
                it == 190 -> 2.1
                else -> 1.0
            }
        })
        assertNull(replay(samples))
    }

    @Test fun requiresOneContinuousDeepRunEvenWhenIntegralIsLarge() {
        val fragmented = trace(flight = { if (it == 90) .4 else .04 })
        val boundary = trace(flight = { if (it <= 100) .04 else .4 })
        for (level in Sensitivity.entries) {
            assertNull(replay(fragmented, level))
            val hit = requireNotNull(replay(boundary, level))
            assertEquals(ns(100), hit.deepDurationNs)
            assertTrue(hit.usedReboundTime)
        }
    }

    @Test fun multipleBouncesNeverMoveTheDeadlinePast280ms() {
        val atLimit = trace(steadyAt = 230)
        assertEquals(ns(280), requireNotNull(replay(atLimit)).confirmationNs)
        val tooLate = atLimit.map {
            if (it.ns == ns(480)) MotionSample(false, it.ns + 1, it.x, it.y, it.z) else it
        }
        assertNull(replay(tooLate))
        assertNull(replay(trace(steadyAt = 240)))
    }

    @Test fun gapsAndExplicitResetClearTheExtension() {
        assertNull(replay(trace().filterNot { it.ns in ns(370)..ns(400) }))
        val detector = DropDetector(Sensitivity.BALANCED)
        trace().take(35).forEach { assertFalse(detector.acceleration(it.ns, it.value)) }
        detector.reset()
        trace(impact = 1.4).forEach { assertFalse(detector.acceleration(it.ns, it.value)) }
    }
}
