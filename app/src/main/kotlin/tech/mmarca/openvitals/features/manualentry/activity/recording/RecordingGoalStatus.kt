package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import java.time.Instant
import kotlin.math.abs
import tech.mmarca.openvitals.R

/**
 * The goal while it runs, above every kind of recording: the interval's phase and the time left in it, a pace
 * goal's gap to its plan, and how much of the goal is done. Nothing without a goal.
 */
@Composable
internal fun RecordingGoalStatus(state: ActivityRecordingState, now: Instant, modifier: Modifier = Modifier) {
    val goal = state.activeGoal ?: return
    if (goal is TimedPlan) {
        TimedPlanStatus(goal, state, now, modifier)
        return
    }
    val percent = state.goalPercent(now)
    Column(modifier = modifier) {
        (goal as? RecordingGoal.Interval)?.phaseAt(state.intervalClock(now).seconds)?.takeUnless { it.done }?.let { phase ->
            Text(
                text = stringResource(
                    if (phase.work) R.string.recording_interval_work else R.string.recording_interval_rest,
                    phase.round,
                    DateUtils.formatElapsedTime(phase.remainingSeconds.toLong()),
                ),
                style = MaterialTheme.typography.headlineSmall,
                color = if (phase.work) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        (goal as? RecordingGoal.Pace)?.aheadSeconds(state, now)?.let { ahead ->
            Text(
                text = stringResource(
                    if (ahead >= 0) R.string.recording_pace_ahead else R.string.recording_pace_behind,
                    DateUtils.formatElapsedTime(abs(ahead).toLong()),
                ),
                style = MaterialTheme.typography.titleMedium,
                color = if (ahead >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (goal is PaceRange) {
            val label = goal.band(state)?.let { stringResource(it.label) }
            Text(listOfNotNull(goal.rangeLabel(), label).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
        }
        val reached = state.goalReached(now)
        if (reached || percent != null) {
            Text(
                text = if (reached) {
                    stringResource(R.string.recording_goal_done)
                } else {
                    stringResource(R.string.recording_goal_progress, percent ?: 0)
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (reached) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
