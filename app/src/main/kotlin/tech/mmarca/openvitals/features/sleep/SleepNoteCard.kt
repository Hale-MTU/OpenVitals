package tech.mmarca.openvitals.features.sleep

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.SleepNote
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * The user's note on a night or a session, and the button that opens the form. The note is kept
 * in the app, not in Health Connect, so it never reaches another app; see [SleepNote].
 */
@Composable
internal fun SleepNoteCard(
    note: String?,
    saveFailed: Boolean,
    onSave: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by rememberSaveable { mutableStateOf(false) }

    DetailSectionCard(title = stringResource(R.string.sleep_note_title), modifier = modifier.testTag(SleepNoteCardTag)) {
        Text(
            text = note ?: stringResource(R.string.sleep_note_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = if (note == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        if (saveFailed) {
            Text(
                text = stringResource(R.string.sleep_note_save_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        OpenVitalsTextButton(onClick = { editing = true }) {
            Icon(Icons.Outlined.EditNote, contentDescription = null, modifier = Modifier.padding(end = Spacing.sm))
            Text(stringResource(if (note == null) R.string.sleep_note_add else R.string.sleep_note_edit))
        }
    }

    if (editing) {
        SleepNoteDialog(
            initial = note.orEmpty(),
            onDismiss = { editing = false },
            onSave = { text ->
                editing = false
                onSave(text)
            },
        )
    }
}

/** The form: the note as one text. Saving an empty text, or Delete, removes it. */
@Composable
private fun SleepNoteDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial.take(SleepNote.MAX_LENGTH)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sleep_note_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(SleepNote.MAX_LENGTH) },
                    placeholder = { Text(stringResource(R.string.sleep_note_placeholder)) },
                    supportingText = if (text.length > SleepNote.MAX_LENGTH - LengthShownWithin) {
                        { Text(stringResource(R.string.sleep_note_length, text.length, SleepNote.MAX_LENGTH)) }
                    } else {
                        null
                    },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(SleepNoteFieldTag),
                )
                Text(
                    text = stringResource(R.string.sleep_note_kept_in_app),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            OpenVitalsTextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            Row {
                if (initial.isNotBlank()) {
                    OpenVitalsTextButton(onClick = { onSave("") }) { Text(stringResource(R.string.action_delete)) }
                }
                OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

/** The note under a session in a list: its first lines, so a night that went badly says why at a glance. */
@Composable
internal fun SleepNotePreview(note: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.Notes,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = PreviewIconNudge)
                .size(PreviewIconSize),
        )
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The icon is a line of small text tall, and sits on its first line. */
private val PreviewIconSize = 16.dp
private val PreviewIconNudge = 2.dp

/** The counter shows once the text is this close to the limit. */
private const val LengthShownWithin = 100

internal const val SleepNoteCardTag = "sleep_note_card"
internal const val SleepNoteFieldTag = "sleep_note_field"
