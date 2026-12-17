package app.phonedropwarning

import org.junit.Assert.*
import org.junit.Test

class AlarmBufferTest {
    private val origin = 92_600_215_001_303L
    private val buffer = AlarmBuffer(origin)

    private fun ms(value: Int) = value * 1_000_000L
    private fun at(value: Int) = origin + ms(value)
    private fun add(time: Int, gyro: Boolean = false, x: Float = 1f) =
        buffer.add(gyro, at(time), x, -0f, 3.25f)

    @Test fun noTriggerLeavesNothingToSubmitAndIdleReadingsExpire() {
        add(30)
        add(12, gyro = true)
        buffer.expire(at(2013))
        assertEquals(1, buffer.size)
        buffer.expire(at(2031))
        assertEquals(0, buffer.size)
        add(2200)
        assertNull(buffer.take())
        assertEquals(0, buffer.size)
        assertFalse(buffer.capturing)
    }

    @Test fun bothWindowEdgesAreInclusiveAndOnlyRelativeTimesLeaveTheBuffer() {
        for (t in 0..3000 step 10) add(t)
        buffer.trigger(at(3000))
        for (t in 3010..4100 step 10) add(t)
        val clip = buffer.take()!!
        assertEquals(ms(2000), clip.triggerNs)
        assertEquals(List(301) { ms(it * 10) }, clip.samples.map { it.ns })
        assertEquals(0, buffer.size)
        assertNull(buffer.take())
    }

    @Test fun interleavedSensorCallbacksPreserveArrivalOrderAndAxisBits() {
        add(120, x = -3f)
        add(105, gyro = true, x = 4f)
        add(120, x = 22f) // duplicate
        add(104, gyro = true) // late on the same stream
        add(134, x = 5f)
        buffer.trigger(at(134))
        add(130, gyro = true) // cannot append pre-trigger history after it is locked
        add(146, x = 6f)
        add(139, gyro = true, x = 7f)
        val clip = buffer.take()!!
        assertEquals(ms(29), clip.triggerNs)
        assertEquals(listOf(15, 0, 29, 41, 34).map(::ms), clip.samples.map { it.ns })
        assertEquals(listOf(false, true, false, false, true), clip.samples.map { it.gyro })
        assertEquals(listOf(-3f, 4f, 5f, 6f, 7f), clip.samples.map { it.x })
        assertTrue(clip.samples.all { it.y.toRawBits() == (-0f).toRawBits() && it.z == 3.25f })
    }

    @Test fun silenceOrTimeoutConsumesOnlyTheFirstTriggerEvenWithoutMoreEvents() {
        add(50)
        add(70)
        buffer.trigger(at(70))
        buffer.expire(at(6000))
        val initial = buffer.take()!!
        assertEquals(ms(20), initial.triggerNs)
        assertEquals(2, initial.samples.size)
        assertNull(buffer.take())

        add(6100)
        buffer.trigger(at(6100))
        add(6110)
        buffer.trigger(at(6110))
        val next = buffer.take()!!
        assertEquals(0L, next.triggerNs)
        assertEquals(listOf(0L, ms(10)), next.samples.map { it.ns })
        assertEquals(listOf(0L, ms(20)), initial.samples.map { it.ns })
        assertNull(buffer.take())
    }

    @Test fun countLimitsRetainTriggerEvenDuringAbnormallyFastDelivery() {
        val t = AlarmBuffer.PRE_LIMIT + 500
        for (i in 0..t) buffer.add(false, origin + i, 1f, 0f, 0f)
        assertEquals(AlarmBuffer.PRE_LIMIT, buffer.size)
        buffer.trigger(origin + t)
        for (i in 1..AlarmBuffer.TOTAL_LIMIT) buffer.add(true, origin + t + i, 2f, 0f, 0f)
        val clip = buffer.take()!!
        assertEquals(AlarmBuffer.TOTAL_LIMIT, clip.samples.size)
        assertEquals((AlarmBuffer.PRE_LIMIT - 1).toLong(), clip.triggerNs)
        assertEquals(clip.triggerNs, clip.samples.last { !it.gyro }.ns)
    }

    @Test fun syntheticDropReplaysAtTheCapturedTriggerIncludingFractionalOffsets() {
        val detector = DropDetector(Sensitivity.BALANCED)
        for (i in 0..350) {
            val ns = at(10 * i) + i * 617L
            val z = ((if (i in 250..263) .05 else 1.0) * GRAVITY).toFloat()
            buffer.add(false, ns, 0f, 0f, z)
            if (detector.acceleration(ns, magnitude(0f, 0f, z) / GRAVITY)) buffer.trigger(ns)
        }
        val clip = buffer.take()!!
        assertEquals(199 * (ms(10) + 617L), clip.triggerNs)
        assertEquals(clip.triggerNs, firstDetection(clip.samples, Sensitivity.BALANCED))
    }
}
