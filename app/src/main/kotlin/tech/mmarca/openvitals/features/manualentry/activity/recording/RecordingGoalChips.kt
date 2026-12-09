package tech.mmarca.openvitals.features.manualentry.activity.recording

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
internal fun recordingGoalOptions(gps: Boolean): List<RecordingGoal> = buildList {
    listOf(20, 30, 45, 60).forEach { add(RecordingGoal.Time(it * 60L)) }
    if (gps) listOf(3, 5, 10).forEach { add(RecordingGoal.Distance(it * 1000)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordingGoalChips(gps: Boolean, onSelect: (String?) -> Unit, typeKey: String) {
    var selected by rememberSaveable(typeKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(selected) { onSelect(selected) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.recording_goal_title), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (goal in recordingGoalOptions(gps)) {
                FilterChip(
                    selected = selected == goal.id,
                    onClick = { selected = if (selected == goal.id) null else goal.id },
                    label = {
                        Text(
                            when (goal) {
                                is RecordingGoal.Time -> stringResource(R.string.recording_goal_minutes, (goal.seconds / 60).toInt())
                                is RecordingGoal.Distance -> stringResource(R.string.recording_goal_km, goal.metres / 1000)
                            },
                        )
                    },
                )
            }
        }
    }
}
