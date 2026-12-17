package tech.mmarca.openvitals.features.activity

import kotlin.math.abs

/**
 * The figures OpenWatch's watch writes into a workout's notes in plain English ("Heart rate avg 150,
 * max 177 bpm. TRIMP 63. Best km 10 at 4:46/km. Decoupling 0.8%"), read back so the screen shows
 * them as figures. A part the note leaves out, or words it changes, read as null; nothing throws:
 * notes are free text, so every number is bounded.
 */
internal data class WatchWorkoutFigures(
    val maxHeartRateBpm: Int? = null,
    val trimp: Int? = null,
    val estimatedPowerWatts: Int? = null,
    val strideMeters: Double? = null,
    val bestKm: Int? = null,
    val bestKmPaceSeconds: Int? = null,
    /** Seconds per kilometre the second half was faster (below zero) or slower (above) than the first. */
    val secondHalfDeltaSeconds: Int? = null,
    val decouplingPercent: Double? = null,
    val sweatLossMl: Int? = null,
) {
    val isEmpty: Boolean get() = this == WatchWorkoutFigures()

    /**
     * The decoupling, where it says something of the heart: null when the halves' paces lie more than
     * [PACE_EVEN_PERCENT] apart, as for the insights ([heartRateDriftPercent]), since then it is the
     * pace that moved. [averagePaceSecondsPerKm] is the workout's; without it there is nothing to judge by.
     */
    fun evenPaceDecouplingPercent(averagePaceSecondsPerKm: Double?): Double? {
        val delta = secondHalfDeltaSeconds ?: return null
        val pace = averagePaceSecondsPerKm?.takeIf { it > 0.0 } ?: return null
        return decouplingPercent.takeIf { abs(delta) / pace * 100.0 <= PACE_EVEN_PERCENT }
    }

    companion object {
        private val MAX_HR = Regex("""Heart rate avg \d+, max (\d+) bpm""")
        private val TRIMP = Regex("""TRIMP (\d+)""")
        private val POWER = Regex("""Power (\d+) W \(estimated""")
        private val STRIDE = Regex("""Stride (\d+(?:\.\d+)?) m""")
        private val BEST_KM = Regex("""Best km (\d{1,4}) at (\d{1,3}):(\d{2})/km""")
        private val HALF = Regex("""Second half (faster|slower) by (\d{1,4}) s/km|Second half at the same pace""")
        private val DECOUPLING = Regex("""Decoupling (-?\d+(?:\.\d+)?)%""")
        private val SWEAT = Regex("""Sweat loss (\d+) ml""")

        fun parse(notes: String?): WatchWorkoutFigures? {
            if (notes.isNullOrBlank()) return null
            val best = BEST_KM.find(notes)
            val half = HALF.find(notes)
            return WatchWorkoutFigures(
                maxHeartRateBpm = MAX_HR.find(notes)?.groupValues?.get(1)?.toIntOrNull(),
                trimp = TRIMP.find(notes)?.groupValues?.get(1)?.toIntOrNull(),
                estimatedPowerWatts = POWER.find(notes)?.groupValues?.get(1)?.toIntOrNull(),
                strideMeters = STRIDE.find(notes)?.groupValues?.get(1)?.toDoubleOrNull(),
                bestKm = best?.groupValues?.get(1)?.toIntOrNull(),
                bestKmPaceSeconds = best?.let { it.groupValues[2].toInt() * 60 + it.groupValues[3].toInt() },
                secondHalfDeltaSeconds = half?.let {
                    when (it.groupValues[1]) {
                        "faster" -> -it.groupValues[2].toInt()
                        "slower" -> it.groupValues[2].toInt()
                        else -> 0
                    }
                },
                decouplingPercent = DECOUPLING.find(notes)?.groupValues?.get(1)?.toDoubleOrNull(),
                sweatLossMl = SWEAT.find(notes)?.groupValues?.get(1)?.toIntOrNull(),
            ).takeUnless { it.isEmpty }
        }
    }
}
