package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Instant

/**
 * What the user set out to do in a recording on the phone, chosen before the start. Its ids are the ones the
 * watch uses (`time:1800`, `distance:5000`), so a goal reads the same on every device that records.
 */
internal sealed interface RecordingGoal {
    val id: String

    /** From 0.0; 1.0 or more is reached. Null where the state has no reading for it. */
    fun progress(state: ActivityRecordingState, now: Instant): Double?

    data class Time(val seconds: Long) : RecordingGoal {
        override val id get() = "time:$seconds"
        override fun progress(state: ActivityRecordingState, now: Instant): Double =
            state.movingDuration(now).seconds.toDouble() / seconds
    }

    data class Distance(val metres: Int) : RecordingGoal {
        override val id get() = "distance:$metres"
        override fun progress(state: ActivityRecordingState, now: Instant): Double? =
            state.liveDistanceMeters.takeIf { it > 0.0 || state.status == ActivityRecordingStatus.RECORDING }?.div(metres)
    }

    companion object {
        /** The goal [id] names; null for none or anything this side does not know. */
        fun fromId(id: String?): RecordingGoal? {
            val parts = id?.split(':') ?: return null
            val value = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            return when (parts[0]) {
                "time" -> Time(value)
                "distance" -> Distance(value.toInt())
                else -> null
            }
        }
    }
}

/** Percent of [goal] done, 0 to 100, for the screen; null without a goal or a reading. */
internal fun ActivityRecordingState.goalPercent(now: Instant): Int? =
    RecordingGoal.fromId(goal)?.progress(this, now)?.let { (it * 100).toInt().coerceIn(0, 100) }

/** The goal as a note for the saved workout, in the words the watch writes: "Goal 30 min, reached". Null without a goal. */
internal fun ActivityRecordingState.goalNote(end: Instant): String? {
    val what = when (val goal = RecordingGoal.fromId(goal)) {
        is RecordingGoal.Time -> "${goal.seconds / 60} min"
        is RecordingGoal.Distance -> "${goal.metres / 1000} km"
        null -> return null
    }
    return "Goal $what, ${if (goalReached(end)) "reached" else "not reached"}"
}

/** True once the goal is met: the service signals then, one time. */
internal fun ActivityRecordingState.goalReached(now: Instant): Boolean =
    RecordingGoal.fromId(goal)?.progress(this, now)?.let { it >= 1.0 } == true
