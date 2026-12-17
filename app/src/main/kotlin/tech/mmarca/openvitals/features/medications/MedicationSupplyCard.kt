package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import java.time.LocalDate
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.medication.SupplyLeft
import tech.mmarca.openvitals.ui.components.DetailRow
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

/** What is left of the medication at home, the day it lasts until by its schedule, and the way to add a new box. */
@Composable
internal fun MedicationSupplyCard(
    supply: SupplyLeft,
    lastsUntil: LocalDate?,
    remindAt: Double?,
    formatters: DateTimeFormatterProvider,
    onRefill: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    var refilling by rememberSaveable { mutableStateOf(false) }
    DetailSectionCard(title = stringResource(R.string.medications_supply_title), modifier = modifier) {
        Text(
            text = supplyWords(LocalResources.current, supply),
            style = MaterialTheme.typography.bodyLarge,
            color = if (supply.isLow) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        lastsUntil?.let { DetailRow(label = stringResource(R.string.medications_supply_until), value = formatters.mediumDate().format(it)) }
        remindAt?.let { DetailRow(label = stringResource(R.string.medications_field_supply_remind), value = amountText(it, LocalConfiguration.current.locales[0])) }
        OpenVitalsOutlinedButton(onClick = { refilling = true }) { Text(stringResource(R.string.medications_supply_refill)) }
    }
    if (refilling) {
        RefillDialog(
            onDismiss = { refilling = false },
            onConfirm = { amount ->
                refilling = false
                onRefill(amount)
            },
        )
    }
}

@Composable
private fun RefillDialog(onDismiss: () -> Unit, onConfirm: (Double) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    val amount = typed.toAmount().takeIf { it > 0.0 && it.isFinite() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.medications_supply_refill)) },
        text = {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                label = { Text(stringResource(R.string.medications_field_refill)) },
                singleLine = true,
                isError = typed.isNotBlank() && amount == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        },
        confirmButton = {
            OpenVitalsTextButton(onClick = { amount?.let(onConfirm) }, enabled = amount != null) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
