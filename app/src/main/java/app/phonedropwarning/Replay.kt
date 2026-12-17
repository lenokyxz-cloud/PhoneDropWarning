package app.phonedropwarning

/** Read-only pass in original delivery order. No audio, service, or threshold changes. */
fun firstDetection(samples: List<MotionSample>, sensitivity: Sensitivity): Long? =
    firstDetection(samples, sensitivity, 0L, Long.MAX_VALUE)

internal fun firstDetection(
    samples: List<MotionSample>, sensitivity: Sensitivity, fromNs: Long, toNs: Long,
): Long? = replayUntilHit(samples, sensitivity, fromNs, toNs, null)

internal fun firstEvidence(
    samples: List<MotionSample>, sensitivity: Sensitivity, fromNs: Long, toNs: Long,
): TriggerEvidence? {
    val probe = DropDetector.ReplayProbe()
    replayUntilHit(samples, sensitivity, fromNs, toNs, probe)
    return probe.hit
}

private fun replayUntilHit(
    samples: List<MotionSample>, sensitivity: Sensitivity, fromNs: Long, toNs: Long,
    probe: DropDetector.ReplayProbe?,
): Long? {
    val detector = DropDetector(sensitivity)
    for (sample in samples) {
        // Timestamps are monotonic within a stream, not necessarily across streams.
        if (sample.ns !in fromNs..toNs) continue
        if (sample.gyro) detector.rotation(sample.ns, sample.value)
        else if (detector.advance(sample.ns, sample.value, probe)) return sample.ns
    }
    return null
}
