package app.phonedropwarning

/**
 * Optional, main-thread-only alarm window. Each sensor has its own monotonic
 * timeline, so a delayed gyro reading must expire even behind a newer acceleration.
 * Sequence numbers are strictly in-memory and preserve delivery order at handoff.
 */
internal class AlarmBuffer(private val originNs: Long = 0L) {
    data class Clip(val samples: List<MotionSample>, val triggerNs: Long)

    private class Frame(val order: Long, val ns: Long, val x: Float, val y: Float, val z: Float)

    private val acceleration = ArrayDeque<Frame>()
    private val rotation = ArrayDeque<Frame>()
    private var sequence = 0L
    private var trigger = -1L
    private var floor = 0L
    val capturing get() = trigger >= 0
    val size get() = acceleration.size + rotation.size

    fun add(gyro: Boolean, timestampNs: Long, x: Float, y: Float, z: Float) {
        val ns = timestampNs - originNs
        val stream = if (gyro) rotation else acceleration
        if (ns < floor || ns <= (stream.lastOrNull()?.ns ?: -1L)) return
        if (capturing) {
            // The pre-trigger window is frozen. Never evict its triggering sample.
            if (ns < trigger || ns - trigger > POST_NS || size >= TOTAL_LIMIT) return
        } else {
            expire(timestampNs)
            if (size >= PRE_LIMIT) oldestStream().removeFirst()
        }
        stream.addLast(Frame(sequence++, ns, x, y, z))
    }

    /** Also called by the watchdog when neither sensor is delivering events. */
    fun expire(nowNs: Long) {
        if (capturing) return
        floor = maxOf(floor, nowNs - originNs - PRE_NS)
        while (acceleration.isNotEmpty() && acceleration.first().ns < floor) acceleration.removeFirst()
        while (rotation.isNotEmpty() && rotation.first().ns < floor) rotation.removeFirst()
    }

    fun trigger(timestampNs: Long) {
        if (capturing) return
        val ns = timestampNs - originNs
        if (acceleration.lastOrNull()?.ns != ns) return
        trigger = ns
        while (rotation.isNotEmpty() && rotation.last().ns - ns > POST_NS) rotation.removeLast()
    }

    /** Consume at most once. An untriggered window is simply discarded. */
    fun take(): Clip? {
        if (!capturing) {
            clear()
            return null
        }
        val start = minOf(acceleration.first().ns, rotation.firstOrNull()?.ns ?: Long.MAX_VALUE)
        val result = ArrayList<MotionSample>(size)
        while (size > 0) {
            val stream = oldestStream()
            val item = stream.removeFirst()
            result.add(MotionSample(stream === rotation, item.ns - start, item.x, item.y, item.z))
        }
        val clip = Clip(result, trigger - start)
        clear()
        return clip
    }

    private fun oldestStream() = if (rotation.isEmpty() ||
        (acceleration.isNotEmpty() && acceleration.first().order < rotation.first().order)
    ) acceleration else rotation

    fun clear() {
        acceleration.clear()
        rotation.clear()
        sequence = 0L
        trigger = -1L
        floor = 0L
    }

    companion object {
        private const val PRE_NS = 2_000_000_000L
        const val POST_NS = 1_000_000_000L
        const val PRE_LIMIT = 2_000
        const val TOTAL_LIMIT = 3_000
    }
}
