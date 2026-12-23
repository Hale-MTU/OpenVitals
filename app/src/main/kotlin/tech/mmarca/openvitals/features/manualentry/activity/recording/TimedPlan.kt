package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.health.connect.client.records.ExerciseSegment
import java.time.Duration
import java.time.Instant
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.ActivityExerciseSegmentWrite
import tech.mmarca.openvitals.features.workoutplans.durationText

/**
 * A workout plan of timed steps over a GPS or timed recording: each step and then its rest, one after the other
 * on [intervalClock]. Where it stands follows from the clock, so there is no cursor to keep, unlike the plan of
 * a set-based recording ([currentPlanStep]).
 */
internal data class TimedPlan(val steps: List<ActivityPlanRunStep>) : RecordingGoal {
    override val id get() = "plan"

    /** A step or the rest after it; [endSecond] is on the plan's clock. */
    data class Part(val stepIndex: Int, val step: ActivityPlanRunStep, val isRest: Boolean, val seconds: Long, val endSecond: Long)

    val parts: List<Part> = buildList {
        var second = 0L
        steps.forEachIndexed { index, step ->
            listOf(false to step.goalValue, true to step.restSeconds).forEach { (isRest, seconds) ->
                if (seconds > 0L) {
                    second += seconds
                    add(Part(index, step, isRest, seconds, second))
                }
            }
        }
    }

    /** What runs at [clockSeconds]; null once the plan is over. */
    fun partAt(clockSeconds: Long): Part? = parts.firstOrNull { clockSeconds < it.endSecond }

    override fun progress(state: ActivityRecordingState, now: Instant): Double =
        state.intervalClock(now).seconds.toDouble() / parts.last().endSecond
}

/** The plan of timed steps this recording runs, if any. */
internal val ActivityRecordingState.timedPlan: TimedPlan?
    get() = planSteps.takeIf { it.isNotEmpty() && recordingKind != ActivityRecordingKind.REPETITION }?.let(::TimedPlan)

/** What this recording works toward: the timed plan it runs, or the goal set before the start. */
internal val ActivityRecordingState.activeGoal: RecordingGoal?
    get() = timedPlan ?: RecordingGoal.fromId(goal)

/** The timed plan's steps and rests as they ran until [end], with the pauses between them, for the saved workout. */
internal fun ActivityRecordingState.timedPlanSegments(end: Instant): List<ActivityExerciseSegmentWrite> {
    val plan = timedPlan ?: return emptyList()
    var at = startTime ?: return emptyList()
    val pauses = (pauseIntervals + listOfNotNull(pausedStartedAt?.toPauseInterval(end))).sortedBy { it.startTime }
    return buildList {
        fun fill(until: Instant, type: Int, weightKg: Double? = null) {
            if (at.isBefore(until)) add(ActivityExerciseSegmentWrite(at, until, type, weightKg = weightKg))
            at = maxOf(at, until)
        }
        val waiting = ArrayDeque(pauses)
        for (part in plan.parts) {
            val type = if (part.isRest) ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST else part.step.segmentType
            val weightKg = part.step.weightKg.takeUnless { part.isRest }
            var partEnd = at.plusSeconds(part.seconds)
            while (waiting.firstOrNull()?.startTime?.isBefore(partEnd) == true) {
                val pause = waiting.removeFirst()
                fill(pause.startTime, type, weightKg)
                fill(pause.endTime, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE)
                // The clock stood still through the pause.
                partEnd = partEnd.plus(Duration.between(pause.startTime, pause.endTime))
            }
            fill(minOf(partEnd, end), type, weightKg)
            if (!at.isBefore(end)) return@buildList
        }
        // After the plan the recording goes on until the user finishes it.
        waiting.forEach { pause -> add(ActivityExerciseSegmentWrite(pause.startTime, pause.endTime, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE)) }
    }
}

/** The step or rest that runs, the time left in it and what comes next. */
@Composable
internal fun TimedPlanStatus(plan: TimedPlan, state: ActivityRecordingState, now: Instant, modifier: Modifier = Modifier) {
    val clock = state.intervalClock(now).seconds
    val part = plan.partAt(clock)
    Column(modifier = modifier) {
        if (part == null) {
            Text(
                text = stringResource(R.string.activity_recording_plan_complete),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            return@Column
        }
        Text(
            text = planProgressText(part.step, part.stepIndex + 1, plan.steps.size),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "${part.label()} · ${DateUtils.formatElapsedTime(part.endSecond - clock)}",
            style = MaterialTheme.typography.headlineLarge,
            color = if (part.isRest) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        )
        plan.partAt(part.endSecond)?.let { next ->
            Text(
                text = stringResource(R.string.activity_recording_plan_next, "${next.label()} · ${durationText(next.seconds)}"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TimedPlan.Part.label(): String =
    if (isRest) stringResource(R.string.activity_recording_plan_rest) else step.displayLabel()
