package tech.mmarca.openvitals.data.repository.contract

import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.openlink.OpenLinkRunDynamics

/**
 * The runs' dynamics OpenWatch worked out from a watch's motion sensors, kept here since Health
 * Connect has no record type for them. A run is joined to its exercise session by its start.
 */
interface RunDynamicsRepository {
    /** Keeps the runs as they came; a minute that came before is replaced. */
    suspend fun store(runs: List<OpenLinkRunDynamics>)

    /** The minutes of the run that started at [sessionStart], give or take [MATCH_SECONDS]; empty for none. */
    suspend fun minutesOf(sessionStart: Instant): List<DynamicsMinute>

    /** The minutes of each run that started in [from, until), keyed by the run's start, oldest first. */
    suspend fun runsBetween(from: Instant, until: Instant): Map<Instant, List<DynamicsMinute>>

    companion object {
        /** How far back each read from OpenWatch reaches: as far as OpenWatch keeps them for apps. */
        val READ_BACK: Duration = Duration.ofDays(90)

        /** A watch's workout and its Health Connect session may differ by a second's rounding. */
        const val MATCH_SECONDS = 5L
    }
}
