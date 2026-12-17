package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingDashboardLayout
import tech.mmarca.openvitals.domain.preferences.NamedRecordingLayout
import tech.mmarca.openvitals.domain.preferences.isRecorderName
import tech.mmarca.openvitals.domain.preferences.newRecorderId

internal class RecordingLayoutLibrary(private val preferences: PreferencesRepository) {
    fun layouts() = preferences.namedRecordingLayouts()
    fun save(layout: NamedRecordingLayout) = preferences.saveNamedRecordingLayout(layout)
    fun delete(id: String) = preferences.deleteNamedRecordingLayout(id)
}

@Composable
internal fun RecordingLayoutControls(
    layout: ActivityRecordingDashboardLayout,
    library: RecordingLayoutLibrary?,
    onUpdateLayout: (ActivityRecordingDashboardLayout) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RecorderChoice(stringResource(R.string.settings_csv_import_columns_title), layout.grid.columns.toString(), (2..4).toList(), {
            onUpdateLayout(layout.withColumns(it))
        }) { it.toString() }
        if (library != null) NamedRecordingLayoutControls(layout, library, onUpdateLayout)
    }
}

@Composable
private fun NamedRecordingLayoutControls(
    layout: ActivityRecordingDashboardLayout,
    library: RecordingLayoutLibrary,
    onApply: (ActivityRecordingDashboardLayout) -> Unit,
) {
    var layouts by remember(library) { mutableStateOf(library.layouts()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var saveNew by rememberSaveable { mutableStateOf(false) }
    var manage by rememberSaveable { mutableStateOf(false) }
    val selected = layouts.firstOrNull { it.id == selectedId }
    val default = stringResource(R.string.action_select)
    RecorderChoice(
        stringResource(R.string.recording_layout_saved), selected?.name ?: default, listOf(null) + layouts,
        { preset ->
            selectedId = preset?.id
            preset?.let { onApply(it.layout) }
        },
    ) { it?.name ?: default }
    TextButton(onClick = { saveNew = true }) { Text(stringResource(R.string.recording_layout_save_named)) }
    if (selected != null) TextButton(onClick = { manage = true }) { Text(stringResource(R.string.action_edit)) }
    if (saveNew || manage && selected != null) {
        NamedLayoutDialog(if (saveNew) null else selected, layout, { saveNew = false; manage = false }, onSave = {
            library.save(it)
            layouts = library.layouts()
            selectedId = it.id
            saveNew = false
            manage = false
        }, onDelete = {
            library.delete(it)
            layouts = library.layouts()
            selectedId = null
            manage = false
        })
    }
}

@Composable
private fun NamedLayoutDialog(
    existing: NamedRecordingLayout?,
    current: ActivityRecordingDashboardLayout,
    onDismiss: () -> Unit,
    onSave: (NamedRecordingLayout) -> Unit,
    onDelete: (String) -> Unit,
) {
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recording_layout_saved)) },
        text = {
            Column {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text(stringResource(R.string.activity_entry_recording_marker_name)) }, singleLine = true)
                if (existing != null) TextButton(onClick = { onDelete(existing.id) }) { Text(stringResource(R.string.action_delete)) }
            }
        },
        confirmButton = {
            TextButton(enabled = isRecorderName(name.trim()), onClick = {
                onSave(NamedRecordingLayout(existing?.id ?: newRecorderId(), name.trim(), current.normalized()))
            }) { Text(stringResource(if (existing == null) R.string.action_save else R.string.recording_layout_replace)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
