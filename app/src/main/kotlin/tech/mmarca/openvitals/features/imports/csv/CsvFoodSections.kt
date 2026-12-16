package tech.mmarca.openvitals.features.imports.csv

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import java.util.Locale
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.manualentry.food.foodInputAmountText
import tech.mmarca.openvitals.features.manualentry.food.foodInputGrams
import tech.mmarca.openvitals.features.manualentry.food.isValidFoodAmountGrams
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.OptionDropdown
import tech.mmarca.openvitals.ui.theme.Spacing

/** Where the rows go: Health Connect, or the saved foods of the Log food screen. Mapping step only. */
@Composable
internal fun CsvTargetCard(
    target: CsvImportTarget,
    onTargetChange: (CsvImportTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg)) {
            OptionDropdown(
                label = stringResource(R.string.settings_csv_import_target_label),
                options = CsvImportTarget.entries,
                selected = target,
                optionText = { csvTargetLabel(it) },
                enabled = true,
                onSelect = { it?.let(onTargetChange) },
                allowNone = false,
            )
            if (target == CsvImportTarget.SAVED_FOODS) {
                Text(
                    text = stringResource(R.string.settings_csv_import_target_foods_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.sm),
                )
            }
        }
    }
}

/** The amount a food takes when its row states none. Grams, as the columns are labelled. Mapping step only. */
@Composable
internal fun CsvDefaultFoodAmountCard(
    grams: Double?,
    onGramsChange: (Double?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember { mutableStateOf(foodInputAmountText(grams, UnitSystem.METRIC)) }
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg)) {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    onGramsChange(foodInputGrams(it, UnitSystem.METRIC))
                },
                label = { Text(stringResource(R.string.settings_csv_import_food_default_amount_label)) },
                isError = grams?.let(::isValidFoodAmountGrams) != true,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("csv_default_food_amount"),
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                text = stringResource(R.string.settings_csv_import_food_default_amount_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The food amounts across the sample, as they will be saved. Confirm step only. */
@Composable
internal fun CsvFoodAmountRangeLine(sample: CsvSample, mapping: CsvImportMapping) {
    val amounts = remember(sample, mapping) { previewFoods(rows = sample.dataRows, mapping = mapping).map { it.amountGrams } }
    if (amounts.isEmpty()) return

    Text(
        text = stringResource(
            R.string.settings_csv_import_confirm_range,
            stringResource(R.string.settings_csv_import_role_food_amount),
            String.format(Locale.US, "%.1f g", amounts.min()),
            String.format(Locale.US, "%.1f g", amounts.max()),
        ),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(bottom = Spacing.xs),
    )
}
