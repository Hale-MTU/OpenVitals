package tech.mmarca.openvitals.features.medical

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.medical.DosagePeriodUnits
import tech.mmarca.openvitals.domain.medical.ManualDosage
import tech.mmarca.openvitals.domain.medical.ManualRecordDraft
import tech.mmarca.openvitals.domain.medical.SummaryField
import tech.mmarca.openvitals.ui.components.OptionDropdown
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * How a medication is taken, beside the dosage as written: the amount each time and its unit, how
 * many times in how long, whether only when needed, the route, and why it is taken. All optional.
 */
@Composable
internal fun MedicationDosageFields(draft: ManualRecordDraft, onChange: ((ManualRecordDraft) -> ManualRecordDraft) -> Unit) {
    val dosage = draft.dosage
    fun change(update: (ManualDosage) -> ManualDosage) = onChange { it.copy(dosage = update(it.dosage)) }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        NumberField(R.string.medical_field_dose, dosage.dose, KeyboardType.Decimal, Modifier.weight(1f)) { dose -> change { it.copy(dose = dose) } }
        OutlinedTextField(
            value = dosage.doseUnit,
            onValueChange = { unit -> change { it.copy(doseUnit = unit) } },
            label = { Text(stringResource(R.string.medical_entry_unit)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
            modifier = Modifier.weight(1f),
        )
    }
    Text(text = stringResource(SummaryField.TIMING.labelRes), style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        NumberField(R.string.medical_entry_frequency_times, dosage.frequency, KeyboardType.Number, Modifier.weight(1f)) { frequency ->
            change { it.copy(frequency = frequency) }
        }
        NumberField(R.string.medical_entry_frequency_every, dosage.period, KeyboardType.Decimal, Modifier.weight(1f)) { period ->
            change { it.copy(period = period) }
        }
    }
    OptionDropdown(
        label = stringResource(SummaryField.PERIOD.labelRes),
        // A unit a record came with, such as minutes, stays on offer beside the usual ones.
        options = (DosagePeriodUnits + dosage.periodUnit).distinct(),
        selected = dosage.periodUnit,
        optionText = { unit -> periodUnitLabelRes(unit)?.let { stringResource(it) } ?: unit },
        enabled = true,
        onSelect = { unit -> unit?.let { picked -> change { it.copy(periodUnit = picked) } } },
        allowNone = false,
    )
    FilterChip(
        selected = dosage.asNeeded,
        onClick = { change { it.copy(asNeeded = !it.asNeeded) } },
        label = { Text(stringResource(R.string.medical_timing_as_needed)) },
    )
    if (!dosage.isValid) {
        Text(
            text = stringResource(R.string.medical_entry_dosage_invalid),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    EntryTextField(label = stringResource(SummaryField.ROUTE.labelRes), value = dosage.route, onValueChange = { route -> change { it.copy(route = route) } })
    EntryTextField(label = stringResource(SummaryField.REASON.labelRes), value = draft.reason, onValueChange = { reason -> onChange { it.copy(reason = reason) } })
}

@Composable
private fun NumberField(@StringRes label: Int, value: String, keyboard: KeyboardType, modifier: Modifier, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier,
    )
}

@StringRes
private fun periodUnitLabelRes(unit: String): Int? = when (unit) {
    "h" -> R.string.medical_period_unit_hours
    "d" -> R.string.medical_period_unit_days
    "wk" -> R.string.medical_period_unit_weeks
    "mo" -> R.string.medical_period_unit_months
    else -> null
}
