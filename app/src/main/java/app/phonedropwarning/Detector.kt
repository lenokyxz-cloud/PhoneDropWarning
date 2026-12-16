package app.phonedropwarning

enum class Sensitivity { CONSERVATIVE, BALANCED, SENSITIVE }

/**
 * One instance per live session or replay. Feed both streams serially on the same
 * relative nanosecond timeline. Only acceleration can confirm a drop, once per reset.
 * The caller also resets on stop and on inactivity (there is no clock or timer here).
 */
class DropDetector(val sensitivity: Sensitivity) {
    private enum class Phase { READY, FALLING, REVIEW, WAIT_FOR_SUPPORT, TRIGGERED }

    // Initial hypotheses for field tests, in equivalent milliseconds of zero g.
    private val requiredDeficitMs = when (sensitivity) {
        Sensitivity.CONSERVATIVE -> 150.0
        Sensitivity.BALANCED -> 105.0
        Sensitivity.SENSITIVE -> 70.0
    }

    private var phase = Phase.READY
    private var lastNs = NONE
    private var lastG = 0.0
    private var startNs = NONE
    private var lowSamples = 0
    private var deficitMs = 0.0
    private var rotated = false
    private var reviewNs = NONE
    private var supportNs = NONE
    private var quietNs = NONE
    private var impact = false

    fun reset() {
        phase = Phase.READY
        lastNs = NONE
        lastG = 0.0
        startNs = NONE
        lowSamples = 0
        deficitMs = 0.0
        rotated = false
        reviewNs = NONE
        supportNs = NONE
        quietNs = NONE
        impact = false
    }

    fun rotation(tNs: Long, radPerSec: Double) {
        if (phase == Phase.FALLING && tNs >= startNs && tNs - lastNs <= MAX_GAP_NS &&
            radPerSec.isFinite() && radPerSec >= 2.5
        ) {
            rotated = true
        }
    }

    fun acceleration(tNs: Long, magnitudeG: Double): Boolean {
        if (phase == Phase.TRIGGERED || tNs <= lastNs) return false
        if (!magnitudeG.isFinite() || magnitudeG < 0.0) {
            reset()
            lastNs = tNs
            return false
        }
        if (lastNs != NONE && tNs - lastNs > MAX_GAP_NS) reset()

        when (phase) {
            Phase.READY -> if (magnitudeG <= START_G) {
                phase = Phase.FALLING
                startNs = tNs
                lowSamples = 1
            }
            Phase.FALLING -> when {
                // A sensor stuck at zero must not start another candidate every second.
                tNs - startNs > MAX_FALL_NS -> {
                    reset()
                    if (magnitudeG < SUPPORT_G) phase = Phase.WAIT_FOR_SUPPORT
                }
                magnitudeG >= SUPPORT_G -> {
                    if (lowSamples >= 4 && lastNs - startNs >= MIN_FALL_NS) {
                        phase = Phase.REVIEW
                        reviewNs = tNs
                        review(tNs, magnitudeG)
                    } else reset()
                }
                else -> {
                    // Use the smaller deficit at the two endpoints. Never credit the
                    // interval before the first low sample or across a landing spike.
                    val dtMs = (tNs - lastNs) / 1_000_000.0
                    deficitMs += dtMs * (1.0 - maxOf(lastG, magnitudeG))
                    lowSamples++
                }
            }
            Phase.REVIEW -> review(tNs, magnitudeG)
            Phase.WAIT_FOR_SUPPORT -> if (magnitudeG >= SUPPORT_G) reset()
            Phase.TRIGGERED -> return false
        }
        if (phase == Phase.TRIGGERED) return true
        lastNs = tNs
        lastG = magnitudeG
        return false
    }

    private fun review(tNs: Long, g: Double) {
        if (tNs - reviewNs > MAX_REVIEW_NS) {
            reset()
            return
        }
        // Allow a brief rebound, but require sustained support before triggering.
        if (g < SUPPORT_G) {
            supportNs = NONE
            quietNs = NONE
            return
        }
        if (supportNs == NONE) supportNs = tNs
        if (g >= 1.8) impact = true
        if (g in 0.85..1.15) {
            if (quietNs == NONE) quietNs = tNs
        } else quietNs = NONE
        if (tNs - supportNs < MIN_SUPPORT_NS) return

        // Each corroborating cue modestly lowers the required integral. Even all
        // three together cannot qualify a short jolt or replace low-g evidence.
        var required = requiredDeficitMs
        if (rotated) required *= 0.9
        if (impact) required *= 0.9
        val settled = quietNs != NONE && tNs - quietNs >= MIN_SUPPORT_NS
        if (settled) required *= 0.9
        if (deficitMs >= required) {
            reset()
            phase = Phase.TRIGGERED
        } else if (settled) {
            // A later impulse belongs to a new motion, not this rejected candidate.
            reset()
        }
    }

    private companion object {
        const val NONE = -1L
        const val START_G = 0.55
        const val SUPPORT_G = 0.80
        const val MAX_GAP_NS = 40_000_000L
        const val MIN_FALL_NS = 60_000_000L
        const val MAX_FALL_NS = 950_000_000L
        const val MIN_SUPPORT_NS = 50_000_000L
        const val MAX_REVIEW_NS = 220_000_000L
    }
}
