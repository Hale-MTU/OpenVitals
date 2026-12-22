package tech.mmarca.openvitals.features.manualentry.activity.recording

import java.time.Duration
import java.time.Instant
import java.util.Locale
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.R

/** Where the current pace is; [label] is what the screen says about it. */
internal enum class PaceBand(val label: Int) {
    FAST(R.string.pace_slow_down),
    SLOW(R.string.pace_speed_up),
    INSIDE(R.string.pace_in_range),
}

/**
 * Stay between [fast] and [slow], in seconds per kilometer, or per mile with [miles]. Not met or
 * missed, as a heart rate zone is not.
 */
internal data class PaceRange(val fast: Int, val slow: Int, val miles: Boolean) : RecordingGoal {
    override val id get() = "range:$fast:$slow:${if (miles) "mi" else "km"}"
    private val unitMeters get() = if (miles) MetersPerMile else 1000.0
    private val unit get() = if (miles) "min/mi" else "min/km"

    fun label(seconds: Int) = "${paceTime(seconds)} $unit"
    fun rangeLabel() = "${paceTime(fast)}–${label(slow)}"
    private fun paceTime(seconds: Int) = String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)

    override fun progress(state: ActivityRecordingState, now: Instant): Double? = null

    /** Null where the last two fixes do not give a pace to judge: old, inexact, or across a gap or a pause. */
    fun band(state: ActivityRecordingState, now: Instant): PaceBand? {
        if (state.recordingKind != ActivityRecordingKind.GPS_ROUTE || state.gpsStatus != ActivityGpsStatus.FIX) return null
        val (previous, last) = state.points.takeLast(2).takeIf { it.size == 2 } ?: return null
        if (!previous.isExact() || !last.isExact()) return null
        if (state.routeBreakIndexes.lastOrNull() == state.points.lastIndex) return null
        if (state.pauseIntervals.lastOrNull()?.endTime?.let { previous.time < it } == true) return null
        // The recorder takes a fix a little ahead of the phone clock, so the age may be negative.
        if (Duration.between(last.time, now).toMillis() !in -MaxLocationFutureSkewSeconds * 1_000..MaxPaceFixGapMillis) return null
        if (Duration.between(previous.time, last.time).toMillis() !in 1..MaxPaceFixGapMillis) return null
        val speed = state.effectiveCurrentSpeedMetersPerSecond(now)
        if (!speed.isFinite() || speed <= 0 || speed > MaxPlausibleSpeedMetersPerSecond) return null
        return when {
            speed > unitMeters / fast -> PaceBand.FAST
            speed < unitMeters / slow -> PaceBand.SLOW
            else -> PaceBand.INSIDE
        }
    }

    companion object {
        const val Step = 5
        const val Min = 60
        const val Max = 1800

        fun parse(parts: List<String>): PaceRange? {
            if (parts.size != 4 || parts.last() !in listOf("km", "mi")) return null
            val fast = parts[1].toIntOrNull() ?: return null
            val slow = parts[2].toIntOrNull() ?: return null
            if (fast !in Min..Max || slow !in Min..Max || slow - fast < Step) return null
            return PaceRange(fast, slow, parts.last() == "mi")
        }
    }
}

private fun ExerciseRoutePoint.isExact() = (horizontalAccuracyMeters ?: 0.0) in 0.01..MaxPaceAccuracyMeters

private const val MaxPaceAccuracyMeters = 30.0

/** As long as the recorder waits before it calls GPS lost: at the widest recording interval, 50 m, a point is up to that far from the last. */
private const val MaxPaceFixGapMillis = 30_000L

/** How long the pace must stay outside the range before a cue. */
private const val PaceSettleSeconds = 10L

/**
 * One cue for each time the pace leaves the range, after [PaceSettleSeconds] of new fixes outside it.
 * The coach ticks once a second whether or not a fix came, so a repeated one is not counted.
 */
internal class PaceRangeCues {
    private var last: Instant? = null
    private var band: PaceBand? = null
    private var since: Instant? = null
    private var alerted = false

    fun reset() {
        last = null
        band = null
        since = null
        alerted = false
    }

    fun observe(goal: PaceRange, state: ActivityRecordingState, now: Instant): RecordingGoalCue? {
        val next = goal.band(state, now)
        if (next == null || next == PaceBand.INSIDE) {
            reset()
            return null
        }
        val time = state.points.last().time
        val prior = last
        if (prior == time) return null
        if (prior == null || band != next || Duration.between(prior, time).toMillis() !in 1..MaxPaceFixGapMillis ||
            state.pauseIntervals.lastOrNull()?.endTime?.let { prior < it } == true
        ) {
            since = time
            band = next
            alerted = false
        }
        last = time
        if (alerted || Duration.between(requireNotNull(since), time).seconds < PaceSettleSeconds) return null
        alerted = true
        return if (next == PaceBand.FAST) RecordingGoalCue.PACE_FAST else RecordingGoalCue.PACE_SLOW
    }
}
