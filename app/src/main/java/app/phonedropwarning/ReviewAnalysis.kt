package app.phonedropwarning

/** Times are offsets from recording start, even when reviewing a subrange. */
internal data class TrialAnalysis(
    val evidence: List<TriggerEvidence?>,
    val filteredSwings: List<SwingEvidence?>,
    val usable: Boolean,
    val accelerationHz: Double?,
    val rotationHz: Double?,
    val minimumG: Double?,
    val peakG: Double?,
    val peakRadPerSec: Double?,
    val longestLowNs: Long,
    val maxDeficitMs: Double,
    val gaps: Int,
) {
    val hits = evidence.map { it?.triggerNs }
}

private class SampleRate {
    var last = -1L
        private set
    private var first = -1L
    private var count = 0

    fun add(ns: Long) {
        if (count == 0) first = ns
        last = ns
        count++
    }

    fun hz(): Double? = if (count < 2) null else (count - 1) * 1e9 / (last - first)
}

/**
 * Evaluate only the closed interval. The actual decisions go through DropDetector.
 * Waveform metrics include all low-g runs, even after a hit or without a landing.
 * Neither the maximum run length nor the maximum integral is itself a verdict.
 */
internal fun analyzeTrial(samples: List<MotionSample>, fromNs: Long, toNs: Long): TrialAnalysis {
    val acceleration = SampleRate()
    val rotation = SampleRate()
    var minimumG: Double? = null
    var peakG: Double? = null
    var peakSpin: Double? = null
    var gaps = 0
    var runStart = -1L
    var previousG = 0.0
    var integral = 0.0
    var longest = 0L
    var largest = 0.0

    // Require room for a possible fall AND its support check. A still phone with
    // enough contiguous samples is a valid negative control, even without gyro.
    var usable = false
    var blockStart = -1L
    var count = 0
    var supportStart = -1L
    for (sample in samples) {
        val t = sample.ns
        if (t !in fromNs..toNs || t < 0) continue
        val value = sample.value
        if (sample.gyro) {
            if (t > rotation.last && value.isFinite()) {
                rotation.add(t)
                peakSpin = maxOf(peakSpin ?: value, value)
            }
            continue
        }
        if (t <= acceleration.last) continue
        if (!value.isFinite()) {
            blockStart = -1L
            runStart = -1L
            continue
        }
        val dt = t - acceleration.last
        if (blockStart == -1L || dt > DropDetector.MAX_GAP_NS) {
            if (acceleration.last >= 0) gaps++
            blockStart = t
            count = 0
            supportStart = -1L
            runStart = -1L
        }
        if (supportStart == -1L && count >= DropDetector.MIN_LOW_SAMPLES &&
            acceleration.last - blockStart >= DropDetector.MIN_FALL_NS
        ) supportStart = t
        if (supportStart >= 0 && t - supportStart >= DropDetector.MIN_SUPPORT_NS) usable = true
        count++
        acceleration.add(t)
        minimumG = minOf(minimumG ?: value, value)
        peakG = maxOf(peakG ?: value, value)

        when {
            value >= DropDetector.SUPPORT_G -> runStart = -1L
            runStart >= 0 -> {
                integral += DropDetector.deficitStepMs(dt, previousG, value)
                longest = maxOf(longest, t - runStart)
                largest = maxOf(largest, integral)
            }
            value <= DropDetector.START_G -> {
                runStart = t
                integral = 0.0
            }
        }
        previousG = value
    }
    val decisions = Sensitivity.entries.map { replayDecision(samples, it, fromNs, toNs) }
    return TrialAnalysis(
        decisions.map { it.hit }, decisions.map { it.filteredSwing },
        usable, acceleration.hz(), rotation.hz(), minimumG, peakG, peakSpin,
        longest, largest, gaps,
    )
}
