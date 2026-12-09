package tech.mmarca.openvitals.features.manualentry.activity.recording

import tech.mmarca.openvitals.ui.theme.Spacing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R

/** The goals offered before a start: a time, and a distance where the recording has a route. */
internal fun recordingGoalOptions(gps: Boolean, zones: List<RecordingGoal.Zone> = emptyList()): List<RecordingGoal> = buildList {
    addAll(zones)
    listOf(20, 30, 45, 60).forEach { add(RecordingGoal.Time(it * 60L)) }
    if (gps) listOf(3, 5, 10).forEach { add(RecordingGoal.Distance(it * 1000)) }
    if (gps) {
        add(RecordingGoal.Pace(5_000, 25 * 60))
        add(RecordingGoal.Pace(5_000, 30 * 60))
        add(RecordingGoal.Pace(10_000, 50 * 60))
        add(RecordingGoal.Pace(10_000, 60 * 60))
    }
    listOf(200, 400, 600).forEach { add(RecordingGoal.Calories(it)) }
    add(RecordingGoal.Interval(60, 60, 8))
    add(RecordingGoal.Interval(240, 180, 4))
    add(RecordingGoal.Interval(30, 90, 10))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordingGoalChips(gps: Boolean, zones: List<RecordingGoal.Zone>, onSelect: (String?) -> Unit, typeKey: String) {
    var selected by rememberSaveable(typeKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(selected) { onSelect(selected) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(stringResource(R.string.recording_goal_title), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            for (goal in recordingGoalOptions(gps, zones)) {
                FilterChip(
                    selected = selected == goal.id,
                    onClick = { selected = if (selected == goal.id) null else goal.id },
                    label = {
                        Text(
                            when (goal) {
                                is RecordingGoal.Time -> stringResource(R.string.recording_goal_minutes, (goal.seconds / 60).toInt())
                                is RecordingGoal.Distance -> stringResource(R.string.recording_goal_km, goal.metres / 1000)
                                is RecordingGoal.Calories -> stringResource(R.string.recording_goal_kcal, goal.kcal)
                                is RecordingGoal.Zone -> stringResource(R.string.recording_goal_zone, goal.zone, goal.lowerBpm, goal.upperBpm)
                                is RecordingGoal.Pace -> stringResource(R.string.recording_goal_pace, goal.metres / 1000, goal.seconds / 60)
                                is RecordingGoal.Interval -> stringResource(R.string.recording_goal_interval, goal.rounds, goal.workSeconds, goal.restSeconds)
                            },
                        )
                    },
                )
            }
        }
    }
}
