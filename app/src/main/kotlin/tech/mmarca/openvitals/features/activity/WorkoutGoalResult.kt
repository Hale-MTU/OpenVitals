package tech.mmarca.openvitals.features.activity

import java.time.Duration

/**
 * What a workout's note says about the goal set before the start ("Goal 30 min, reached"), in the
 * words OpenWatch's watch and OpenVitals' own recording write. A zone goal is read by the time spent
 * in the zone ([zoneSharePercent]), so its note may leave the "reached" out; [reached] is then false.
 */
internal data class WorkoutGoalResult(val kind: Kind, val target: Int, val reached: Boolean, val extra: Int = 0) {
    enum class Kind { TIME_MINUTES, DISTANCE_KM, CALORIES, ZONE, INTERVAL, PACE }

    companion object {
        private val NOTE = Regex("""Goal (\d+) min, (reached|not reached)|Goal (\d+) km, (reached|not reached)|Goal (\d+) kcal, (reached|not reached)|Goal stay in zone (\d)(?:, (reached|not reached))?|Goal (\d+) x (\d+) s hard, (\d+) s easy, (reached|not reached)|Goal (\d+) km in (\d+) min, (reached|not reached)""")

        /** Null for no goal sentence, or one whose numbers do not fit: a note is anyone's text. */
        fun parse(notes: String?): WorkoutGoalResult? {
            val m = NOTE.find(notes ?: return null) ?: return null
            val g = m.groupValues
            fun number(group: Int): Int? = g[group].toIntOrNull()
            return when {
                g[1].isNotEmpty() -> number(1)?.let { WorkoutGoalResult(Kind.TIME_MINUTES, it, g[2] == "reached") }
                g[3].isNotEmpty() -> number(3)?.let { WorkoutGoalResult(Kind.DISTANCE_KM, it, g[4] == "reached") }
                g[5].isNotEmpty() -> number(5)?.let { WorkoutGoalResult(Kind.CALORIES, it, g[6] == "reached") }
                g[7].isNotEmpty() -> number(7)?.let { WorkoutGoalResult(Kind.ZONE, it, g[8] == "reached") }
                g[13].isNotEmpty() -> {
                    val km = number(13) ?: return null
                    val minutes = number(14) ?: return null
                    WorkoutGoalResult(Kind.PACE, km, g[15] == "reached", extra = minutes)
                }
                else -> {
                    val rounds = number(9) ?: return null
                    val seconds = number(10) ?: return null
                    WorkoutGoalResult(Kind.INTERVAL, rounds, g[12] == "reached", extra = seconds)
                }
            }
        }
    }
}

/** The share of the workout's time spent in [zone] (1 to 5), in percent; null without zone time. */
internal fun zoneSharePercent(zones: ActivityHeartRateZoneTime?, zone: Int): Int? {
    val durations = zones?.durations ?: return null
    val total = durations.fold(Duration.ZERO, Duration::plus).toMillis()
    val inZone = durations.getOrNull(zone - 1)?.toMillis() ?: return null
    return if (total > 0) (inZone * 100 / total).toInt() else null
}
