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

    /** [metres] in [seconds]; progress is the distance, [aheadSeconds] the gap to the plan. */
    data class Pace(val metres: Int, val seconds: Int) : RecordingGoal {
        override val id get() = "pace:$metres:$seconds"
        override fun progress(state: ActivityRecordingState, now: Instant): Double? =
            state.liveDistanceMeters.takeIf { it > 0.0 }?.div(metres)

        fun aheadSeconds(state: ActivityRecordingState, now: Instant): Int? =
            state.liveDistanceMeters.takeIf { it > 0.0 }
                ?.let { (it * seconds / metres - state.movingDuration(now).seconds).toInt() }
    }

    /** [rounds] of [workSeconds] hard then [restSeconds] easy, in moving time; the last rest is not run. */
    data class Interval(val workSeconds: Int, val restSeconds: Int, val rounds: Int) : RecordingGoal {
        override val id get() = "interval:$workSeconds:$restSeconds:$rounds"
        val totalSeconds get() = (workSeconds + restSeconds) * rounds - restSeconds
        override fun progress(state: ActivityRecordingState, now: Instant): Double =
            state.movingDuration(now).seconds.toDouble() / totalSeconds

        /** Where [movingSeconds] falls: whether it is a hard part, which round, and the seconds left in it. */
        fun phaseAt(movingSeconds: Long): Phase {
            if (movingSeconds >= totalSeconds) return Phase(false, rounds, 0, true)
            val cycle = workSeconds + restSeconds
            val round = (movingSeconds / cycle).toInt()
            val into = (movingSeconds % cycle).toInt()
            return if (into < workSeconds) Phase(true, round + 1, workSeconds - into, false)
            else Phase(false, round + 1, cycle - into, false)
        }

        data class Phase(val work: Boolean, val round: Int, val remainingSeconds: Int, val done: Boolean)
    }

    /** Stay between [lowerBpm] and [upperBpm] (heart rate zone [zone]); the bounds are fixed when the goal is chosen. */
    data class Zone(val zone: Int, val lowerBpm: Int, val upperBpm: Int) : RecordingGoal {
        override val id get() = "zone:$zone:$lowerBpm:$upperBpm"
        override fun progress(state: ActivityRecordingState, now: Instant): Double? = null
    }

    /** [kcal] above rest; the service estimates them live and keeps the figure in [ActivityRecordingState.goalKcal]. */
    data class Calories(val kcal: Int) : RecordingGoal {
        override val id get() = "calories:$kcal"
        override fun progress(state: ActivityRecordingState, now: Instant): Double? = state.goalKcal?.div(kcal)
    }

    companion object {
        /** The goal [id] names; null for none or anything this side does not know. */
        fun fromId(id: String?): RecordingGoal? {
            val parts = id?.split(':') ?: return null
            if (parts[0] == "interval") {
                val n = parts.drop(1).map { it.toIntOrNull()?.takeIf { v -> v > 0 } ?: return null }
                return n.takeIf { it.size == 3 }?.let { Interval(it[0], it[1], it[2]) }
            }
            if (parts[0] == "calories") return parts.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }?.let(::Calories)
            if (parts[0] == "zone") {
                val n = parts.drop(1).map { it.toIntOrNull()?.takeIf { v -> v > 0 } ?: return null }
                return n.takeIf { it.size == 3 && it[0] in 1..5 && it[1] < it[2] }?.let { Zone(it[0], it[1], it[2]) }
            }
            if (parts[0] == "pace") {
                val n = parts.drop(1).map { it.toIntOrNull()?.takeIf { v -> v > 0 } ?: return null }
                return n.takeIf { it.size == 2 }?.let { Pace(it[0], it[1]) }
            }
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
        is RecordingGoal.Calories -> "${goal.kcal} kcal"
        is RecordingGoal.Zone -> "stay in zone ${goal.zone}"
        is RecordingGoal.Pace -> "${goal.metres / 1000} km in ${goal.seconds / 60} min"
        is RecordingGoal.Interval -> "${goal.rounds} x ${goal.workSeconds} s hard, ${goal.restSeconds} s easy"
        null -> return null
    }
    return "Goal $what, ${if (goalReached(end)) "reached" else "not reached"}"
}

/** True once the goal is met: the service signals then, one time. */
internal fun ActivityRecordingState.goalReached(now: Instant): Boolean =
    RecordingGoal.fromId(goal)?.progress(this, now)?.let { it >= 1.0 } == true
