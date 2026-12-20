package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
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
    val goal = RecordingGoal.fromId(state.goal) ?: return
    val percent = state.goalPercent(now)
    Column(modifier = modifier) {
        if (goal is RecordingGoal.Interval && state.goalReachedAt == null) {
            val phase = goal.phaseAt(state.intervalClock(now).seconds)
            if (!phase.done) {
                val label = stringResource(phase.part.label)
                val left = DateUtils.formatElapsedTime(phase.remainingSeconds.toLong())
                Text(
                    text = "$label · $left",
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (phase.part == IntervalPart.WORK) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                if (phase.part != IntervalPart.WARMUP && phase.part != IntervalPart.COOLDOWN) {
                    val set = if (goal.sets > 1) stringResource(R.string.activity_recording_plan_set_progress, phase.set, goal.sets) else null
                    val round = stringResource(R.string.activity_recording_plan_round_progress, phase.round, goal.rounds)
                    Text(listOfNotNull(set, round).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
                }
                LinearProgressIndicator(progress = { (percent ?: 0) / 100f }, modifier = Modifier.fillMaxWidth())
                return@Column
            }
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
