package tech.mmarca.openvitals.features.activity

import java.time.Duration
import kotlin.math.abs
import tech.mmarca.healthcalculations.insights.ActivitySplit
import tech.mmarca.healthcalculations.insights.ActivitySplits
import tech.mmarca.healthcalculations.insights.RunAnalysis
import tech.mmarca.healthcalculations.insights.RunAnalyzer
import tech.mmarca.healthcalculations.insights.SplitSource

/**
 * What a workout's own data says, as a few plain observations with one thing to try each. The
 * rules are deliberately few and plain: they read what the workout recorded and say nothing
 * the data cannot back. [WorkoutInsight.value] is the number the sentence quotes, in percent where it is a share.
 * The pacing figures are the library's ([RunAnalyzer]); only the thresholds and the words are the app's.
 */
internal enum class WorkoutInsightKind {
    /** The second half was slower than the first by [WorkoutInsight.value] %. */
    PACE_FADED,

    /** The second half was faster than the first by [WorkoutInsight.value] %. */
    PACE_NEGATIVE_SPLIT,

    /** Halves within [PACE_EVEN_PERCENT] of each other, and no stretch that stood out. */
    PACE_EVEN,

    /** Most of the time ([WorkoutInsight.value] %) in the two easiest heart rate zones. */
    ZONES_EASY,

    /** A large share ([WorkoutInsight.value] %) in the middle zone, neither easy nor hard. */
    ZONES_MIDDLE,

    /** A large share ([WorkoutInsight.value] %) in the two hardest zones. */
    ZONES_HARD,

    /** Heart rate rose by [WorkoutInsight.value] % against an even pace from the first half to the second (aerobic decoupling). */
    HEART_RATE_DRIFT,

    /** Heart rate held at an even pace: decoupling within [DRIFT_STEADY_PERCENT] % either way. */
    HEART_RATE_STEADY,

    /** A run's step rate, [WorkoutInsight.value] steps a minute, is under the usual range for easy running. */
    CADENCE_LOW,

    /** The fastest split was [WorkoutInsight.value] % faster than the run's average pace. */
    BEST_SPLIT,

    /** The splits' speeds vary by [WorkoutInsight.value] % around their mean. */
    PACE_UNEVEN,

    /** Left and right impact differ by [WorkoutInsight.value] %. */
    IMPACT_ASYMMETRY,

    /** Faster than usual at no higher heart rate. */
    FITNESS_UP,

    /** Slower than usual at a higher heart rate. */
    FATIGUE_SIGN,
}

internal data class WorkoutInsight(val kind: WorkoutInsightKind, val value: Double? = null)

/** Fewer whole splits make halves of one or two stretches, which a single hill decides. */
private const val MIN_SPLITS = 4
private const val PACE_FADE_PERCENT = 5.0
private const val PACE_NEGATIVE_PERCENT = 3.0
internal const val PACE_EVEN_PERCENT = 3.0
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

/**
 * Whole splits further than this share from their median distance are not like stretches: an
 * interval session's laps (reps, recoveries, a warm-up) are averaged as if they were.
 */
private const val SPLIT_SIZE_TOLERANCE = 0.1

/** The splits that carry a pace and are not the short remainder. */
private fun ActivitySplits.whole(): List<ActivitySplit> =
    splits.filter { !it.isPartial && it.paceSecondsPerMeter != null }

/**
 * The library's reading of the run's pacing, or null where the splits cannot carry one: too few
 * of them, estimated splits (a flat line nobody measured, its halves the same by construction),
 * or splits of unequal length.
 */
private fun pacingAnalysis(splits: ActivitySplits): RunAnalysis? {
    if (splits.source == SplitSource.ESTIMATED) return null
    val whole = splits.whole()
    if (whole.size < MIN_SPLITS) return null
    val median = whole.map { it.distanceMeters }.sorted()[whole.size / 2]
    if (whole.any { abs(it.distanceMeters - median) > median * SPLIT_SIZE_TOLERANCE }) return null
    return RunAnalyzer.analyze(splits, steps = emptyList(), weightKg = null)
}

/** The second half's pace against the first's, in percent: positive is slower. Null without enough like splits. */
internal fun paceChangePercent(splits: ActivitySplits): Double? {
    val delta = pacingAnalysis(splits)?.secondHalfPaceDeltaSecondsPerKilometer ?: return null
    // The library's halves: the first half of the whole splits; milliseconds per metre are seconds per kilometre.
    val firstHalf = splits.whole().let { it.take(it.size / 2) }
    val firstPace = firstHalf.sumOf { it.elapsedMs } / firstHalf.sumOf { it.distanceMeters }
    return (delta / firstPace * 100.0).takeIf { it.isFinite() }
}

/**
 * Pace-to-heart-rate decoupling in percent (Friel's Pa:Hr, [RunAnalysis.aerobicDecouplingPercent]):
 * how much less speed each beat bought in the second half than in the first. Positive is the heart
 * working harder for the same speed. Null where the pace itself changed by more than [PACE_EVEN_PERCENT],
 * since then it is the pace and not the heart that moved, and without enough splits that carry both.
 */
internal fun heartRateDriftPercent(splits: ActivitySplits): Double? {
    val change = paceChangePercent(splits) ?: return null
    if (abs(change) > PACE_EVEN_PERCENT) return null
    return pacingAnalysis(splits)?.aerobicDecouplingPercent
}

/**
 * The observations to show for a workout, at most [limit], in the order found. [splits] are read
 * for the pacing: pass them for a run only, since the sentences and tips speak of running.
 */
internal fun workoutInsights(
    splits: ActivitySplits,
    zoneTime: ActivityHeartRateZoneTime?,
    comparison: WorkoutComparison?,
    runCadenceSpm: Double? = null,
    impactAsymmetryPercent: Double? = null,
    limit: Int = 5,
): List<WorkoutInsight> {
    val found = mutableListOf<WorkoutInsight>()

    val analysis = pacingAnalysis(splits)
    val change = paceChangePercent(splits)
    val stretch = analysis?.let { stretchInsight(splits, it) }
    when {
        change == null -> Unit
        change >= PACE_FADE_PERCENT -> found += WorkoutInsight(WorkoutInsightKind.PACE_FADED, change)
        change <= -PACE_NEGATIVE_PERCENT -> found += WorkoutInsight(WorkoutInsightKind.PACE_NEGATIVE_SPLIT, -change)
        // Even halves with one stretch far off the rest are not an even run.
        abs(change) <= PACE_EVEN_PERCENT && stretch == null -> found += WorkoutInsight(WorkoutInsightKind.PACE_EVEN)
    }

    zoneInsight(zoneTime)?.let(found::add)

    heartRateDriftPercent(splits)?.let { drift ->
        when {
            drift >= DRIFT_HIGH_PERCENT -> found += WorkoutInsight(WorkoutInsightKind.HEART_RATE_DRIFT, drift)
            abs(drift) <= DRIFT_STEADY_PERCENT -> found += WorkoutInsight(WorkoutInsightKind.HEART_RATE_STEADY, drift)
        }
    }

    stretch?.let(found::add)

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
            val hrNotUp = heartRate.change < WorkoutComparison.NOISE
            when {
                faster && hrNotUp -> found += WorkoutInsight(WorkoutInsightKind.FITNESS_UP, speed.change * 100.0)
                slower && hrUp -> found += WorkoutInsight(WorkoutInsightKind.FATIGUE_SIGN, heartRate.change * 100.0)
            }
        }
    }

    return found.take(limit)
}

/** One stretch far faster than the run's average pace, else a pace that varied from stretch to stretch; null for neither. */
private fun stretchInsight(splits: ActivitySplits, analysis: RunAnalysis): WorkoutInsight? {
    val whole = splits.whole()
    val averagePace = whole.sumOf { it.elapsedMs } / whole.sumOf { it.distanceMeters }
    val bestPace = analysis.bestSplitIndex
        ?.let { index -> analysis.splits.firstOrNull { it.index == index }?.paceSecondsPerKilometer }
    val best = bestPace?.let { (averagePace - it) / averagePace * 100.0 }
    val spread = analysis.paceVariationPercent
    return when {
        best != null && best >= BEST_SPLIT_PERCENT -> WorkoutInsight(WorkoutInsightKind.BEST_SPLIT, best)
        spread != null && spread >= PACE_UNEVEN_PERCENT -> WorkoutInsight(WorkoutInsightKind.PACE_UNEVEN, spread)
        else -> null
    }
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
