package tech.mmarca.openvitals.features.sleep

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import java.time.ZoneId
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.core.presentation.resolve
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

/**
 * The entries OpenVitals wrote for this sleep, each with its edit and delete. Usually one; entries
 * close to each other are shown as one night, and here they are apart again.
 */
@Composable
internal fun SleepEntriesCard(
    entries: List<SleepData>,
    isDeleting: Boolean,
    deleteError: ScreenError?,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    modifier: Modifier = Modifier,
) {
    var entryToDelete by rememberSaveable { mutableStateOf<String?>(null) }
    val zone = ZoneId.systemDefault()
    val timeFormatter = dateTimeFormatterProvider.shortTime()

    DetailSectionCard(title = stringResource(R.string.section_entries), modifier = modifier) {
        entries.forEach { entry ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${timeFormatter.format(entry.startTime.atZone(zone))} - " +
                            timeFormatter.format(entry.endTime.atZone(zone)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = unitFormatter.duration(entry.durationMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { onEdit(entry.id) }, enabled = !isDeleting) {
                    Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.cd_edit_entry))
                }
                IconButton(onClick = { entryToDelete = entry.id }, enabled = !isDeleting) {
                    Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.cd_delete_entry))
                }
            }
        }
        deleteError?.resolve()?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    entryToDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { entryToDelete = null },
            title = { Text(stringResource(R.string.cd_delete_entry)) },
            text = { Text(stringResource(R.string.sleep_entry_delete_body)) },
            confirmButton = {
                OpenVitalsTextButton(
                    onClick = {
                        entryToDelete = null
                        onDelete(id)
                    },
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                OpenVitalsTextButton(onClick = { entryToDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}
