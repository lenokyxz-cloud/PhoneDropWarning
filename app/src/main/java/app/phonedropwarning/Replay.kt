package app.phonedropwarning

/** Read-only pass in original delivery order. No audio, service, or threshold changes. */
fun firstDetection(samples: List<MotionSample>, sensitivity: Sensitivity): Long? {
    val detector = DropDetector(sensitivity)
    for (sample in samples) {
        if (sample.gyro) detector.rotation(sample.ns, sample.value)
        else if (detector.acceleration(sample.ns, sample.value)) return sample.ns
    }
    return null
}
