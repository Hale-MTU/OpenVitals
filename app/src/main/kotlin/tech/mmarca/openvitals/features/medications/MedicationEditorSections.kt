package tech.mmarca.openvitals.features.medications

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.settings.SettingsSwitchRow
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.medical.SummaryField
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationProblem
import tech.mmarca.openvitals.domain.medication.MedicineSuggestion
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.features.manualentry.ManualEntryTimePickerDialog
import tech.mmarca.openvitals.features.manualentry.nutrition.MedicationNutrientsCard
import tech.mmarca.openvitals.features.medical.labelRes
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.HealthDatePickerDialog
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OpenVitalsListRow
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.components.foldToggle
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OptionDropdown
import tech.mmarca.openvitals.ui.theme.Spacing

private typealias Change = ((MedicationEditorUiState) -> MedicationEditorUiState) -> Unit

/** What the medication is: its name, its strength and its form. The rest is under "More details". */
@Composable
internal fun MedicationIdentitySection(
    state: MedicationEditorUiState,
    onChange: Change,
    onNameChange: (String) -> Unit,
    onPick: (MedicineSuggestion) -> Unit,
    onOpenMedicineNames: () -> Unit,
) {
    OpenVitalsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            TextEntry(R.string.medical_entry_name_medication, state.name, onValueChange = onNameChange)
            Problem(state, MedicationProblem.NAME_MISSING, R.string.medications_problem_name)
            MedicineSuggestions(state, onPick, onOpenMedicineNames)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                NumberEntry(R.string.medications_field_strength, state.strength, Modifier.weight(1f), KeyboardType.Decimal) { strength ->
                    onChange { it.copy(strength = strength) }
                }
                OutlinedTextField(
                    value = state.strengthUnit,
                    onValueChange = { unit -> onChange { it.copy(strengthUnit = unit) } },
                    label = { Text(stringResource(R.string.medical_entry_unit)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.weight(1f),
                )
            }
            Problem(state, MedicationProblem.STRENGTH_NOT_POSITIVE, R.string.medications_problem_strength)
            OptionDropdown(
                label = stringResource(R.string.medications_field_form),
                options = MedicationForm.entries,
                selected = state.form,
                optionText = { stringResource(it.labelRes) },
                enabled = true,
                onSelect = { form -> form?.let { picked -> onChange { it.copy(form = picked) } } },
                allowNone = false,
            )
        }
    }
}

/**
 * What the registers have for the name typed, and who published them. A tap takes the name, and
 * with it the substance and the codes the register gives.
 */
@Composable
private fun MedicineSuggestions(state: MedicationEditorUiState, onPick: (MedicineSuggestion) -> Unit, onOpenMedicineNames: () -> Unit) {
    if (state.suggestions.isEmpty()) return
    state.suggestions.forEach { suggestion ->
        OpenVitalsListRow(
            title = listOfNotNull(suggestion.name, suggestion.strength).joinToString(" · "),
            supporting = listOfNotNull(suggestion.activeIngredient, suggestion.form ?: suggestion.route).joinToString(" · ").ifEmpty { null },
            onClick = { onPick(suggestion) },
        )
    }
    Note(R.string.medications_catalog_hint)
    state.catalogSources.filter { it.name.isNotBlank() }.forEach { source ->
        Text(
            text = stringResource(R.string.medications_catalog_source, source.name, source.dataDate.orEmpty()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    // A medicine the lists do not have may be in a register the app cannot carry, such as Spain's.
    OpenVitalsTextButton(onClick = onOpenMedicineNames) { Text(stringResource(R.string.medications_registers_more)) }
}

/**
 * What most medications do without: a name of the user's own, a colour, the days it is taken
 * between, and a note. Folded until opened, and open from the start when any of them is set or
 * the dates are wrong, so nothing filled in is hidden.
 */
@Composable
internal fun MedicationDetailsSection(state: MedicationEditorUiState, onChange: Change) {
    val filled = state.nickname.isNotBlank() || state.note.isNotBlank() || state.color != null || state.endDate != null
    val wrong = MedicationProblem.END_BEFORE_START in state.problems
    var open by rememberSaveable { mutableStateOf(filled) }
    val shown = open || wrong
    OpenVitalsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Row(modifier = Modifier.fillMaxWidth().foldToggle(shown) { open = it }, verticalAlignment = Alignment.CenterVertically) {
                Text(text = stringResource(R.string.medications_more_details), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Icon(imageVector = if (shown) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
            }
            if (!shown) return@Column
            TextEntry(R.string.medications_field_nickname, state.nickname) { nickname -> onChange { it.copy(nickname = nickname) } }
            MedicationColorPicker(state.color) { color -> onChange { it.copy(color = color) } }
            DateEntry(R.string.medical_entry_date_started, state.startDate, optional = false) { date ->
                onChange { state -> state.copy(startDate = date ?: state.startDate) }
            }
            DateEntry(R.string.medical_entry_date_ended, state.endDate, optional = true) { date -> onChange { it.copy(endDate = date) } }
            Problem(state, MedicationProblem.END_BEFORE_START, R.string.medical_entry_end_before_start)
            TextEntry(SummaryField.NOTE.labelRes, state.note, singleLine = false) { note -> onChange { it.copy(note = note) } }
        }
    }
}

/** When it is taken: which days, and for a schedule with dose days, at which times and how much each time. */
@Composable
internal fun MedicationScheduleSection(
    state: MedicationEditorUiState,
    formatters: DateTimeFormatterProvider,
    onChange: Change,
    onAddTime: () -> Unit,
    onRemoveTime: (Int) -> Unit,
) {
    OpenVitalsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(text = stringResource(R.string.medications_schedule), style = MaterialTheme.typography.titleMedium)
            if (state.scheduleLocked) {
                Note(R.string.medications_schedule_locked)
                return@Column
            }
            OptionDropdown(
                label = stringResource(R.string.medications_schedule),
                options = ScheduleKind.entries,
                selected = state.kind,
                optionText = { stringResource(it.labelRes) },
                enabled = true,
                onSelect = { kind -> kind?.let { picked -> onChange { it.copy(kind = picked) } } },
                allowNone = false,
            )
            when (state.kind) {
                ScheduleKind.DAILY -> Unit
                ScheduleKind.WEEKDAYS -> {
                    WeekdayChips(state.days) { days -> onChange { it.copy(days = days) } }
                    Problem(state, MedicationProblem.NO_DAYS, R.string.medications_problem_no_days)
                }
                ScheduleKind.EVERY_N_DAYS -> {
                    NumberEntry(R.string.medications_field_interval, state.interval) { interval -> onChange { it.copy(interval = interval) } }
                    Problem(state, MedicationProblem.INTERVAL_OUT_OF_RANGE, R.string.medications_problem_interval)
                    DateEntry(R.string.medications_field_anchor, state.anchor, optional = false, allowFuture = true) { date ->
                        onChange { state -> state.copy(anchor = date ?: state.anchor) }
                    }
                }
                ScheduleKind.CYCLIC -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        NumberEntry(R.string.medications_field_days_on, state.daysOn, Modifier.weight(1f)) { days -> onChange { it.copy(daysOn = days) } }
                        NumberEntry(R.string.medications_field_days_off, state.daysOff, Modifier.weight(1f)) { days -> onChange { it.copy(daysOff = days) } }
                    }
                    Problem(state, MedicationProblem.CYCLE_OUT_OF_RANGE, R.string.medications_problem_cycle)
                    DateEntry(R.string.medications_field_anchor, state.anchor, optional = false, allowFuture = true) { date ->
                        onChange { state -> state.copy(anchor = date ?: state.anchor) }
                    }
                }
                ScheduleKind.AS_NEEDED ->
                    NumberEntry(R.string.medications_field_amount, state.asNeededQuantity, keyboard = KeyboardType.Decimal) { amount ->
                        onChange { it.copy(asNeededQuantity = amount) }
                    }
            }
            if (state.kind != ScheduleKind.AS_NEEDED) {
                DoseTimes(state, formatters, onChange, onAddTime, onRemoveTime)
                SettingsSwitchRow(
                    title = stringResource(R.string.medications_editor_remind),
                    body = stringResource(R.string.medications_editor_remind_body),
                    checked = state.remindMe,
                    onCheckedChange = { on -> onChange { it.copy(remindMe = on) } },
                )
            }
            Problem(state, MedicationProblem.QUANTITY_NOT_POSITIVE, R.string.medications_problem_quantity)
            if (state.isEdit) Note(R.string.medications_schedule_from_now)
        }
    }
}

/**
 * What one unit of a dose holds, as the label prints it. A dose marked as taken adds them to
 * nutrition, times its amount. Most medications have none, so it is a button until opened.
 */
@Composable
internal fun MedicationNutrientsSection(
    state: MedicationEditorUiState,
    onAdd: (NutritionNutrient) -> Unit,
    onAmountChange: (NutritionNutrient, String) -> Unit,
    onRemove: (NutritionNutrient) -> Unit,
    onUnitChange: (NutritionNutrient, Boolean) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (!open && state.nutrientRows.isEmpty()) {
        OpenVitalsOutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.medications_nutrients_add)) }
        return
    }
    MedicationNutrientsCard(
        rows = state.nutrientRows,
        hint = stringResource(R.string.medications_nutrients_hint),
        onAdd = onAdd,
        onAmountChange = onAmountChange,
        onRemove = onRemove,
        problem = stringResource(R.string.medications_problem_nutrient).takeIf { MedicationProblem.NUTRIENT_AMOUNT in state.problems },
        onUnitChange = onUnitChange,
    )
}

/** How many units are at home, and when to say there are few. Left blank, nothing is counted, and it is a button until opened. */
@Composable
internal fun MedicationSupplySection(state: MedicationEditorUiState, onChange: Change) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (!open && state.supplyLeft.isBlank() && MedicationProblem.SUPPLY_AMOUNT !in state.problems) {
        OpenVitalsOutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.medications_supply_count)) }
        return
    }
    DetailSectionCard(title = stringResource(R.string.medications_supply_title), modifier = Modifier.fillMaxWidth()) {
        Note(R.string.medications_supply_hint)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            NumberEntry(R.string.medications_field_supply_left, state.supplyLeft, Modifier.weight(1f), KeyboardType.Decimal) { left ->
                onChange { it.copy(supplyLeft = left) }
            }
            NumberEntry(R.string.medications_field_supply_remind, state.supplyRemindAt, Modifier.weight(1f), KeyboardType.Decimal) { remindAt ->
                onChange { it.copy(supplyRemindAt = remindAt) }
            }
        }
        Problem(state, MedicationProblem.SUPPLY_AMOUNT, R.string.medications_problem_supply)
    }
}

@Composable
private fun DoseTimes(
    state: MedicationEditorUiState,
    formatters: DateTimeFormatterProvider,
    onChange: Change,
    onAddTime: () -> Unit,
    onRemoveTime: (Int) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    Text(text = stringResource(R.string.medications_field_times), style = MaterialTheme.typography.labelLarge)
    state.times.forEachIndexed { index, dose ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            OpenVitalsOutlinedButton(onClick = { editing = index }, modifier = Modifier.weight(1f)) {
                Text(formatters.shortTime().format(dose.time))
            }
            NumberEntry(R.string.medications_field_amount, dose.quantity, Modifier.weight(1f), KeyboardType.Decimal) { amount ->
                onChange { it.copy(times = it.times.mapIndexed { at, time -> if (at == index) time.copy(quantity = amount) else time }) }
            }
            IconButton(onClick = { onRemoveTime(index) }, enabled = state.times.size > 1) {
                Icon(imageVector = Icons.Outlined.Close, contentDescription = stringResource(R.string.medications_remove_time))
            }
        }
    }
    Problem(state, MedicationProblem.NO_TIMES, R.string.medications_problem_no_times)
    Problem(state, MedicationProblem.DUPLICATE_TIME, R.string.medications_problem_duplicate_time)
    OpenVitalsOutlinedButton(onClick = onAddTime, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.medications_add_time)) }
    editing?.let { index ->
        state.times.getOrNull(index)?.let { dose ->
            ManualEntryTimePickerDialog(
                selectedTime = dose.time,
                onDismiss = { editing = null },
                onConfirm = { picked ->
                    editing = null
                    onChange { it.copy(times = it.times.mapIndexed { at, time -> if (at == index) time.copy(time = picked) else time }) }
                },
            )
        }
    }
}

@Composable
private fun WeekdayChips(selected: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        DayOfWeek.entries.forEach { day ->
            FilterChip(
                selected = day in selected,
                onClick = { onChange(if (day in selected) selected - day else selected + day) },
                label = { Text(day.getDisplayName(TextStyle.SHORT_STANDALONE, locale)) },
            )
        }
    }
}

@Composable
private fun TextEntry(@StringRes label: Int, value: String, singleLine: Boolean = true, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NumberEntry(
    @StringRes label: Int,
    value: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    keyboard: KeyboardType = KeyboardType.Number,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier,
    )
}

/** A date button. A date that is optional can be cleared; the picker stops at today unless [allowFuture]. */
@Composable
private fun DateEntry(@StringRes label: Int, date: LocalDate?, optional: Boolean, allowFuture: Boolean = true, onChange: (LocalDate?) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Text(text = stringResource(label), style = MaterialTheme.typography.labelLarge)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        OpenVitalsOutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
            Text(date?.let { DateTimeFormatterProvider().mediumDate().format(it) } ?: stringResource(R.string.medical_entry_date_not_set))
        }
        if (optional && date != null) {
            IconButton(onClick = { onChange(null) }) {
                Icon(imageVector = Icons.Outlined.Close, contentDescription = stringResource(R.string.medical_entry_clear_date))
            }
        }
    }
    if (picking) {
        HealthDatePickerDialog(
            selectedDate = date ?: LocalDate.now(),
            onDismiss = { picking = false },
            onConfirm = {
                picking = false
                onChange(it)
            },
            latestDate = if (allowFuture) null else LocalDate.now(),
        )
    }
}

/** Says why the last save was refused, beside the field it is about. */
@Composable
private fun Problem(state: MedicationEditorUiState, problem: MedicationProblem, @StringRes message: Int) {
    if (problem in state.problems) {
        Text(text = stringResource(message), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Note(@StringRes message: Int) {
    Text(text = stringResource(message), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@get:StringRes
private val ScheduleKind.labelRes: Int
    get() = when (this) {
        ScheduleKind.DAILY -> R.string.medications_schedule_daily
        ScheduleKind.WEEKDAYS -> R.string.medications_schedule_weekdays
        ScheduleKind.EVERY_N_DAYS -> R.string.medications_schedule_every_n
        ScheduleKind.CYCLIC -> R.string.medications_schedule_cyclic
        ScheduleKind.AS_NEEDED -> R.string.medical_timing_as_needed
    }
