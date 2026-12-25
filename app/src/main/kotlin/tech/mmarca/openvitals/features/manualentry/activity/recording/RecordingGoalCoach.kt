package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

/** What the phone tells the user about a goal while recording. */
internal enum class RecordingGoalCue(val pattern: LongArray) {
    /** The goal is met: a long pulse, short ones, a long one. */
    REACHED(longArrayOf(0, 250, 120, 80, 120, 250)),

    /** An interval's hard part begins: two sharp pulses. */
    INTERVAL_WORK(longArrayOf(0, 120, 80, 120)),

    /** An interval's easy part begins: one long pulse. */
    INTERVAL_EASY(longArrayOf(0, 500)),

    /** The heart rate has stayed above the zone: three quick pulses. */
    ZONE_HIGH(longArrayOf(0, 60, 80, 60, 80, 60)),

    /** The heart rate has stayed below the zone: one long pulse. */
    ZONE_LOW(longArrayOf(0, 400)),

    /** The pace has stayed faster than the range: three pulses. */
    PACE_FAST(longArrayOf(0, 100, 100, 100, 100, 100)),

    /** The pace has stayed slower than the range: one long pulse. */
    PACE_SLOW(longArrayOf(0, 550)),
}

/**
 * What a goal set before a recording asks of the phone while it runs: the cue when it is met, a cue at each
 * interval phase or timed plan step, a nudge when the heart rate leaves the zone, and the live energy of a calorie goal. The
 * service ticks it once a second while a recording with a goal runs, since its cues are about time and the
 * state does not emit each second. Its own writes ([publishKcal], [markReached]) emit the state again,
 * which never calls back into it.
 */
internal class RecordingGoalCoach(
    private val estimateKcal: (ActivityRecordingState, Instant) -> Double?,
    private val publishKcal: (Double) -> Unit,
    private val markReached: (Instant) -> Unit,
    private val cue: (RecordingGoalCue) -> Unit,
    /** A timed plan came to this part, or to its end. */
    private val cuePlan: (TimedPlan, TimedPlan.Part?) -> Unit = { _, _ -> },
) {
    private var lastPlanPart: TimedPlan.Part? = null
    private var lastIntervalWork: Boolean? = null
    private val pace = PaceRangeCues()
    private var zoneOutsideSince: Instant? = null
    private var zoneNudged = false

    /** A new recording starts from nothing. */
    fun reset() {
        lastPlanPart = null
        lastIntervalWork = null
        pace.reset()
        zoneOutsideSince = null
        zoneNudged = false
    }

    fun tick(state: ActivityRecordingState, now: Instant) {
        val goal = state.activeGoal ?: return
        // Also while paused: the ten seconds start again after it.
        if (goal is PaceRange) pace.observe(goal, state)?.let(cue)
        if (state.status != ActivityRecordingStatus.RECORDING) return
        if (goal is RecordingGoal.Calories) {
            // Published when the whole kilocalorie moves, so a steady figure writes nothing.
            estimateKcal(state, now)
                ?.takeIf { it.roundToInt() != state.goalKcal?.roundToInt() }
                ?.let(publishKcal)
        }
        // The goal is met once: the time is kept with the state, so a restarted service does not cue again.
        if (state.goalReachedAt == null && goal.isMet(state, now)) {
            markReached(now)
            if (goal is TimedPlan) cuePlan(goal, null) else cue(RecordingGoalCue.REACHED)
        }
        when (goal) {
            is RecordingGoal.Interval -> cueIntervalPhase(goal, state, now)
            is RecordingGoal.Zone -> cueZone(goal, state, now)
            is TimedPlan -> cuePlanPart(goal, state, now)
            else -> Unit
        }
    }

    private fun cueIntervalPhase(goal: RecordingGoal.Interval, state: ActivityRecordingState, now: Instant) {
        val phase = goal.phaseAt(state.intervalClock(now).seconds)
        if (phase.done || lastIntervalWork == phase.work) return
        lastIntervalWork = phase.work
        cue(if (phase.work) RecordingGoalCue.INTERVAL_WORK else RecordingGoalCue.INTERVAL_EASY)
    }

    private fun cuePlanPart(plan: TimedPlan, state: ActivityRecordingState, now: Instant) {
        val part = plan.partAt(state.intervalClock(now).seconds) ?: return
        if (part == lastPlanPart) return
        lastPlanPart = part
        cuePlan(plan, part)
    }

    /** After [ZoneSettle] outside the zone, once, and again only after the rate was back inside. */
    private fun cueZone(goal: RecordingGoal.Zone, state: ActivityRecordingState, now: Instant) {
        val bpm = state.currentHeartRateBpm ?: return
        val high = when {
            bpm > goal.upperBpm -> true
            bpm < goal.lowerBpm -> false
            else -> null
        }
        if (high == null) {
            zoneOutsideSince = null
            zoneNudged = false
            return
        }
        val since = zoneOutsideSince ?: now.also { zoneOutsideSince = it }
        if (zoneNudged || Duration.between(since, now) < ZoneSettle) return
        zoneNudged = true
        cue(if (high) RecordingGoalCue.ZONE_HIGH else RecordingGoalCue.ZONE_LOW)
    }

    private companion object {
        /** Long enough that a rate on the zone's edge does not buzz each time it crosses. */
        val ZoneSettle: Duration = Duration.ofSeconds(15)
    }
}

/** Plays [cue]'s pattern; a phone without a vibrator, or one that refuses, stays silent. */
internal fun Context.vibrate(cue: RecordingGoalCue) {
    runCatching {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator.vibrate(VibrationEffect.createWaveform(cue.pattern, -1))
    }
}
