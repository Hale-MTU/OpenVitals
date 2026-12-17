package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences.Companion as Recording
import tech.mmarca.openvitals.domain.preferences.RecordingSamplingOverrides
import tech.mmarca.openvitals.domain.preferences.RecordingSportColor
import tech.mmarca.openvitals.domain.preferences.RecordingSportIcon
import tech.mmarca.openvitals.domain.preferences.RecordingSportSnapshot
import tech.mmarca.openvitals.domain.preferences.isRecorderName
import tech.mmarca.openvitals.domain.preferences.newRecorderId
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryType
import tech.mmarca.openvitals.features.manualentry.activity.CustomSportBaseTypes
import tech.mmarca.openvitals.features.manualentry.activity.OtherSportBaseType
import tech.mmarca.openvitals.features.manualentry.activity.labelRes
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecorderChoice
import tech.mmarca.openvitals.features.manualentry.activity.sportLabel
import tech.mmarca.openvitals.features.manualentry.activity.tint
import tech.mmarca.openvitals.features.manualentry.activity.vector
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun RecordingSportSettingsCard(
    types: List<ActivityEntryType>,
    samplingFor: (String) -> RecordingSamplingOverrides,
    onSaveSport: (RecordingSportSnapshot) -> Unit,
    onRemoveSport: (String) -> Unit,
    onSaveSampling: (String, RecordingSamplingOverrides) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sportId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var sampling by rememberSaveable { mutableStateOf(false) }
    val selected = types.firstOrNull { it.id == sportId } ?: types.first { it.customSport == null }
    val custom = selected.customSport
    OpenVitalsCard(modifier = modifier) {
        Column(Modifier.padding(LayoutMetrics.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(stringResource(R.string.recording_sports_title), style = MaterialTheme.typography.titleMedium)
            RecorderChoice(stringResource(R.string.activity_entry_type_label), selected.sportLabel(), types, { sportId = it.id }) { it.sportLabel() }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                TextButton(onClick = { creating = true }) { Text(stringResource(R.string.action_add)) }
                if (custom != null) {
                    TextButton(onClick = { editing = true }) { Text(stringResource(R.string.action_edit)) }
                    TextButton(onClick = { removing = true }) { Text(stringResource(R.string.action_delete)) }
                }
            }
            if (selected.supportsGpsRoute) {
                TextButton(onClick = { sampling = true }) { Text(stringResource(R.string.recording_sport_sampling)) }
            }
        }
    }
    if (creating || editing && custom != null) RecordingSportEditor(if (creating) null else custom, { creating = false; editing = false }) {
        onSaveSport(it)
        sportId = it.id
        creating = false
        editing = false
    }
    if (removing && custom != null) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text(custom.title) },
        text = { Text(stringResource(R.string.recording_sport_delete_note)) },
        confirmButton = { TextButton(onClick = { onRemoveSport(custom.id); removing = false }) { Text(stringResource(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (sampling && selected.supportsGpsRoute) RecordingSamplingEditor(selected, samplingFor(selected.id), { sampling = false }) {
        onSaveSampling(selected.id, it)
        sampling = false
    }
}

@Composable
private fun RecordingSportEditor(
    sport: RecordingSportSnapshot?,
    onDismiss: () -> Unit,
    onSave: (RecordingSportSnapshot) -> Unit,
) {
    var title by rememberSaveable(sport?.id) { mutableStateOf(sport?.title.orEmpty()) }
    var baseId by rememberSaveable(sport?.id) { mutableStateOf(sport?.baseTypeId ?: OtherSportBaseType.id) }
    var icon by rememberSaveable(sport?.id) { mutableStateOf(sport?.icon ?: RecordingSportIcon.FITNESS) }
    var color by rememberSaveable(sport?.id) { mutableStateOf(sport?.color ?: RecordingSportColor.PRIMARY) }
    var metText by rememberSaveable(sport?.id) { mutableStateOf(sport?.met?.toString().orEmpty()) }
    var gps by rememberSaveable(sport?.id) { mutableStateOf(sport?.gpsForOther == true) }
    val base = CustomSportBaseTypes.first { it.id == baseId }
    val met = metText.replace(',', '.').toDoubleOrNull()?.takeIf { it in 1.0..30.0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recording_sports_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(title, { title = it.take(60) }, label = { Text(stringResource(R.string.activity_entry_recording_marker_name)) }, singleLine = true)
                RecorderChoice(stringResource(R.string.recording_sport_base), base.sportLabel(), CustomSportBaseTypes, { baseId = it.id }) { it.sportLabel() }
                if (base == OtherSportBaseType) RecorderSwitch(stringResource(R.string.recording_sport_use_gps), gps) { gps = it }
                RecorderChoice(stringResource(R.string.recording_sport_icon), stringResource(icon.labelRes), RecordingSportIcon.entries, { icon = it }) {
                    stringResource(it.labelRes)
                }
                RecorderChoice(stringResource(R.string.recording_sport_color), color.label(), RecordingSportColor.entries, { color = it }) { it.label() }
                Icon(icon.vector, contentDescription = stringResource(icon.labelRes), tint = color.tint())
                OutlinedTextField(
                    metText, { metText = it.take(8) }, label = { Text(stringResource(R.string.recording_sport_met)) }, singleLine = true,
                    isError = metText.isNotBlank() && met == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { Text(stringResource(R.string.recording_sport_met_note)) },
                )
            }
        },
        confirmButton = {
            TextButton(enabled = isRecorderName(title.trim()) && (metText.isBlank() || met != null), onClick = {
                onSave(RecordingSportSnapshot(sport?.id ?: newRecorderId(), title.trim(), baseId, icon, color, met, gps && base == OtherSportBaseType))
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun RecordingSamplingEditor(
    type: ActivityEntryType,
    current: RecordingSamplingOverrides,
    onDismiss: () -> Unit,
    onSave: (RecordingSamplingOverrides) -> Unit,
) {
    var distance by rememberSaveable(type.id) { mutableStateOf(current.minDistanceMeters?.toString().orEmpty()) }
    var time by rememberSaveable(type.id) { mutableStateOf(current.timeMillis) }
    var accuracy by rememberSaveable(type.id) { mutableStateOf(current.accuracyMeters) }
    var gap by rememberSaveable(type.id) { mutableStateOf(current.gapMeters) }
    var smooth by rememberSaveable(type.id) { mutableStateOf(current.smoothSpeed) }
    val meters = distance.trim().toIntOrNull()?.takeIf { it in 1..100 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(type.sportLabel()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(stringResource(R.string.recording_sport_sampling_note))
                OutlinedTextField(
                    distance, { distance = it.take(3) }, singleLine = true,
                    label = { Text(stringResource(R.string.recording_sport_distance)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = distance.isNotBlank() && meters == null,
                )
                SamplingChoice(R.string.settings_activity_recording_time_interval_title, time, Recording.AllowedRecordingTimeIntervalMillis, { time = it }) {
                    if (it == 500) stringResource(R.string.settings_activity_recording_half_second) else stringResource(R.string.settings_activity_recording_seconds, it / 1_000)
                }
                SamplingChoice(R.string.settings_activity_recording_accuracy_title, accuracy, Recording.AllowedGpsAccuracyMeters, { accuracy = it }) {
                    stringResource(R.string.settings_activity_recording_meters, it)
                }
                SamplingChoice(R.string.settings_activity_recording_route_gap_title, gap, Recording.AllowedRouteGapMeters + 0, { gap = it }) {
                    if (it == 0) stringResource(R.string.settings_activity_recording_off) else stringResource(R.string.settings_activity_recording_meters, it)
                }
                RecorderSwitch(stringResource(R.string.recording_sport_smooth_speed), smooth) { smooth = it }
            }
        },
        confirmButton = {
            TextButton(enabled = distance.isBlank() || meters != null, onClick = {
                onSave(RecordingSamplingOverrides(meters, time, accuracy, gap, smooth))
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SamplingChoice(label: Int, value: Int?, options: List<Int>, change: (Int?) -> Unit, format: @Composable (Int) -> String) {
    val inherit = stringResource(R.string.recording_sampling_inherit)
    RecorderChoice(stringResource(label), if (value == null) inherit else format(value), listOf(null) + options, change) {
        if (it == null) inherit else format(it)
    }
}

@Composable
private fun RecorderSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = change, modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
private fun RecordingSportColor.label() = stringResource(when (this) {
    RecordingSportColor.PRIMARY -> R.string.recording_sport_color_primary
    RecordingSportColor.SECONDARY -> R.string.recording_sport_color_secondary
    RecordingSportColor.TERTIARY -> R.string.recording_sport_color_tertiary
})
