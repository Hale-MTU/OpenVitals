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

    /** Heart rate rose by [WorkoutInsight.value] % at the same pace from the first half to the second (aerobic decoupling). */
    HEART_RATE_DRIFT,

    /** Heart rate held at the same pace, decoupling under [DRIFT_STEADY_PERCENT] %. */
    HEART_RATE_STEADY,

    /** A run's step rate, [WorkoutInsight.value] steps a minute, is under the usual range for easy running. */
    CADENCE_LOW,

    /** The fastest split was [WorkoutInsight.value] % faster than the mean. */
    BEST_SPLIT,

    /** The splits' paces vary by [WorkoutInsight.value] % around their mean. */
    PACE_UNEVEN,

    /** Left and right impact differ by [WorkoutInsight.value] %. */
    IMPACT_ASYMMETRY,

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
private const val DRIFT_HIGH_PERCENT = 5.0
private const val DRIFT_STEADY_PERCENT = 3.0
private const val CADENCE_LOW_SPM = 160.0
private const val BEST_SPLIT_PERCENT = 6.0
private const val PACE_UNEVEN_PERCENT = 6.0
private const val ASYMMETRY_PERCENT = 5.0

private fun measuredPaces(splits: ActivitySplits): List<Double> =
    if (splits.source == SplitSource.ESTIMATED) emptyList()
    else splits.splits.filterNot { it.isPartial }.mapNotNull { it.paceSecondsPerMeter }.filter { it.isFinite() && it > 0.0 }

/**
 * Pace-to-heart-rate decoupling in percent, as trainers read it (Friel's Pa:Hr): how much less speed each
 * beat bought in the second half than in the first. Positive is the heart working harder for the same
 * speed. Null without enough splits that carry both, or where the pace itself changed by more than the
 * drift would, since then it is the pace and not the heart that moved.
 */
internal fun heartRateDriftPercent(splits: ActivitySplits): Double? {
    if (splits.source == SplitSource.ESTIMATED) return null
    val rows = splits.splits.filterNot { it.isPartial }.mapNotNull { split ->
        val pace = split.paceSecondsPerMeter?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
        val bpm = split.averageHeartRateBpm?.takeIf { it > 0.0 } ?: return@mapNotNull null
        (1.0 / pace) / bpm
    }
    if (rows.size < MIN_SPLITS) return null
    val half = rows.size / 2
    val first = rows.take(half).average()
    val second = rows.takeLast(half).average()
    return (first - second) / first * 100.0
}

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
    runCadenceSpm: Double? = null,
    impactAsymmetryPercent: Double? = null,
    limit: Int = 5,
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

    heartRateDriftPercent(splits)?.let { drift ->
        when {
            drift >= DRIFT_HIGH_PERCENT -> found += WorkoutInsight(WorkoutInsightKind.HEART_RATE_DRIFT, drift)
            drift <= DRIFT_STEADY_PERCENT -> found += WorkoutInsight(WorkoutInsightKind.HEART_RATE_STEADY, drift)
        }
    }

    val paces = measuredPaces(splits)
    if (paces.size >= MIN_SPLITS) {
        val mean = paces.average()
        val spread = kotlin.math.sqrt(paces.sumOf { (it - mean) * (it - mean) } / paces.size) / mean * 100.0
        val best = (mean - paces.min()) / mean * 100.0
        when {
            best >= BEST_SPLIT_PERCENT -> found += WorkoutInsight(WorkoutInsightKind.BEST_SPLIT, best)
            spread >= PACE_UNEVEN_PERCENT -> found += WorkoutInsight(WorkoutInsightKind.PACE_UNEVEN, spread)
        }
    }

    impactAsymmetryPercent?.takeIf { it > ASYMMETRY_PERCENT }?.let {
        found += WorkoutInsight(WorkoutInsightKind.IMPACT_ASYMMETRY, it)
    }

    runCadenceSpm?.takeIf { it in 100.0..CADENCE_LOW_SPM }?.let {
        found += WorkoutInsight(WorkoutInsightKind.CADENCE_LOW, it)
    }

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
