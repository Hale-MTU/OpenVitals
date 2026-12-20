package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * What the profile lets the setup offer besides a time: zones 2 and 3 on the user's zone bounds, and energy
 * goals where the profile has a weight, without which there is no estimate to follow.
 */
internal data class RecordingGoalChoices(
    val zones: List<RecordingGoal.Zone> = emptyList(),
    val calories: Boolean = false,
)

/** A field's value as the user reads it, in the units of the goal's own text. */
@Composable
private fun fieldText(goal: RecordingGoal, index: Int, value: Int): String = when {
    goal is RecordingGoal.Zone -> stringResource(R.string.recording_goal_zone, goal.zone, goal.lowerBpm, goal.upperBpm)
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
    RecordingGoalField.Label.DISTANCE -> stringResource(R.string.metric_distance)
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
    // A kind that is not offered (no distance once GPS is off, no zone until the profile is read) gives no goal;
    // it is picked again, with its numbers, once it is back.
    val kind = kinds.firstOrNull { it.key == selectedKey }
    val tabataState = rememberSaveableStateHolder()
    val tabata = RecordingGoal.fromId(set[TabataKey]) as? RecordingGoal.Interval ?: ClassicTabata
    val chosenId = if (selectedKey == TabataKey) tabata.id else kind?.goalSetTo(set[kind.key])?.id
    // The next start takes the chosen goal; chips that leave the screen take theirs with them.
    DisposableEffect(chosenId) {
        onSelect(chosenId)
        onDispose { onSelect(null) }
    }
    Column {
        Text(stringResource(R.string.recording_goal_title), style = MaterialTheme.typography.titleSmall)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm).horizontalScroll(rememberScrollState()),
        ) {
            for (k in kinds) {
                FilterChip(
                    selected = k === kind,
                    onClick = { selectedKey = if (k === kind) null else k.key },
                    label = { Text(kindName(k)) },
                )
                if (k.key == "time") {
                    FilterChip(
                        selected = selectedKey == TabataKey,
                        onClick = { selectedKey = if (selectedKey == TabataKey) null else TabataKey },
                        label = { Text(stringResource(R.string.interval_tabata)) },
                    )
                }
            }
        }
        // Keyed by the kind, so the numbers of a kind put away stay while they fade.
        AnimatedContent(targetState = selectedKey, label = "recordingGoalFields") { key ->
            if (key == TabataKey) {
                tabataState.SaveableStateProvider(typeKey) {
                    TabataSetup(tabata, onSelect = { next -> set = HashMap(set).apply { put(TabataKey, next.id) } })
                }
            }
            kinds.firstOrNull { it.key == key }?.let { shown ->
                GoalFields(
                    kind = shown,
                    goal = shown.goalSetTo(set[shown.key]),
                    onStep = { index, steps ->
                        val next = shown.stepped(shown.goalSetTo(set[shown.key]), index, steps)
                        set = HashMap(set).apply { put(shown.key, next.id) }
                    },
                )
            }
        }
    }
}

@Composable
private fun GoalFields(kind: RecordingGoalKind, goal: RecordingGoal, onStep: (index: Int, steps: Int) -> Unit) {
    val values = kind.valuesOf(goal) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs), modifier = Modifier.padding(top = Spacing.sm)) {
        kind.fields.forEachIndexed { index, field ->
            val label = fieldLabel(field.label)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                // A kind's only number goes by the kind's name to a screen reader.
                val name = label ?: kindName(kind)
                StepButton(
                    icon = Icons.Default.Remove,
                    description = stringResource(R.string.cd_decrease_setting, name),
                    enabled = values[index] > field.min,
                    onStep = { onStep(index, -1) },
                )
                Column(modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm)) {
                    if (label != null) {
                        Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        text = fieldText(goal, index, values[index]),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                StepButton(
                    icon = Icons.Default.Add,
                    description = stringResource(R.string.cd_increase_setting, name),
                    enabled = values[index] < field.max,
                    onStep = { onStep(index, 1) },
                )
            }
        }
    }
}

/** A step for a tap; held down, steps that come faster the longer it is held, since a long goal is many steps away. */
@Composable
private fun StepButton(icon: ImageVector, description: String, enabled: Boolean, onStep: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val step by rememberUpdatedState(onStep)
    // Set while a hold steps, so that letting go does not count as one more tap.
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(pressed, enabled) {
        held = false
        if (!pressed || !enabled) return@LaunchedEffect
        delay(HoldDelayMillis)
        held = true
        var pause = HoldFirstPauseMillis
        while (true) {
            step()
            delay(pause)
            pause = (pause * 9 / 10).coerceAtLeast(HoldLastPauseMillis)
        }
    }
    FilledTonalIconButton(onClick = { if (!held) step() }, enabled = enabled, interactionSource = interactions) {
        Icon(icon, contentDescription = description)
    }
}

private const val TabataKey = "tabata"
private const val HoldDelayMillis = 400L
private const val HoldFirstPauseMillis = 160L
private const val HoldLastPauseMillis = 30L

/** What a chip says: the kind of goal, never a number; the numbers are the steppers' below. */
@Composable
private fun kindName(kind: RecordingGoalKind): String = stringResource(
    when (kind.key) {
        "zone" -> R.string.recording_goal_kind_zone
        "time" -> R.string.recording_goal_time
        "distance" -> R.string.metric_distance
        "pace" -> R.string.recording_goal_kind_pace
        "calories" -> R.string.screen_calories
        else -> R.string.recording_goal_kind_interval
    },
)
