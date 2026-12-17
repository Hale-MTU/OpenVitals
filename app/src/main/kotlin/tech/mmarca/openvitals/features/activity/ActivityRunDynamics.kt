package tech.mmarca.openvitals.features.activity

import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.healthcalculations.insights.DynamicsSummary
import tech.mmarca.healthcalculations.insights.RunningDynamics
import tech.mmarca.openvitals.data.repository.contract.RunDynamicsRepository

/**
 * A run's dynamics from the watch's motion sensors (OpenWatch, over OpenLink): its minutes, its
 * summary, and the mean of the summaries of the runs before it in [BASELINE] (null with fewer
 * than [MIN_BASELINE_RUNS]), so the card can say how this run compares with the usual one.
 */
internal data class ActivityRunDynamics(
    val minutes: List<DynamicsMinute>,
    val summary: DynamicsSummary,
    val usual: DynamicsSummary?,
    val usualRuns: Int,
) {
    /** Whether the minutes draw the cadence over the session: enough for a line, and for at least half of its minutes. */
    fun chartsCadence(sessionStart: Instant, sessionEnd: Instant): Boolean {
        val points = runDynamicsPoints(minutes, RunDynamicsFigure.CADENCE, sessionEnd).size
        return points >= MIN_CHART_POINTS && points * 2 >= Duration.between(sessionStart, sessionEnd).toMinutes()
    }

    companion object {
        val BASELINE: Duration = Duration.ofDays(90)
        const val MIN_BASELINE_RUNS = 3

        /** Fewer minutes than this draw no line. */
        const val MIN_CHART_POINTS = 2
    }
}

/**
 * Null when no run's dynamics match the session that started at [sessionStart]. Minutes from [sessionEnd] on are
 * left out of the card and the charts alike: a session trimmed after the watch stopped is the trimmed one.
 */
internal suspend fun loadActivityRunDynamics(
    repository: RunDynamicsRepository,
    sessionStart: Instant,
    sessionEnd: Instant,
): ActivityRunDynamics? {
    val minutes = repository.minutesOf(sessionStart).filter { it.minuteStart.isBefore(sessionEnd) }
    val summary = RunningDynamics.summarize(minutes) ?: return null
    val earlier = repository
        .runsBetween(sessionStart.minus(ActivityRunDynamics.BASELINE), sessionStart.minusSeconds(RunDynamicsRepository.MATCH_SECONDS))
        .values.mapNotNull(RunningDynamics::summarize)
    return ActivityRunDynamics(
        minutes = minutes,
        summary = summary,
        usual = earlier.takeIf { it.size >= ActivityRunDynamics.MIN_BASELINE_RUNS }?.let(::meanOf),
        usualRuns = earlier.size,
    )
}

/** The plain mean of the runs' summaries, each run counting once; a figure no run has stays null. */
internal fun meanOf(runs: List<DynamicsSummary>): DynamicsSummary {
    fun mean(value: (DynamicsSummary) -> Double?): Double? = runs.mapNotNull(value).takeIf { it.isNotEmpty() }?.average()
    return DynamicsSummary(
        minutes = runs.sumOf { it.minutes } / runs.size,
        steps = runs.sumOf { it.steps } / runs.size,
        cadenceSpm = mean { it.cadenceSpm }!!,
        stepTimeCvPercent = mean { it.stepTimeCvPercent }!!,
        contactMs = mean { it.contactMs },
        flightMs = mean { it.flightMs },
        impactG = mean { it.impactG }!!,
        swingDeg = mean { it.swingDeg },
        forearmTiltDeg = mean { it.forearmTiltDeg },
        impactAsymmetryPercent = mean { it.impactAsymmetryPercent },
        contactAsymmetryPercent = mean { it.contactAsymmetryPercent },
    )
}
