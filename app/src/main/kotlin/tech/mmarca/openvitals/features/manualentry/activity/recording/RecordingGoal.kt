package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Duration
import java.time.Instant

/**
 * What the user set out to do in a recording on the phone, chosen before the start. Its ids are the ones the
 * watch uses (`time:1800`, `distance:5000`), so a goal reads the same on every device that records. Only
 * [PaceRange] is the phone's own.
 */
internal sealed interface RecordingGoal {
    val id: String

    /** From 0.0; 1.0 or more is all of it done. Null where the state has no reading for it. */
    fun progress(state: ActivityRecordingState, now: Instant): Double?

    /** Whether the goal is met at [now]: once its progress is whole, unless the goal says otherwise. */
    fun isMet(state: ActivityRecordingState, now: Instant): Boolean = (progress(state, now) ?: 0.0) >= 1.0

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

    /**
     * [metres] in [seconds]; progress is the distance, [aheadSeconds] the gap to the plan. Met only
     * when the distance came within the time: 5 km in 40 minutes is not 5 km in 25.
     */
    data class Pace(val metres: Int, val seconds: Int) : RecordingGoal {
        override val id get() = "pace:$metres:$seconds"
        override fun progress(state: ActivityRecordingState, now: Instant): Double? =
            state.liveDistanceMeters.takeIf { it > 0.0 }?.div(metres)

        override fun isMet(state: ActivityRecordingState, now: Instant): Boolean =
            state.liveDistanceMeters >= metres && state.movingDuration(now).seconds <= seconds

        fun aheadSeconds(state: ActivityRecordingState, now: Instant): Int? =
            state.liveDistanceMeters.takeIf { it > 0.0 }
                ?.let { (it * seconds / metres - state.movingDuration(now).seconds).toInt() }
    }

    /**
     * [rounds] of [workSeconds] hard then [restSeconds] easy, on [intervalClock]: an easy part runs on while
     * the runner stands, which auto-idle would not count. The last rest is not run.
     */
    data class Interval(val workSeconds: Int, val restSeconds: Int, val rounds: Int) : RecordingGoal {
        override val id get() = "interval:$workSeconds:$restSeconds:$rounds"
        val totalSeconds get() = (workSeconds + restSeconds) * rounds - restSeconds
        override fun progress(state: ActivityRecordingState, now: Instant): Double =
            state.intervalClock(now).seconds.toDouble() / totalSeconds

        /** Where [clockSeconds] falls: whether it is a hard part, which round, and the seconds left in it. */
        fun phaseAt(clockSeconds: Long): Phase {
            if (clockSeconds >= totalSeconds) return Phase(false, rounds, 0, true)
            val cycle = workSeconds + restSeconds
            val round = (clockSeconds / cycle).toInt()
            val into = (clockSeconds % cycle).toInt()
            return if (into < workSeconds) Phase(true, round + 1, workSeconds - into, false)
            else Phase(false, round + 1, cycle - into, false)
        }

        data class Phase(val work: Boolean, val round: Int, val remainingSeconds: Int, val done: Boolean)
    }

    /**
     * Stay between [lowerBpm] and [upperBpm] (heart rate zone [zone]); the bounds are fixed when the goal is chosen.
     * Not met or missed: the saved workout's time in the zone says how it went.
     */
    data class Zone(val zone: Int, val lowerBpm: Int, val upperBpm: Int) : RecordingGoal {
        override val id get() = "zone:$zone:$lowerBpm:$upperBpm"
        override fun progress(state: ActivityRecordingState, now: Instant): Double? = null
        override fun isMet(state: ActivityRecordingState, now: Instant): Boolean = false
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
            if (parts[0] == "range") return PaceRange.parse(parts)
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

/** Elapsed time less the user's own pauses: an interval's clock, which auto-idle and rests do not stop. */
internal fun ActivityRecordingState.intervalClock(now: Instant): Duration {
    // The elapsed time already ends where an open pause began; only a recording finished while
    // paused still holds that pause, up to its end, as in movingDuration.
    val openPauseMillis = pausedStartedAt
        ?.takeIf { status == ActivityRecordingStatus.PAUSED }
        ?.let { Duration.between(it, endTime ?: it).toMillis().coerceAtLeast(0L) }
        ?: 0L
    return Duration.ofMillis((elapsedDuration(now).toMillis() - totalPausedMillis - openPauseMillis).coerceAtLeast(0L))
}

/** Percent of [goal] done, 0 to 100, for the screen; null without a goal or a reading. */
internal fun ActivityRecordingState.goalPercent(now: Instant): Int? =
    activeGoal?.progress(this, now)?.let { (it * 100).toInt().coerceIn(0, 100) }

/**
 * The goal as a note for the saved workout, in the words the watch writes: "Goal 30 min, reached". A zone goal
 * has no verdict ("Goal stay in zone 2"): the detail screen reads its time in the zone. Null without a goal, and
 * for a plan, which the workout links to.
 */
internal fun ActivityRecordingState.goalNote(end: Instant): String? {
    val what = when (val goal = activeGoal) {
        is RecordingGoal.Time -> "${goal.seconds / 60} min"
        is RecordingGoal.Distance -> "${goal.metres / 1000} km"
        is RecordingGoal.Calories -> "${goal.kcal} kcal"
        is RecordingGoal.Zone -> return "Goal stay in zone ${goal.zone}"
        is PaceRange -> return "Goal pace range ${goal.rangeLabel()}"
        is RecordingGoal.Pace -> "${goal.metres / 1000} km in ${goal.seconds / 60} min"
        is RecordingGoal.Interval -> "${goal.rounds} x ${goal.workSeconds} s hard, ${goal.restSeconds} s easy"
        is TimedPlan, null -> return null
    }
    return "Goal $what, ${if (goalReached(end)) "reached" else "not reached"}"
}

/** The notes typed before the recording, then the goal's note, a blank line between. */
internal fun notesWithGoal(notes: String, goalNote: String?): String =
    listOfNotNull(notes.trim().takeIf { it.isNotEmpty() }, goalNote).joinToString("\n\n")

/** True once the goal was met: when it was ([ActivityRecordingState.goalReachedAt]) or is now. */
internal fun ActivityRecordingState.goalReached(now: Instant): Boolean =
    goalReachedAt != null || activeGoal?.isMet(this, now) == true
