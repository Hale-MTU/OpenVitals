package tech.mmarca.openvitals.features.manualentry.nutrition

import android.content.res.Resources
import java.math.BigDecimal
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.NutrientLabelUnit
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.model.labelUnit
import tech.mmarca.openvitals.domain.model.microgramsPerInternationalUnit
import tech.mmarca.openvitals.features.nutrition.titleRes
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsSurface
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.Spacing

// The nutrient rows of the drink and food forms. The strings keep their
// hydration_ names: they were translated before foods shared them.

/** Health Connect refuses a larger value per nutrient. */
internal const val MaxNutrientInputValue = 10000.0

private val NutrientRowGap = 6.dp
private val NutrientButtonIconSize = 18.dp
private val NutrientChooserMaxHeight = 420.dp
private val NutrientChoiceBorderWidth = 1.dp

internal fun isValidNutrientInputValue(value: Double): Boolean =
    value > 0.0 &&
        value <= MaxNutrientInputValue &&
        value.isFinite()

/**
 * One nutrient of a food or drink being edited. The text is what the user typed, in the unit a
 * label prints the nutrient in, or in international units when [inInternationalUnits] is set for
 * a nutrient that has them.
 */
data class NutrientInputRow(
    val nutrient: NutritionNutrient,
    val amountText: String = "",
    val inInternationalUnits: Boolean = false,
)

/** Orders nutrients by their localized title, so the rows and the chooser read alphabetically. */
internal fun nutrientTitleComparator(resources: Resources): Comparator<NutritionNutrient> =
    Comparator { first, second ->
        resources.getString(first.titleRes()).compareTo(
            other = resources.getString(second.titleRes()),
            ignoreCase = true,
        )
    }

internal fun Map<NutritionNutrient, Double>.toNutrientInputRows(
    comparator: Comparator<NutritionNutrient>,
): List<NutrientInputRow> =
    entries
        .sortedWith { first, second -> comparator.compare(first.key, second.key) }
        .map { (nutrient, value) -> NutrientInputRow(nutrient = nutrient, amountText = nutrient.inputText(value)) }

internal fun List<NutrientInputRow>.sortedByTitle(
    comparator: Comparator<NutritionNutrient>,
): List<NutrientInputRow> =
    sortedWith { first, second -> comparator.compare(first.nutrient, second.nutrient) }

/** A blank row is skipped. Null when a filled row does not parse or is out of range. */
internal fun List<NutrientInputRow>.parsedNutrientValues(): Map<NutritionNutrient, Double>? {
    val filled = filter { it.amountText.isNotBlank() }
    val values = filled.mapNotNull { row ->
        row.storedValueOrNull()?.let { row.nutrient to it }
    }
    return values.toMap().takeIf { it.size == filled.size }
}

/**
 * What the typed amount stores as: grams, or kcal for energy. Null when it does not parse or
 * is out of range. The decimal point moves exactly, so 15 µg is 0.000015 g, not 1.4999…e-5.
 */
internal fun NutrientInputRow.storedValueOrNull(): Double? {
    val typed = amountText.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
    // An amount in IU is first made µg, exactly: 1000 IU of vitamin D is 25 µg.
    val perIu = nutrient.microgramsPerInternationalUnit?.takeIf { inInternationalUnits }
    val grams = if (perIu != null) typed.multiply(perIu).movePointLeft(MicrogramShift) else typed.movePointLeft(nutrient.labelUnit.decimalShift)
    return grams.toDouble().takeIf(::isValidNutrientInputValue)
}

private val MicrogramShift = NutrientLabelUnit.MICROGRAM.decimalShift

/** A stored amount in the field's unit: 0.000015 g of vitamin K reads "15", 120.0 g reads "120". */
internal fun NutritionNutrient.inputText(storedValue: Double): String =
    BigDecimal.valueOf(storedValue)
        .movePointRight(labelUnit.decimalShift)
        .stripTrailingZeros()
        .toPlainString()

/**
 * [onRemove] null keeps the row: the nutrition form's main nutrients are always there. With
 * [onUnitChanged], a nutrient a label may print in IU offers both units; the text typed stays.
 */
@Composable
internal fun NutrientAmountRow(
    row: NutrientInputRow,
    onAmountChanged: (String) -> Unit,
    onRemove: (() -> Unit)?,
    enabled: Boolean = true,
    onUnitChanged: ((inInternationalUnits: Boolean) -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(row.nutrient.titleRes()),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            if (onUnitChanged != null && row.nutrient.microgramsPerInternationalUnit != null) {
                FilterChip(
                    selected = !row.inInternationalUnits,
                    onClick = { onUnitChanged(false) },
                    enabled = enabled,
                    label = { Text(row.nutrient.labelUnit.symbol) },
                )
                FilterChip(
                    selected = row.inInternationalUnits,
                    onClick = { onUnitChanged(true) },
                    enabled = enabled,
                    label = { Text(stringResource(R.string.nutrient_unit_iu)) },
                    modifier = Modifier.padding(start = NutrientRowGap),
                )
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, enabled = enabled) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                    )
                }
            }
        }
        OutlinedTextField(
            value = row.amountText,
            onValueChange = onAmountChanged,
            enabled = enabled,
            label = { Text(if (row.inInternationalUnits && row.nutrient.microgramsPerInternationalUnit != null) stringResource(R.string.nutrient_amount_iu) else nutrientAmountLabel(row.nutrient)) },
            isError = row.amountText.isNotBlank() && row.storedValueOrNull() == null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("nutrient_amount_${row.nutrient.name}"),
        )
    }
}

@Composable
internal fun AddNutrientButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @StringRes labelRes: Int = R.string.hydration_custom_drink_add_nutrient,
) {
    OpenVitalsOutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
    ) {
        Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = null,
            modifier = Modifier.size(NutrientButtonIconSize),
        )
        Text(
            text = stringResource(labelRes),
            modifier = Modifier.padding(start = NutrientRowGap),
        )
    }
}

@Composable
internal fun NutrientChooserDialog(
    availableNutrients: List<NutritionNutrient>,
    onDismiss: () -> Unit,
    onSelectNutrient: (NutritionNutrient) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.hydration_custom_drink_add_nutrient))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = NutrientChooserMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(NutrientRowGap),
            ) {
                availableNutrients.forEach { nutrient ->
                    NutrientChoiceRow(
                        nutrient = nutrient,
                        onClick = { onSelectNutrient(nutrient) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            OpenVitalsTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun NutrientChoiceRow(
    nutrient: NutritionNutrient,
    onClick: () -> Unit,
) {
    OpenVitalsSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.md),
        border = BorderStroke(NutrientChoiceBorderWidth, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            text = stringResource(nutrient.titleRes()),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun nutrientAmountLabel(nutrient: NutritionNutrient): String =
    when (nutrient.labelUnit) {
        NutrientLabelUnit.KCAL -> stringResource(R.string.hydration_custom_drink_amount_kcal)
        NutrientLabelUnit.GRAM -> stringResource(R.string.hydration_custom_drink_amount_grams)
        NutrientLabelUnit.MILLIGRAM -> stringResource(R.string.nutrient_amount_milligrams)
        NutrientLabelUnit.MICROGRAM -> stringResource(R.string.nutrient_amount_micrograms)
    }

/**
 * What one unit of a medication holds: a card of nutrient rows, the chooser to add one, [hint]
 * under the title, and [problem] when the last save was refused for an amount. The medication
 * form and the medical record form share it.
 */
@Composable
internal fun MedicationNutrientsCard(
    rows: List<NutrientInputRow>,
    hint: String,
    onAdd: (NutritionNutrient) -> Unit,
    onAmountChange: (NutritionNutrient, String) -> Unit,
    onRemove: (NutritionNutrient) -> Unit,
    modifier: Modifier = Modifier,
    problem: String? = null,
    onUnitChange: ((NutritionNutrient, Boolean) -> Unit)? = null,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current
    val available = remember(rows, resources) {
        val chosen = rows.map { it.nutrient }.toSet()
        NutritionNutrient.entries.filterNot { it in chosen }.sortedWith(nutrientTitleComparator(resources))
    }
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(text = stringResource(R.string.food_nutrients), style = MaterialTheme.typography.titleMedium)
            Text(text = hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            rows.forEach { row ->
                NutrientAmountRow(
                    row = row,
                    onAmountChanged = { amount -> onAmountChange(row.nutrient, amount) },
                    onRemove = { onRemove(row.nutrient) },
                    onUnitChanged = onUnitChange?.let { change -> { inIu -> change(row.nutrient, inIu) } },
                )
            }
            problem?.let { Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            AddNutrientButton(enabled = available.isNotEmpty(), onClick = { choosing = true })
        }
    }
    if (choosing) {
        NutrientChooserDialog(
            availableNutrients = available,
            onDismiss = { choosing = false },
            onSelectNutrient = { nutrient ->
                choosing = false
                onAdd(nutrient)
            },
        )
    }
}

/** The rows for what [nutrients] holds, in the order of the nutrients, each as its label prints it. */
internal fun Map<NutritionNutrient, Double>.toMedicationNutrientRows(): List<NutrientInputRow> =
    entries.sortedBy { it.key.ordinal }.map { (nutrient, value) -> NutrientInputRow(nutrient, nutrient.inputText(value)) }

/** [rows] with a row for [nutrient], last and empty, unless it has one. */
internal fun List<NutrientInputRow>.adding(nutrient: NutritionNutrient): List<NutrientInputRow> =
    if (any { it.nutrient == nutrient }) this else this + NutrientInputRow(nutrient)

internal fun List<NutrientInputRow>.withAmount(nutrient: NutritionNutrient, amount: String): List<NutrientInputRow> =
    map { if (it.nutrient == nutrient) it.copy(amountText = amount) else it }

internal fun List<NutrientInputRow>.withInternationalUnits(nutrient: NutritionNutrient, inInternationalUnits: Boolean): List<NutrientInputRow> =
    map { if (it.nutrient == nutrient) it.copy(inInternationalUnits = inInternationalUnits) else it }

internal fun List<NutrientInputRow>.without(nutrient: NutritionNutrient): List<NutrientInputRow> =
    filterNot { it.nutrient == nutrient }
