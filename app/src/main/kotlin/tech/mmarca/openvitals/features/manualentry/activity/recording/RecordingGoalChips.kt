package tech.mmarca.openvitals.features.manualentry.activity.recording

import tech.mmarca.openvitals.ui.theme.Spacing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R

/**
 * What the profile lets the setup offer besides a time: zones 2 and 3 on the user's zone bounds, and energy
 * goals where the profile has a weight, without which there is no estimate to follow.
 */
internal data class RecordingGoalChoices(
    val zones: List<RecordingGoal.Zone> = emptyList(),
    val calories: Boolean = false,
)

@Composable
private fun goalText(goal: RecordingGoal): String = when (goal) {
    is RecordingGoal.Time -> stringResource(R.string.recording_goal_minutes, (goal.seconds / 60).toInt())
    is RecordingGoal.Distance -> stringResource(R.string.recording_goal_km, goal.metres / 1000)
    is RecordingGoal.Calories -> stringResource(R.string.recording_goal_kcal, goal.kcal)
    is RecordingGoal.Zone -> stringResource(R.string.recording_goal_zone, goal.zone, goal.lowerBpm, goal.upperBpm)
    is RecordingGoal.Pace -> stringResource(R.string.recording_goal_pace, goal.metres / 1000, goal.seconds / 60)
    is RecordingGoal.Interval -> stringResource(R.string.recording_goal_interval, goal.rounds, goal.workSeconds, goal.restSeconds)
}

/** A field's value as the user reads it, in the units of the goal's own text. */
@Composable
private fun fieldText(kind: RecordingGoalKind, goal: RecordingGoal, index: Int, value: Int): String = when {
    goal is RecordingGoal.Zone -> goalText(kind.goalOf(listOf(value)))
    goal is RecordingGoal.Interval && index < 2 -> stringResource(R.string.workout_plan_preview_seconds, value)
    goal is RecordingGoal.Interval -> value.toString()
    goal is RecordingGoal.Calories -> stringResource(R.string.recording_goal_kcal, value)
    goal is RecordingGoal.Time || (goal is RecordingGoal.Pace && index == 1) -> stringResource(R.string.recording_goal_minutes, value)
    else -> stringResource(R.string.recording_goal_km, value)
}

@Composable
private fun fieldLabel(label: RecordingGoalField.Label?): String? = when (label) {
    null -> null
    RecordingGoalField.Label.HARD -> stringResource(R.string.recording_goal_hard)
    RecordingGoalField.Label.EASY -> stringResource(R.string.recording_goal_easy)
    RecordingGoalField.Label.ROUNDS -> stringResource(R.string.workout_plan_block_rounds_label)
    RecordingGoalField.Label.DISTANCE -> stringResource(R.string.recording_goal_distance)
    RecordingGoalField.Label.MINUTES -> stringResource(R.string.recording_goal_time)
}

/**
 * The goal as the watch's goal screen has it: one row of kinds, none picked, and under the picked kind its numbers
 * as steppers. A kind remembers what it was last set to while the setup is open.
 */
@Composable
internal fun RecordingGoalChips(gps: Boolean, choices: RecordingGoalChoices, onSelect: (String?) -> Unit, typeKey: String) {
    val kinds = remember(gps, choices) { recordingGoalKinds(gps, choices) }
    var selectedKey by rememberSaveable(typeKey) { mutableStateOf<String?>(null) }
    // The goal each kind was last set to, by its id; a kind never set offers its default.
    var set by rememberSaveable(typeKey) { mutableStateOf(HashMap<String, String>()) }
    // A kind that went away (no distance once GPS is off) is not chosen any more.
    val kind = kinds.firstOrNull { it.key == selectedKey }
    fun goalOf(k: RecordingGoalKind): RecordingGoal =
        RecordingGoal.fromId(set[k.key])?.takeIf { k.valuesOf(it) != null } ?: k.default
    val chosen = kind?.let(::goalOf)
    DisposableEffect(chosen?.id) {
        onSelect(chosen?.id)
        onDispose { onSelect(null) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(stringResource(R.string.recording_goal_title), style = MaterialTheme.typography.titleSmall)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
            for (k in kinds) {
                FilterChip(
                    selected = k === kind,
                    onClick = { selectedKey = if (k === kind) null else k.key },
                    label = { Text(kindName(k)) },
                )
            }
        }
        AnimatedVisibility(visible = kind != null) {
            if (kind != null && chosen != null) {
                val values = kind.valuesOf(chosen).orEmpty()
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    kind.fields.forEachIndexed { index, field ->
                        GoalStepper(
                            label = fieldLabel(field.label),
                            value = fieldText(kind, chosen, index, values[index]),
                            onLess = { set = HashMap(set).apply { put(kind.key, kind.goalOf(values.step(index, -field.step, field)).id) } },
                            onMore = { set = HashMap(set).apply { put(kind.key, kind.goalOf(values.step(index, field.step, field)).id) } },
                        )
                    }
                }
            }
        }
    }
}

private fun List<Int>.step(index: Int, by: Int, field: RecordingGoalField): List<Int> =
    mapIndexed { i, v -> if (i == index) (v + by).coerceIn(field.min, field.max) else v }

@Composable
private fun GoalStepper(label: String?, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        FilledTonalIconButton(onClick = onLess) {
            Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.recording_goal_less))
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm)) {
            if (label != null) Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Text(value, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        FilledTonalIconButton(onClick = onMore) {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.recording_goal_more))
        }
    }
}

/** What a chip says: the kind of goal, never a number; the numbers are the steppers' below. */
@Composable
private fun kindName(kind: RecordingGoalKind): String = stringResource(
    when (kind.key) {
        "zone" -> R.string.recording_goal_kind_zone
        "time" -> R.string.recording_goal_time
        "distance" -> R.string.recording_goal_distance
        "pace" -> R.string.recording_goal_kind_pace
        "calories" -> R.string.recording_goal_kind_calories
        else -> R.string.recording_goal_kind_interval
    },
)
