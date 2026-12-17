package app.phonedropwarning

enum class Sensitivity { CONSERVATIVE, BALANCED, SENSITIVE }

/** All times are relative to the recording start. The low span ends at the last low sample. */
internal data class TriggerEvidence(
    val triggerNs: Long,
    val startNs: Long,
    val supportNs: Long,
    val lowDurationNs: Long,
    val deepDurationNs: Long,
    val deficitMs: Double,
    val requiredMs: Double,
    val rotated: Boolean,
    val impact: Boolean,
    val settled: Boolean,
) {
    val confirmationNs get() = triggerNs - supportNs
    val usedReboundTime get() = confirmationNs > DropDetector.MAX_REVIEW_NS
    val deepRatio get() = deepDurationNs.toDouble() / lowDurationNs
}

/** Rejected at first support, before the landing and integral checks could confirm an alert. */
internal data class SwingEvidence(
    val startNs: Long,
    val supportNs: Long,
    val lowDurationNs: Long,
    val deepDurationNs: Long,
    val rotated: Boolean,
) {
    val decisionNs get() = supportNs
    val deepRatio get() = deepDurationNs.toDouble() / lowDurationNs
}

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
    private var deepStart = NONE
    private var longestDeep = 0L
    private val deepLimitG = if (sensitivity == Sensitivity.CONSERVATIVE) 0.20 else 0.24
    private val requiredDeepNs = when (sensitivity) {
        Sensitivity.CONSERVATIVE -> 60_000_000L
        Sensitivity.BALANCED -> 40_000_000L
        Sensitivity.SENSITIVE -> 0L // Keep coverage of partially supported slides.
    }
    private var deficitMs = 0.0
    private var rotated = false
    private var reviewNs = NONE
    private var supportNs = NONE
    private var quietNs = NONE
    private var impact = false
    private var rebound = false

    fun reset() {
        phase = Phase.READY
        lastNs = NONE
        lastG = 0.0
        startNs = NONE
        lowSamples = 0
        deepStart = NONE
        longestDeep = 0L
        deficitMs = 0.0
        rotated = false
        reviewNs = NONE
        supportNs = NONE
        quietNs = NONE
        impact = false
        rebound = false
    }

    fun rotation(tNs: Long, radPerSec: Double) {
        if (phase == Phase.FALLING && tNs >= startNs && tNs - lastNs <= MAX_GAP_NS &&
            radPerSec.isFinite() && radPerSec >= 2.5
        ) {
            rotated = true
        }
    }

    // Only a diagnostic replay allocates this scratch space. A new candidate always
    // replaces the previous candidate's span on entry to REVIEW.
    internal class ReplayProbe {
        var lowDurationNs = 0L
        var hit: TriggerEvidence? = null
        var filteredSwing: SwingEvidence? = null
    }

    fun acceleration(tNs: Long, magnitudeG: Double): Boolean =
        advance(tNs, magnitudeG, null)

    // A downward arm swing can sustain a large integral even at 0.3–0.5 g.
    // Rotation, braking and subsequent stillness must not bypass this gate.
    private fun measureDeepRun(tNs: Long, g: Double) {
        if (g > deepLimitG) deepStart = NONE
        else if (deepStart == NONE) deepStart = tNs
        else longestDeep = maxOf(longestDeep, tNs - deepStart)
    }

    internal fun advance(tNs: Long, magnitudeG: Double, probe: ReplayProbe?): Boolean {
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
                measureDeepRun(tNs, magnitudeG)
            }
            Phase.FALLING -> when {
                // A sensor stuck at zero must not start another candidate every second.
                tNs - startNs > MAX_FALL_NS -> {
                    reset()
                    if (magnitudeG < SUPPORT_G) phase = Phase.WAIT_FOR_SUPPORT
                }
                magnitudeG >= SUPPORT_G -> {
                    beginReview(tNs, magnitudeG, probe)
                }
                else -> {
                    measureDeepRun(tNs, magnitudeG)
                    deficitMs += deficitStepMs(tNs - lastNs, lastG, magnitudeG)
                    lowSamples++
                }
            }
            Phase.REVIEW -> review(tNs, magnitudeG, probe)
            Phase.WAIT_FOR_SUPPORT -> if (magnitudeG >= SUPPORT_G) reset()
            Phase.TRIGGERED -> return false
        }
        if (phase == Phase.TRIGGERED) return true
        lastNs = tNs
        lastG = magnitudeG
        return false
    }

    private fun beginReview(tNs: Long, g: Double, probe: ReplayProbe?) {
        val lowDurationNs = lastNs - startNs
        if (lowSamples < MIN_LOW_SAMPLES || lowDurationNs < MIN_FALL_NS || longestDeep < requiredDeepNs) {
            reset()
            return
        }

        // Rotating arm swings can include a brief near-zero dip. Use the longest
        // uninterrupted run and compare in nanoseconds so exactly half still passes.
        if (sensitivity != Sensitivity.SENSITIVE && rotated && longestDeep * 2 < lowDurationNs) {
            if (probe != null && probe.filteredSwing == null) {
                probe.filteredSwing = SwingEvidence(startNs, tNs, lowDurationNs, longestDeep, rotated)
            }
            reset()
            return
        }

        phase = Phase.REVIEW
        reviewNs = tNs
        probe?.lowDurationNs = lowDurationNs
        review(tNs, g, probe)
    }

    private fun review(tNs: Long, g: Double, probe: ReplayProbe?) {
        // Both limits are measured from the first support sample. Another bounce
        // restarts the 50 ms support check, never the overall deadline.
        val limit = if (rebound) REBOUND_REVIEW_NS else MAX_REVIEW_NS
        if (tNs - reviewNs > limit) {
            reset()
            return
        }
        if (g < SUPPORT_G) {
            // A dip before impact, or one first seen after expiry, cannot extend review.
            if (impact && longestDeep >= MIN_REBOUND_DEEP_NS) rebound = true
            supportNs = NONE
            quietNs = NONE
            return
        }
        if (supportNs == NONE) supportNs = tNs
        if (g >= IMPACT_G) impact = true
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
            if (probe != null) {
                // reviewNs stays fixed across rebounds. supportNs can restart.
                probe.hit = TriggerEvidence(
                    triggerNs = tNs, startNs = startNs, supportNs = reviewNs,
                    lowDurationNs = probe.lowDurationNs, deepDurationNs = longestDeep, deficitMs = deficitMs,
                    requiredMs = required, rotated = rotated, impact = impact, settled = settled,
                )
            }
            reset()
            phase = Phase.TRIGGERED
        } else if (settled) {
            // A later impulse belongs to a new motion, not this rejected candidate.
            reset()
        }
    }

    internal companion object {
        // Count only intervals bounded by low samples, using the smaller deficit.
        fun deficitStepMs(dtNs: Long, previousG: Double, g: Double): Double =
            dtNs / 1_000_000.0 * (1.0 - maxOf(previousG, g))

        const val NONE = -1L
        const val START_G = 0.55
        const val SUPPORT_G = 0.80
        private const val IMPACT_G = 1.8
        const val MAX_GAP_NS = 40_000_000L
        const val MIN_LOW_SAMPLES = 4
        const val MIN_FALL_NS = 60_000_000L
        const val MAX_FALL_NS = 950_000_000L
        const val MIN_SUPPORT_NS = 50_000_000L
        const val MAX_REVIEW_NS = 220_000_000L
        private const val MIN_REBOUND_DEEP_NS = 100_000_000L
        private const val REBOUND_REVIEW_NS = 280_000_000L
    }
}
