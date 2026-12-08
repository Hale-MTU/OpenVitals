package tech.mmarca.openvitals.features.activity

import java.time.Duration
import tech.mmarca.healthcalculations.insights.ActivitySplits
import tech.mmarca.healthcalculations.insights.SplitSource

/**
 * What a workout's own data says, as a few plain observations with one thing to try each. The
 * rules are deliberately few and plain: they read what the workout recorded and say nothing
 * the data cannot back. [value] is the number the sentence quotes, in percent where it is a share.
 */
internal enum class WorkoutInsightKind {
    /** The second half was slower than the first by [WorkoutInsight.value] %. */
    PACE_FADED,

    /** The second half was faster than the first by [WorkoutInsight.value] %. */
    PACE_NEGATIVE_SPLIT,

    /** Within [PACE_EVEN_PERCENT] of even. */
    PACE_EVEN,

    /** Most of the time ([WorkoutInsight.value] %) in the two easiest heart rate zones. */
    ZONES_EASY,

    /** A large share ([WorkoutInsight.value] %) in the middle zone, neither easy nor hard. */
    ZONES_MIDDLE,

    /** A large share ([WorkoutInsight.value] %) in the two hardest zones. */
    ZONES_HARD,

    /** Faster than usual at no higher heart rate. */
    FITNESS_UP,

    /** Slower than usual at a higher heart rate. */
    FATIGUE_SIGN,
}

internal data class WorkoutInsight(val kind: WorkoutInsightKind, val value: Double? = null)

private const val MIN_SPLITS = 4
private const val PACE_FADE_PERCENT = 5.0
private const val PACE_NEGATIVE_PERCENT = 3.0
private const val PACE_EVEN_PERCENT = 3.0
private const val EASY_SHARE = 0.7
private const val MIDDLE_SHARE = 0.4
private const val HARD_SHARE = 0.4
private const val ZONE_COUNT = 5

/** The second half's mean pace against the first's, in percent: positive is slower. Null without enough measured splits. */
internal fun paceChangePercent(splits: ActivitySplits): Double? {
    // An estimated split is a flat line nobody measured: its halves are the same by construction.
    if (splits.source == SplitSource.ESTIMATED) return null
    val paces = splits.splits.filterNot { it.isPartial }.mapNotNull { it.paceSecondsPerMeter }.filter { it.isFinite() && it > 0.0 }
    if (paces.size < MIN_SPLITS) return null
    val half = paces.size / 2
    val first = paces.take(half).average()
    val second = paces.takeLast(half).average()
    return (second - first) / first * 100.0
}

/** The observations to show for a workout, at most [limit], the ones with a number first. */
internal fun workoutInsights(
    splits: ActivitySplits,
    zoneTime: ActivityHeartRateZoneTime?,
    comparison: WorkoutComparison?,
    limit: Int = 3,
): List<WorkoutInsight> {
    val found = mutableListOf<WorkoutInsight>()

    paceChangePercent(splits)?.let { change ->
        val pace = when {
            change >= PACE_FADE_PERCENT -> WorkoutInsight(WorkoutInsightKind.PACE_FADED, change)
            change <= -PACE_NEGATIVE_PERCENT -> WorkoutInsight(WorkoutInsightKind.PACE_NEGATIVE_SPLIT, -change)
            kotlin.math.abs(change) <= PACE_EVEN_PERCENT -> WorkoutInsight(WorkoutInsightKind.PACE_EVEN)
            else -> null
        }
        if (pace != null) found += pace
    }

    zoneInsight(zoneTime)?.let(found::add)

    comparison?.let { c ->
        val speed = c.deltas.firstOrNull { it.figure == WorkoutFigure.SPEED }
        val heartRate = c.deltas.firstOrNull { it.figure == WorkoutFigure.HEART_RATE }
        if (speed != null && heartRate != null) {
            val faster = speed.change >= WorkoutComparison.NOISE
            val slower = speed.change <= -WorkoutComparison.NOISE
            val hrUp = heartRate.change >= WorkoutComparison.NOISE
            val hrNotUp = heartRate.change <= WorkoutComparison.NOISE
            when {
                faster && hrNotUp -> found += WorkoutInsight(WorkoutInsightKind.FITNESS_UP, speed.change * 100.0)
                slower && hrUp -> found += WorkoutInsight(WorkoutInsightKind.FATIGUE_SIGN, heartRate.change * 100.0)
            }
        }
    }

    return found.take(limit)
}

private fun zoneInsight(zoneTime: ActivityHeartRateZoneTime?): WorkoutInsight? {
    val durations = zoneTime?.durations?.takeIf { it.size == ZONE_COUNT } ?: return null
    val total = durations.sumOf(Duration::toMillis).toDouble()
    if (total <= 0.0) return null
    fun share(vararg zones: Int) = zones.sumOf { durations[it].toMillis() } / total
    return when {
        share(0, 1) >= EASY_SHARE -> WorkoutInsight(WorkoutInsightKind.ZONES_EASY, share(0, 1) * 100.0)
        share(3, 4) >= HARD_SHARE -> WorkoutInsight(WorkoutInsightKind.ZONES_HARD, share(3, 4) * 100.0)
        share(2) >= MIDDLE_SHARE -> WorkoutInsight(WorkoutInsightKind.ZONES_MIDDLE, share(2) * 100.0)
        else -> null
    }
}
