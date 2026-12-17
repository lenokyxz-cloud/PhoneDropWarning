package app.phonedropwarning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Illustrative 100 Hz signals only. These fixtures are hypotheses, not field measurements. */
class TriggerEvidenceTest {
    private fun ns(ms: Int) = ms * 1_000_000L
    private fun accel(ms: Int, g: Double) =
        MotionSample(false, ns(ms), 0f, 0f, (g * GRAVITY).toFloat())

    private fun trace(spin: Boolean = false, g: (Int) -> Double) = buildList {
        for (ms in 0..550 step 10) {
            add(accel(ms, g(ms)))
            if (spin && ms == 150) add(MotionSample(true, ns(155), 3f, 0f, 0f))
        }
    }

    private val swing = trace(spin = true) { ms ->
        when (ms) {
            in 100..220 -> .25
            in 230..300 -> 2.1
            else -> 1.0
        }
    }
    private val pocket = trace { ms ->
        when (ms) {
            in 100..260 -> .4
            in 270..400 -> 1.7
            else -> 1.0
        }
    }
    private val shortDrop = trace { ms ->
        when (ms) {
            in 100..230 -> .05
            in 240..480 -> 1.55
            else -> 1.0
        }
    }

    private fun compare(
        samples: List<MotionSample>, expectedMs: List<Int?>, from: Long = 0, to: Long = Long.MAX_VALUE,
    ): List<TriggerEvidence?> = Sensitivity.entries.mapIndexed { index, level ->
        val evidence = firstEvidence(samples, level, from, to)
        val expected = expectedMs[index]?.let { ns(it) }
        assertEquals("fixture: $level", expected, evidence?.triggerNs)
        assertEquals("replay: $level", firstDetection(samples, level, from, to), evidence?.triggerNs)
        val live = DropDetector(level)
        val first = samples.firstOrNull {
            when {
                it.ns !in from..to -> false
                it.gyro -> {
                    live.rotation(it.ns, it.value)
                    false
                }
                else -> live.acceleration(it.ns, it.value)
            }
        }
        assertEquals("live: $level", first?.ns, evidence?.triggerNs)
        evidence
    }

    @Test fun spinAndBrakingCannotOverrideTheNewDeepRunGate() {
        val hit = compare(swing, listOf(null, null, 280))[2]!!
        assertEquals(ns(100), hit.startNs)
        assertEquals(ns(230), hit.supportNs)
        assertEquals(ns(120), hit.lowDurationNs)
        assertEquals(90.0, hit.deficitMs, 1e-5)
        assertEquals(56.7, hit.requiredMs, 1e-8)
        assertEquals(0L, hit.deepDurationNs)
        assertTrue(hit.rotated)
        assertTrue(hit.impact)
        assertFalse(hit.settled)
    }

    @Test fun loweringIntoPocketStaysBelowTheBalancedGateEvenAfterSettling() {
        val hits = compare(pocket, listOf(null, null, 320))
        val hit = hits[2]!!
        assertEquals(ns(100), hit.startNs)
        assertEquals(ns(270), hit.supportNs)
        assertEquals(ns(160), hit.lowDurationNs)
        assertEquals(96.0, hit.deficitMs, 1e-5)
        assertFalse(hit.rotated)
        assertFalse(hit.impact)
        assertEquals(70.0, hits[2]!!.requiredMs, 1e-8)
        assertFalse(hits[2]!!.settled)
    }

    @Test fun loweringForearmAtThreeToFiveMetresPerSecondSquaredWithRotationAndBraking() {
        for (reading in listOf(3.0, 4.0, 5.0)) {
            val samples = trace(spin = true) { ms ->
                when (ms) {
                    in 100..340 -> reading / GRAVITY
                    350 -> 2.1
                    else -> 1.0
                }
            }
            assertNull(firstEvidence(samples, Sensitivity.CONSERVATIVE, 0, Long.MAX_VALUE))
            assertNull(firstEvidence(samples, Sensitivity.BALANCED, 0, Long.MAX_VALUE))
            assertTrue(firstEvidence(samples, Sensitivity.SENSITIVE, 0, Long.MAX_VALUE) != null)
        }
    }

    @Test fun isolatedDipsCannotBeAddedTogetherAndFortyContinuousMillisecondsQualify() {
        fun run(deep: Set<Int>) = firstEvidence(trace { ms ->
            when (ms) {
                in deep -> .1
                in 100..340 -> .36
                else -> 1.0
            }
        }, Sensitivity.BALANCED, 0, Long.MAX_VALUE)
        assertNull(run(setOf(100, 110, 120, 130, 180, 190, 200, 210)))
        assertEquals(ns(40), run(setOf(100, 110, 120, 130, 140))!!.deepDurationNs)
    }

    @Test fun shortUnobstructedReleasesStillQualifyOnBalancedAtDifferentSampleIntervals() {
        for (cm in listOf(10, 15, 20)) for (dt in listOf(5, 10, 20)) {
            val flightMs = 1000.0 * kotlin.math.sqrt(2.0 * cm / 100.0 / GRAVITY)
            val samples = (0..500 step dt).map { ms ->
                accel(ms, if (ms >= 100 && ms < 100 + flightMs) .08 else 1.0)
            }
            val hit = firstEvidence(samples, Sensitivity.BALANCED, 0, Long.MAX_VALUE)
            assertTrue("idealized $cm cm at $dt ms", hit != null)
            assertTrue(hit!!.triggerNs > ns(100 + flightMs.toInt()))
        }
    }

    @Test fun shortFreeFallControlQualifiesWithoutAnySupportingCue() {
        val hit = compare(shortDrop, listOf(null, 290, 290))[1]!!
        assertEquals(ns(100), hit.startNs)
        assertEquals(ns(240), hit.supportNs)
        assertEquals(ns(130), hit.lowDurationNs)
        assertEquals(123.5, hit.deficitMs, 1e-5)
        assertEquals(105.0, hit.requiredMs, 1e-8)
        assertFalse(hit.rotated || hit.impact || hit.settled)
    }

    @Test fun firstTriggerWinsOverLargerLaterPeakAndRejectedCandidatesDoNotLeak() {
        val stronger = List(21) { accel(600 + 10 * it, .03) } +
            List(7) { accel(810 + 10 * it, if (it == 0) 4.0 else 1.0) }
        val mixed = swing + stronger
        val hits = compare(mixed, listOf(860, 860, 280))
        assertEquals(ns(100), hits[2]!!.startNs)
        assertEquals(90.0, hits[2]!!.deficitMs, 1e-5)
        assertFalse(hits[1]!!.rotated)
        val conservative = hits[0]!!
        assertEquals(ns(600), conservative.startNs)
        assertEquals(ns(200), conservative.lowDurationNs)
        assertFalse(conservative.rotated)
        assertEquals(194.0, conservative.deficitMs, 1e-5)
        compare(mixed, listOf(860, 860, 860), ns(600), ns(860))
        compare(mixed, listOf(null, null, null), ns(600), ns(860) - 1)
        assertNull(firstEvidence(mixed, Sensitivity.BALANCED, ns(810), ns(870)))
    }

    @Test fun reboundRestartsSupportCheckButEvidenceKeepsTheFirstSupportTime() {
        val samples = List(16) { accel(10 * it, .03) } +
            listOf(accel(178, 3.2), accel(188, .2)) +
            List(6) { accel(198 + 10 * it, 1.0) }
        val hit = compare(samples, listOf(248, 248, 248))[0]!!
        assertEquals(ns(178), hit.supportNs)
        assertEquals(ns(150), hit.lowDurationNs)
        assertTrue(hit.impact && hit.settled)
        assertEquals(121.5, hit.requiredMs, 1e-8)
    }
}
