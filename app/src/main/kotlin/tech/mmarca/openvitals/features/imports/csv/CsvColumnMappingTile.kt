package tech.mmarca.openvitals.features.imports.csv

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.model.NutritionNutrientGroup
import tech.mmarca.openvitals.features.nutrition.titleRes
import tech.mmarca.openvitals.ui.components.OpenVitalsCard

/**
 * One CSV column's role and value-interpretation editor. [labelHint] is set
 * for a body position or cuff location column: the words it accepts, and the
 * sampled ones it does not. [target] decides which roles are offered.
 */
@Composable
internal fun CsvColumnMappingTile(
    header: String,
    samples: List<String>,
    mapping: CsvColumnMapping,
    onSetRole: (CsvColumnRole, CsvImportMetric?) -> Unit,
    onSetNutrient: (NutritionNutrient) -> Unit,
    onSetBloodPressurePart: (CsvBloodPressurePart) -> Unit,
    onSetSleepPart: (CsvSleepPart) -> Unit,
    onSetInterpretation: (CsvValueInterpretation) -> Unit,
    modifier: Modifier = Modifier,
    labelHint: CsvBloodPressureLabelHint? = null,
    target: CsvImportTarget = CsvImportTarget.HEALTH_CONNECT,
    onSetFoodAmount: () -> Unit = {},
) {
    val spec = mapping.metric?.takeIf { mapping.isMetric }?.let { CsvMetricCatalog[it] }
    val nutrient = mapping.nutrient?.takeIf { mapping.isNutrient }
    val sleepPart = mapping.sleepPart?.takeIf { mapping.isSleep }
    val interpretations = spec?.interpretations
        ?: nutrient?.let(::csvNutrientInterpretations)
        ?: sleepPart?.let(::csvSleepInterpretations)
        ?: CsvFoodAmountInterpretations.takeIf { mapping.isFoodAmount }

    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(header, style = MaterialTheme.typography.titleSmall)
            if (samples.isNotEmpty()) {
                Text(
                    text = samples.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))

            CsvColumnRoleField(
                mapping = mapping,
                target = target,
                onSetRole = onSetRole,
                onSetNutrient = onSetNutrient,
                onSetBloodPressurePart = onSetBloodPressurePart,
                onSetSleepPart = onSetSleepPart,
                onSetFoodAmount = onSetFoodAmount,
            )
            if (mapping.isBloodPressure && mapping.bloodPressurePart?.isPressure == true) {
                CsvColumnHint(R.string.settings_csv_import_bp_pressure_hint)
            }
            if (sleepPart != null) {
                CsvColumnHint(R.string.settings_csv_import_sleep_hint)
            }
            if (labelHint != null) {
                CsvBloodPressureLabelHintText(labelHint)
            }

            if (interpretations != null) {
                Spacer(Modifier.height(8.dp))
                CsvColumnValueField(
                    selected = mapping.effectiveInterpretation ?: interpretations.first(),
                    choices = interpretations,
                    onSelect = onSetInterpretation,
                )
                if (mapping.effectiveInterpretation?.needsRowWeight == true) {
                    CsvColumnHint(R.string.settings_csv_import_mass_share_hint)
                }
                if (spec?.isInterval == true) {
                    CsvColumnHint(R.string.settings_csv_import_interval_end_hint)
                }
                if (nutrient != null) {
                    CsvColumnHint(R.string.settings_csv_import_nutrient_hint)
                }
                if (mapping.isFoodAmount) {
                    CsvColumnHint(R.string.settings_csv_import_food_amount_hint)
                }
                if (sleepPart != null) {
                    CsvColumnHint(R.string.settings_csv_import_sleep_duration_hint)
                }
            }
        }
    }
}

/**
 * The column's role: not imported, a timestamp, a metric, a blood pressure
 * or sleep part, or a nutrient under its section. Saved foods have no time and
 * measure nothing, so there only the food's name, amount and nutrients are left.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CsvColumnRoleField(
    mapping: CsvColumnMapping,
    target: CsvImportTarget,
    onSetRole: (CsvColumnRole, CsvImportMetric?) -> Unit,
    onSetNutrient: (NutritionNutrient) -> Unit,
    onSetBloodPressurePart: (CsvBloodPressurePart) -> Unit,
    onSetSleepPart: (CsvSleepPart) -> Unit,
    onSetFoodAmount: () -> Unit,
) {
    var roleExpanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = roleExpanded,
        onExpandedChange = { roleExpanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = roleValueLabel(mapping),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = roleExpanded) },
            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = roleExpanded,
            onDismissRequest = { roleExpanded = false },
        ) {
            val choose: (() -> Unit) -> Unit = { select ->
                roleExpanded = false
                select()
            }
            CsvRoleMenuItem(stringResource(R.string.settings_csv_import_role_ignore)) {
                choose { onSetRole(CsvColumnRole.IGNORE, null) }
            }
            if (target == CsvImportTarget.HEALTH_CONNECT) {
                CsvMeasurementRoleItems(
                    onSetRole = { role, metric -> choose { onSetRole(role, metric) } },
                    onSetBloodPressurePart = { part -> choose { onSetBloodPressurePart(part) } },
                    onSetSleepPart = { part -> choose { onSetSleepPart(part) } },
                )
            }
            HorizontalDivider()
            // The nutrients under the nutrition screen's own sections; the first is "Nutrition".
            NutritionNutrientGroup.entries.forEach { group ->
                CsvRoleMenuHeader(stringResource(group.titleRes()))
                if (group == NutritionNutrientGroup.OVERVIEW) {
                    CsvRoleMenuItem(stringResource(R.string.settings_csv_import_role_food_name)) {
                        choose { onSetRole(CsvColumnRole.FOOD_NAME, null) }
                    }
                    if (target == CsvImportTarget.SAVED_FOODS) {
                        CsvRoleMenuItem(stringResource(R.string.settings_csv_import_role_food_amount)) {
                            choose(onSetFoodAmount)
                        }
                    }
                }
                NutritionNutrient.entries.filter { it.group == group }.forEach { choice ->
                    CsvRoleMenuItem(stringResource(choice.titleRes())) { choose { onSetNutrient(choice) } }
                }
            }
        }
    }
}

/** The roles of something that happened at a time: its dates, the metrics, and the parts of a reading or a night. */
@Composable
private fun CsvMeasurementRoleItems(
    onSetRole: (CsvColumnRole, CsvImportMetric?) -> Unit,
    onSetBloodPressurePart: (CsvBloodPressurePart) -> Unit,
    onSetSleepPart: (CsvSleepPart) -> Unit,
) {
    CsvRoleMenuItem(stringResource(R.string.settings_csv_import_role_timestamp)) {
        onSetRole(CsvColumnRole.TIMESTAMP, null)
    }
    CsvRoleMenuItem(stringResource(R.string.settings_csv_import_role_end_timestamp)) {
        onSetRole(CsvColumnRole.END_TIMESTAMP, null)
    }
    CsvImportMetric.entries.forEach { metric ->
        CsvRoleMenuItem(csvMetricLabel(metric)) { onSetRole(CsvColumnRole.METRIC, metric) }
    }
    HorizontalDivider()
    // The parts of one reading, which the row's columns make together.
    CsvRoleMenuHeader(stringResource(R.string.metric_blood_pressure))
    CsvBloodPressurePart.entries.forEach { part ->
        CsvRoleMenuItem(csvBloodPressurePartLabel(part)) { onSetBloodPressurePart(part) }
    }
    HorizontalDivider()
    // The parts of one session, which the row's columns make together.
    CsvRoleMenuHeader(stringResource(R.string.metric_sleep))
    CsvSleepPart.entries.forEach { part ->
        CsvRoleMenuItem(csvSleepPartLabel(part)) { onSetSleepPart(part) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CsvRoleMenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = onClick,
        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
    )
}

/** How the column's numbers are read: their unit, or what they derive from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CsvColumnValueField(
    selected: CsvValueInterpretation,
    choices: List<CsvValueInterpretation>,
    onSelect: (CsvValueInterpretation) -> Unit,
) {
    var valueExpanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = valueExpanded,
        onExpandedChange = { valueExpanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = csvInterpretationLabel(selected),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.settings_csv_import_value_label)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = valueExpanded) },
            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = valueExpanded,
            onDismissRequest = { valueExpanded = false },
        ) {
            choices.forEach { interpretation ->
                DropdownMenuItem(
                    text = { Text(csvInterpretationLabel(interpretation)) },
                    onClick = {
                        valueExpanded = false
                        onSelect(interpretation)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

@Composable
private fun CsvColumnHint(@StringRes textRes: Int) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

/** The words a body position or cuff location column accepts, then the sampled ones it does not. */
@Composable
private fun CsvBloodPressureLabelHintText(hint: CsvBloodPressureLabelHint) {
    Text(
        text = stringResource(R.string.settings_csv_import_bp_label_hint, hint.accepted.joinToString(", ")),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
    if (hint.unrecognised.isNotEmpty()) {
        Text(
            text = stringResource(
                R.string.settings_csv_import_bp_label_unrecognised,
                hint.unrecognised.joinToString(", "),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** A section title in the role menu. Not a choice. */
@Composable
private fun CsvRoleMenuHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun roleValueLabel(mapping: CsvColumnMapping): String = when (mapping.role) {
    CsvColumnRole.TIMESTAMP -> stringResource(R.string.settings_csv_import_role_timestamp)
    CsvColumnRole.END_TIMESTAMP -> stringResource(R.string.settings_csv_import_role_end_timestamp)
    CsvColumnRole.METRIC -> mapping.metric?.let { csvMetricLabel(it) }
        ?: stringResource(R.string.settings_csv_import_role_ignore)
    CsvColumnRole.NUTRIENT -> stringResource(
        mapping.nutrient?.titleRes() ?: R.string.settings_csv_import_role_ignore,
    )
    CsvColumnRole.FOOD_NAME -> stringResource(R.string.settings_csv_import_role_food_name)
    CsvColumnRole.FOOD_AMOUNT -> stringResource(R.string.settings_csv_import_role_food_amount)
    CsvColumnRole.BLOOD_PRESSURE -> mapping.bloodPressurePart?.let { csvBloodPressurePartLabel(it) }
        ?: stringResource(R.string.settings_csv_import_role_ignore)
    CsvColumnRole.SLEEP -> mapping.sleepPart?.let { csvSleepPartLabel(it) }
        ?: stringResource(R.string.settings_csv_import_role_ignore)
    CsvColumnRole.IGNORE -> stringResource(R.string.settings_csv_import_role_ignore)
}
