package tech.mmarca.openvitals.features.medical

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import java.time.LocalTime
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.medical.LabInterpretations
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.medical.ManualReference
import tech.mmarca.openvitals.domain.medical.SummaryField
import tech.mmarca.openvitals.domain.medical.VisitSettings
import tech.mmarca.openvitals.features.manualentry.ManualEntryTimePickerDialog
import tech.mmarca.openvitals.features.manualentry.localizedTimeText
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.OptionDropdown
import tech.mmarca.openvitals.ui.theme.Spacing

/** Where the visit took place. FHIR needs one, so there is no "Not specified". */
@Composable
internal fun VisitSettingField(selected: String, onSelect: (String) -> Unit) {
    OptionDropdown(
        label = stringResource(R.string.medical_entry_setting),
        options = VisitSettings,
        selected = selected,
        optionText = { stringResource(visitSettingLabelRes(it)) },
        enabled = true,
        onSelect = { setting -> setting?.let(onSelect) },
        allowNone = false,
    )
}

/** The time of a visit: a button that opens the clock, and a way to clear it, as it may not be known yet. */
@Composable
internal fun EntryTimeField(time: LocalTime?, onChange: (LocalTime?) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Text(text = stringResource(R.string.medical_entry_time), style = MaterialTheme.typography.labelLarge)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        OpenVitalsOutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
            Text(time?.localizedTimeText() ?: stringResource(R.string.medical_entry_date_not_set))
        }
        if (time != null) {
            IconButton(onClick = { onChange(null) }) {
                Icon(imageVector = Icons.Outlined.Close, contentDescription = stringResource(R.string.medical_entry_clear_time))
            }
        }
    }
    if (picking) {
        ManualEntryTimePickerDialog(
            selectedTime = time ?: DefaultVisitTime,
            onDismiss = { picking = false },
            onConfirm = { picked ->
                picking = false
                onChange(picked)
            },
        )
    }
}

/** Where the clock opens for a visit with no time yet: a morning appointment. */
private val DefaultVisitTime: LocalTime = LocalTime.of(9, 0)

/** The result as the report prints it, with its unit, flag and range. A number can carry a bound, such as `<0.5`. */
@Composable
internal fun LabResultFields(draft: ManualRecordDraft, onChange: ((ManualRecordDraft) -> ManualRecordDraft) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        OutlinedTextField(
            value = draft.result,
            onValueChange = { result -> onChange { it.copy(result = result) } },
            label = { Text(stringResource(R.string.medical_entry_result)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = draft.unit,
            onValueChange = { unit -> onChange { it.copy(unit = unit) } },
            label = { Text(stringResource(R.string.medical_entry_unit)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
            modifier = Modifier.weight(1f),
        )
    }
    OptionDropdown(
        label = stringResource(SummaryField.INTERPRETATION.labelRes),
        options = LabInterpretations,
        selected = draft.interpretation,
        optionText = { code -> fhirCodeLabelRes(SummaryField.INTERPRETATION, code)?.let { stringResource(it) } ?: code },
        enabled = true,
        onSelect = { interpretation -> onChange { it.copy(interpretation = interpretation) } },
    )
    EntryTextField(
        label = stringResource(SummaryField.REFERENCE_RANGE.labelRes),
        value = draft.referenceRange,
        capitalization = KeyboardCapitalization.None,
        onValueChange = { range -> onChange { it.copy(referenceRange = range) } },
    )
}

/**
 * A doctor or a clinic: one of the user's own, picked from the list as they type, or a new name,
 * which the save writes as a record of its own. Each one in the list can be removed from it,
 * after a confirmation: [onForget] deletes its record.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReferenceField(
    label: String,
    value: ManualReference?,
    options: List<ManualReference>,
    type: String,
    onChange: (ManualReference?) -> Unit,
    onForget: (ManualReference) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf<ManualReference?>(null) }
    forgetting?.let { option ->
        ForgetReferenceDialog(
            name = option.display,
            onDismiss = { forgetting = null },
            onConfirm = {
                forgetting = null
                onForget(option)
            },
        )
    }
    val text = value?.display.orEmpty()
    val matches = remember(options, text) {
        options.filter { text.isBlank() || it.display.contains(text.trim(), ignoreCase = true) }
    }
    val isNew = value != null && value.id == null && text.isNotBlank() &&
        options.none { it.display.equals(text.trim(), ignoreCase = true) }
    val showMenu = expanded && matches.isNotEmpty()
    ExposedDropdownMenuBox(expanded = showMenu, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = text,
            onValueChange = { typed ->
                onChange(typed.takeIf { it.isNotEmpty() }?.let { ManualReference(type, it) })
                expanded = true
            },
            label = { Text(label) },
            singleLine = true,
            supportingText = if (isNew) ({ Text(stringResource(R.string.medical_entry_reference_new)) }) else null,
            trailingIcon = if (options.isNotEmpty()) ({ ExposedDropdownMenuDefaults.TrailingIcon(expanded = showMenu) }) else null,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = showMenu, onDismissRequest = { expanded = false }) {
            matches.forEach { option ->
                DropdownMenuItem(
                    // A long text pasted by mistake must not fill the menu.
                    text = { Text(option.display, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        onChange(option)
                        expanded = false
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                expanded = false
                                forgetting = option
                            },
                        ) {
                            Icon(imageVector = Icons.Outlined.Close, contentDescription = stringResource(R.string.medical_entry_reference_remove))
                        }
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/** Asks before a saved name's record is deleted. The name is cut short, as it may be a long text pasted by mistake. */
@Composable
private fun ForgetReferenceDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val shown = if (name.length > ForgetNameLength) name.take(ForgetNameLength).trimEnd() + "…" else name
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.medical_entry_reference_remove_title)) },
        text = { Text(stringResource(R.string.medical_entry_reference_remove_body, shown)) },
        confirmButton = { OpenVitalsTextButton(onClick = onConfirm) { Text(stringResource(R.string.action_remove)) } },
        dismissButton = { OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private const val ForgetNameLength = 80

@StringRes
private fun visitSettingLabelRes(setting: String): Int = when (setting) {
    "EMER" -> R.string.medical_visit_emergency
    "IMP" -> R.string.medical_visit_inpatient
    "ACUTE" -> R.string.medical_visit_acute
    "NONAC" -> R.string.medical_visit_nonacute
    "OBSENC" -> R.string.medical_visit_observation
    "SS" -> R.string.medical_visit_short_stay
    "PRENC" -> R.string.medical_visit_preadmission
    "HH" -> R.string.medical_visit_home
    "VR" -> R.string.medical_visit_virtual
    "FLD" -> R.string.medical_visit_field
    else -> R.string.medical_visit_outpatient
}
