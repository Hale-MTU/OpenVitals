package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.features.manualentry.ManualEntryTimePickerDialog
import tech.mmarca.openvitals.ui.components.HealthDatePickerDialog
import tech.mmarca.openvitals.ui.components.OpenVitalsListRow
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.Spacing

/** The dose a time and an amount are being given for: one of the day's, or a new one of a medication taken as needed. */
internal sealed interface DoseEntryTarget {
    data class Dose(val dose: MedicationDoseRow) : DoseEntryTarget

    data class AsNeeded(val row: AsNeededRow) : DoseEntryTarget
}

/**
 * The day a dose is logged on: [date] to start with. One of the schedule's keeps its own day; one
 * beside the schedule, or taken as needed, is [movable] to another from [earliest] to [latest], a
 * dose forgotten yesterday among them (#490).
 */
internal data class DoseDay(
    val date: LocalDate,
    val movable: Boolean = false,
    val earliest: LocalDate? = null,
    val latest: LocalDate = date,
)

/**
 * A dose logged as taken at a time and with an amount of the user's choosing: one taken earlier
 * and logged now, or half of what the schedule asks for, on [day]. [isAhead] says whether a
 * moment has not come yet, which is not offered to save.
 */
@Composable
internal fun MedicationDoseDialog(
    title: String,
    day: DoseDay,
    initialTime: LocalTime,
    initialQuantity: Double,
    formatters: DateTimeFormatterProvider,
    isAhead: (LocalDate, LocalTime) -> Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, LocalTime, Double) -> Unit,
) {
    var date by remember { mutableStateOf(day.date) }
    var time by remember { mutableStateOf(initialTime) }
    var amount by rememberSaveable { mutableStateOf(initialQuantity.asTyped()) }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }
    val quantity = amount.toAmount().takeIf { it > 0.0 }
    val ahead = isAhead(date, time)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Text(text = stringResource(R.string.medications_taken_at), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.fillMaxWidth()) {
                    if (day.movable) {
                        OpenVitalsOutlinedButton(onClick = { pickingDate = true }, modifier = Modifier.weight(1f)) {
                            Text(formatters.mediumDate().format(date))
                        }
                    }
                    OpenVitalsOutlinedButton(onClick = { pickingTime = true }, modifier = Modifier.weight(1f)) {
                        Text(formatters.shortTime().format(time))
                    }
                }
                if (ahead) {
                    Text(
                        text = stringResource(R.string.medications_time_ahead),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text(stringResource(R.string.medications_field_amount)) },
                    singleLine = true,
                    isError = quantity == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            OpenVitalsTextButton(onClick = { quantity?.let { onConfirm(date, time, it) } }, enabled = quantity != null && !ahead) {
                Text(stringResource(R.string.medications_taken))
            }
        },
        dismissButton = { OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (pickingDate) {
        HealthDatePickerDialog(
            selectedDate = date,
            onDismiss = { pickingDate = false },
            onConfirm = { picked ->
                pickingDate = false
                date = picked
            },
            latestDate = day.latest,
            earliestDate = day.earliest,
        )
    }
    if (pickingTime) {
        ManualEntryTimePickerDialog(
            selectedTime = time,
            onDismiss = { pickingTime = false },
            onConfirm = { picked ->
                pickingTime = false
                time = picked
            },
        )
    }
}

/** Which medication a dose beside the schedule is logged for: one row each, with its form and strength. */
@Composable
internal fun MedicationChoiceDialog(rows: List<AsNeededRow>, onDismiss: () -> Unit, onChoose: (AsNeededRow) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.medications_log_another)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.verticalScroll(rememberScrollState())) {
                rows.forEach { row ->
                    OpenVitalsListRow(
                        title = row.name,
                        supporting = row.strength?.let { strengthText(it, locale) },
                        icon = row.form.icon,
                        iconTint = medicationTint(row.color),
                        onClick = { onChoose(row) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { OpenVitalsTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * What the dialog of a dose asks of the screen it is on: the time now, the day it opens a dose
 * beside the schedule on and today, and what a day, a time and an amount would write.
 */
internal class DoseLogging(
    val timeNow: () -> LocalTime,
    val day: () -> LocalDate,
    val today: () -> LocalDate,
    val takenAt: (MedicationDoseRow, LocalTime) -> ZonedDateTime?,
    val takeAt: (MedicationDoseRow, LocalTime, Double) -> Unit,
    val asNeededAt: (LocalDate, LocalTime) -> ZonedDateTime?,
    val logAsNeededAt: (AsNeededRow, LocalDate, LocalTime, Double) -> Unit,
)

/**
 * The days a dose of [row] logged beside the schedule may be on, opening on [day]: from the
 * medication's first day to its last, and never after [today].
 */
internal fun asNeededDoseDay(row: AsNeededRow, day: LocalDate, today: LocalDate): DoseDay {
    val latest = row.lastDay?.let { minOf(it, today) } ?: today
    val earliest = row.firstDay?.let { minOf(it, latest) }
    val date = day.coerceAtMost(latest).let { date -> earliest?.let(date::coerceAtLeast) ?: date }
    return DoseDay(date = date, movable = true, earliest = earliest, latest = latest)
}

/**
 * The dialog for [target]. A dose already taken opens on the time and the amount it has; any other
 * on the time it is now and the amount the schedule asks for.
 */
@Composable
internal fun DoseEntry(target: DoseEntryTarget, logging: DoseLogging, formatters: DateTimeFormatterProvider, onDone: () -> Unit) {
    val now = remember(target) { logging.timeNow() }
    when (target) {
        is DoseEntryTarget.Dose -> MedicationDoseDialog(
            title = target.dose.name,
            day = DoseDay(target.dose.date),
            initialTime = target.dose.takenTime ?: now,
            initialQuantity = target.dose.quantity ?: 1.0,
            formatters = formatters,
            isAhead = { _, time -> logging.takenAt(target.dose, time) == null },
            onDismiss = onDone,
            onConfirm = { _, time, quantity ->
                logging.takeAt(target.dose, time, quantity)
                onDone()
            },
        )
        is DoseEntryTarget.AsNeeded -> MedicationDoseDialog(
            title = target.row.name,
            day = remember(target) { asNeededDoseDay(target.row, logging.day(), logging.today()) },
            initialTime = now,
            initialQuantity = target.row.offeredQuantity,
            formatters = formatters,
            isAhead = { date, time -> logging.asNeededAt(date, time) == null },
            onDismiss = onDone,
            onConfirm = { date, time, quantity ->
                logging.logAsNeededAt(target.row, date, time, quantity)
                onDone()
            },
        )
    }
}
