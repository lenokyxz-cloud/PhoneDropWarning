package app.phonedropwarning

/** Snapshot of the selected test conditions. Heights are in cm, 0 unknown, -1 inapplicable. */
data class TrialPlan(
    val action: String = "直接掉落",
    val surface: String = "软垫",
    val height: Int = 30,
    val expected: Boolean = true,
    val seconds: Int = 15,
)

enum class Outcome { UNKNOWN, DROP, NO_DROP, INVALID }

/** The actual live decision, independent of labels and any subsequent replay edits. */
data class AlarmInfo(val triggerNs: Long, val level: Sensitivity)

/** The build that captured a recording, independent of the version replaying it. */
data class AppVersion(val name: String, val code: Int) {
    companion object {
        val current = AppVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
    }
}

/** Both endpoints refer to the start of the recording, never to a wall clock. */
data class TrialTags(
    val plan: TrialPlan? = null,
    val outcome: Outcome = Outcome.UNKNOWN,
    val fromNs: Long = 0L,
    val toNs: Long = 15_000_000_000L,
    val alarm: AlarmInfo? = null,
    // Missing in old recordings. Never infer this from the installed app during a read or edit.
    val recordedVersion: AppVersion? = null,
)
