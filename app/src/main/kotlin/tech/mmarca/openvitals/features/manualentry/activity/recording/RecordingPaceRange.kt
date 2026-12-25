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

    /**
     * Null where the last two points do not give a pace to judge: inexact, across a gap or a pause, or followed
     * by a stop. Measured on GPS time, as the phone's clock may be seconds off; only the end of the user's own
     * pause is on the phone's.
     */
    fun band(state: ActivityRecordingState): PaceBand? {
        if (state.status != ActivityRecordingStatus.RECORDING) return null
        if (state.recordingKind != ActivityRecordingKind.GPS_ROUTE || state.gpsStatus != ActivityGpsStatus.FIX) return null
        val fix = state.lastLocationTime ?: return null
        val (previous, last) = state.points.takeLast(2).takeIf { it.size == 2 } ?: return null
        if (!previous.isExact() || !last.isExact()) return null
        if (state.routeBreakIndexes.lastOrNull() == state.points.lastIndex) return null
        if (state.pauseIntervals.lastOrNull()?.endTime?.let { previous.time < it } == true) return null
        val leg = Duration.between(previous.time, last.time)
        if (leg.toMillis() !in 1..MaxPaceLegSeconds * 1_000) return null
        // Standing stores no point, so the last pace would stay. The next one is due after about as long as this one took.
        if (Duration.between(last.time, fix) > maxOf(leg.multipliedBy(2), Duration.ofSeconds(PaceSettleSeconds))) return null
        // Not the effective speed: that is zero between two points further apart than the idle timeout.
        val speed = state.currentSpeedMetersPerSecond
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

/** A fix comes every second; a longer wait for one is a gap. */
private const val MaxPaceFixGapSeconds = 5L

/** A point every 50 m, the widest recording interval, down to 20 minutes a kilometer. */
private const val MaxPaceLegSeconds = 60L

/** How long the pace must stay outside the range before a cue. */
private const val PaceSettleSeconds = 10L

/** One cue when the pace has been outside the range for [PaceSettleSeconds], and the next only once it was back inside or crossed over. */
internal class PaceRangeCues {
    /** The side the legs since [since] are on. */
    private var outside: PaceBand? = null
    private var since: Instant? = null

    /** The side last cued, until a leg inside the range or on the other side. */
    private var cued: PaceBand? = null

    /** The last fix without a pace, or after a gap. A leg that began before it says nothing about the pace now. */
    private var interruptedAt: Instant? = null
    private var lastFix: Instant? = null

    /** A new recording. */
    fun reset() {
        backInside()
        interruptedAt = null
        lastFix = null
    }

    private fun backInside() {
        outside = null
        cued = null
    }

    fun observe(goal: PaceRange, state: ActivityRecordingState): RecordingGoalCue? {
        val fix = state.lastLocationTime ?: return null
        val gap = lastFix?.let { Duration.between(it, fix).seconds > MaxPaceFixGapSeconds } == true
        lastFix = fix
        val band = goal.band(state)
        if (band == null || gap) {
            outside = null
            interruptedAt = fix
            return null
        }
        val (legStart, legEnd) = state.points.takeLast(2).map { it.time }
        if (interruptedAt?.isAfter(legStart) == true) return null
        if (band == PaceBand.INSIDE) {
            backInside()
            return null
        }
        if (band != outside) {
            if (outside != null) cued = null
            outside = band
            since = legStart
        }
        if (cued == band || Duration.between(since, legEnd).seconds < PaceSettleSeconds) return null
        cued = band
        return if (band == PaceBand.FAST) RecordingGoalCue.PACE_FAST else RecordingGoalCue.PACE_SLOW
    }
}
