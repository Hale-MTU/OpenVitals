package tech.mmarca.openvitals.features.activity

import java.time.Duration

/** What a workout's note says about the goal OpenWatch's watch set before the start ("Goal 30 min, reached"). */
internal data class WorkoutGoalResult(val kind: Kind, val target: Int, val reached: Boolean, val extra: Int = 0) {
    enum class Kind { TIME_MINUTES, DISTANCE_KM, CALORIES, ZONE, INTERVAL, PACE }

    companion object {
        private val NOTE = Regex("""Goal (\d+) min, (reached|not reached)|Goal (\d+) km, (reached|not reached)|Goal (\d+) kcal, (reached|not reached)|Goal stay in zone (\d), (reached|not reached)|Goal (\d+) x (\d+) s hard, (\d+) s easy, (reached|not reached)|Goal (\d+) km in (\d+) min, (reached|not reached)""")

        fun parse(notes: String?): WorkoutGoalResult? {
            val m = NOTE.find(notes ?: return null) ?: return null
            val g = m.groupValues
            return when {
                g[1].isNotEmpty() -> WorkoutGoalResult(Kind.TIME_MINUTES, g[1].toInt(), g[2] == "reached")
                g[3].isNotEmpty() -> WorkoutGoalResult(Kind.DISTANCE_KM, g[3].toInt(), g[4] == "reached")
                g[5].isNotEmpty() -> WorkoutGoalResult(Kind.CALORIES, g[5].toInt(), g[6] == "reached")
                g[7].isNotEmpty() -> WorkoutGoalResult(Kind.ZONE, g[7].toInt(), g[8] == "reached")
                g[13].isNotEmpty() -> WorkoutGoalResult(Kind.PACE, g[13].toInt(), g[15] == "reached", extra = g[14].toInt())
                else -> WorkoutGoalResult(Kind.INTERVAL, g[9].toInt(), g[12] == "reached", extra = g[10].toInt())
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
