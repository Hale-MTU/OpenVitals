package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.data.repository.IntervalPresetStore
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecordingGoal.Interval
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.OptionDropdown
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

private data class TimerChoice(val label: String, val timer: Interval, val saved: Boolean = false) {
    val savedName: String? get() = label.takeIf { saved }
}

@Composable
internal fun TabataSetup(
    timer: Interval,
    onSelect: (Interval) -> Unit,
    model: IntervalPresetViewModel = hiltViewModel(),
) {
    val saved by model.presets.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) {
            editing = false
            deleting = false
        }
    }
    val choices = listOf(
        TimerChoice(stringResource(R.string.interval_classic), ClassicTabata),
        TimerChoice(stringResource(R.string.interval_starter), StarterTabata),
        TimerChoice(stringResource(R.string.interval_double), DoubleTabata),
    ) + saved.orEmpty().map { TimerChoice(it.key, it.value, saved = true) }
    val selected = choices.firstOrNull { it.timer == timer && it.savedName == name }
        ?: TimerChoice(stringResource(R.string.interval_custom), timer)
    val previous = selected.savedName
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        OptionDropdown(
            label = stringResource(R.string.interval_preset),
            options = choices,
            selected = selected,
            optionText = { it.label },
            enabled = true,
            onSelect = { choice ->
                if (choice != null) {
                    name = choice.savedName
                    onSelect(choice.timer)
                }
            },
            allowNone = false,
        )
        TimerSummary(timer)
        Row {
            OpenVitalsTextButton(onClick = { editing = true }, enabled = saved != null) {
                Text(stringResource(R.string.action_edit))
            }
            if (previous != null) OpenVitalsTextButton(onClick = { deleting = true }) {
                Text(stringResource(R.string.action_delete))
            }
        }
    }
    if (editing && saved != null) {
        val names = choices.mapTo(mutableSetOf()) { it.label } + stringResource(R.string.interval_custom)
        IntervalEditor(timer, previous, names, onDismiss = { editing = false }) { updated, newName, copy ->
            if (newName != null) model.save(if (copy) null else previous, newName, updated)
            name = newName
            editing = false
            onSelect(updated)
        }
    }
    if (deleting && previous != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(stringResource(R.string.interval_delete, previous)) },
        confirmButton = {
            OpenVitalsTextButton(onClick = {
                model.delete(previous)
                name = null
                deleting = false
                onSelect(ClassicTabata)
            }) { Text(stringResource(R.string.action_delete)) }
        },
        dismissButton = { OpenVitalsTextButton(onClick = { deleting = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun TimerSummary(timer: Interval) {
    val work = stringResource(R.string.workout_plan_preview_seconds, timer.workSeconds)
    val rest = stringResource(R.string.workout_plan_preview_seconds, timer.restSeconds)
    val sets = if (timer.sets > 1) "${timer.sets} × " else ""
    Text(
        "$sets${timer.rounds} × ($work / $rest) · ${android.text.format.DateUtils.formatElapsedTime(timer.totalSeconds.toLong())}",
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun IntervalEditor(
    timer: Interval,
    previous: String?,
    names: Set<String>,
    onDismiss: () -> Unit,
    onUse: (Interval, String?, Boolean) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(previous.orEmpty()) }
    var copy by rememberSaveable { mutableStateOf(false) }
    var fields by rememberSaveable {
        mutableStateOf(listOf(timer.workSeconds, timer.restSeconds, timer.rounds, timer.sets, timer.warmup, timer.recovery, timer.cooldown).map { it.toString() })
    }
    var finalRest by rememberSaveable { mutableStateOf(timer.finalRest) }
    var vibrate by rememberSaveable { mutableStateOf(timer.vibrate) }
    var speak by rememberSaveable { mutableStateOf(timer.speak) }
    val validName = (!copy && name.isBlank()) || canSavePreset(names, if (copy) null else previous, name)
    val values = fields.map { it.toIntOrNull() ?: -1 }
    val valid = values.indices.all { values[it] in timerFields[it].range }
    val draft = if (!valid) null else Interval(
        workSeconds = values[0], restSeconds = values[1], rounds = values[2], sets = values[3],
        warmup = values[4], recovery = values[5], cooldown = values[6],
        finalRest = finalRest, vibrate = vibrate, speak = speak,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.interval_tabata)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (draft != null) TimerSummary(draft)
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= IntervalPresetStore.MaxNameLength) name = it },
                    label = { Text(stringResource(R.string.interval_name)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = !validName,
                    supportingText = if (!validName) ({ Text(stringResource(R.string.interval_name_used)) }) else null,
                )
                if (previous != null) TimerCheck(R.string.interval_copy, copy) { copy = it }
                val change: (Int, String) -> Unit = { index, text ->
                    fields = fields.toMutableList().also { it[index] = text }
                }
                for (first in listOf(0, 2)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        for (index in first..first + 1) {
                            TimerInput(index, fields[index], Modifier.weight(1f), change)
                        }
                    }
                }
                for (index in 4..timerFields.lastIndex) {
                    TimerInput(index, fields[index], Modifier.fillMaxWidth(), change)
                }
                TimerCheck(R.string.interval_final_rest, finalRest) { finalRest = it }
                TimerCheck(R.string.interval_vibrate, vibrate) { vibrate = it }
                TimerCheck(R.string.interval_voice, speak) { speak = it }
            }
        },
        confirmButton = {
            OpenVitalsTextButton(enabled = draft != null && validName, onClick = {
                if (draft != null) onUse(draft, name.trim().takeIf { it.isNotEmpty() }, copy)
            }) { Text(stringResource(if (!copy && name.isBlank()) R.string.interval_use_once else R.string.action_save)) }
        },
        dismissButton = { OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun TimerInput(index: Int, value: String, modifier: Modifier, change: (Int, String) -> Unit) {
    val field = timerFields[index]
    val invalid = (value.toIntOrNull() ?: -1) !in field.range
    OutlinedTextField(
        value = value,
        onValueChange = { input ->
            if (input.length <= 4 && input.all { it.isDigit() }) change(index, input)
        },
        modifier = modifier,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        label = { Text(stringResource(field.label)) },
        suffix = if (field.seconds) ({ Text(stringResource(R.string.workout_plan_goal_seconds_short)) }) else null,
        isError = invalid,
        supportingText = if (invalid) ({ Text("${field.range.first}–${field.range.last}") }) else null,
    )
}

private class TimerField(val label: Int, val range: IntRange, val seconds: Boolean = true)

private val timerFields = listOf(
    TimerField(R.string.recording_goal_hard, 1..MaxIntervalSeconds),
    TimerField(R.string.recording_goal_easy, 0..MaxIntervalSeconds),
    TimerField(R.string.workout_plan_block_rounds_label, 1..MaxIntervalRounds, seconds = false),
    TimerField(R.string.workout_plan_step_sets_label, 1..MaxIntervalSets, seconds = false),
    TimerField(R.string.activity_recording_hrr_phase_warmup, 0..MaxIntervalSeconds),
    TimerField(R.string.interval_between_sets, 0..MaxIntervalSeconds),
    TimerField(R.string.interval_cooldown, 0..MaxIntervalSeconds),
)

@Composable
private fun TimerCheck(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = LayoutMetrics.minTouchTarget).toggleable(checked, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(stringResource(label))
    }
}
