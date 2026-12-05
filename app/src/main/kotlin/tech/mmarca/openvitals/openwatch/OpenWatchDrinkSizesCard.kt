package tech.mmarca.openvitals.openwatch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.data.repository.contract.WatchDrinkSizesPreferences
import tech.mmarca.openvitals.domain.preferences.UnitQuantity
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.manualentry.hydration.hydrationInputAmountText
import tech.mmarca.openvitals.features.manualentry.hydration.hydrationInputMilliliters
import tech.mmarca.openvitals.features.manualentry.hydration.hydrationInputUnitLabel
import tech.mmarca.openvitals.ui.components.OpenVitalsCard

/**
 * Settings, OpenWatch: the three drink sizes a Garmin watch's hydration widget offers. The watch
 * asks OpenWatch for them at each sync, so what is saved here is on the watch after the next one.
 * Typed in the hydration unit, kept in whole milliliters.
 */
@Composable
internal fun OpenWatchDrinkSizesCard(
    chosenMilliliters: List<Int>?,
    unitFormatter: UnitFormatter,
    onSave: (List<Int>) -> Unit,
    onRemove: () -> Unit,
) {
    val unitSystem = unitFormatter.unitSystem(UnitQuantity.HYDRATION)
    val unit = hydrationInputUnitLabel(unitSystem)
    // Keyed on what is kept and on the unit, so a save, a removal and a unit switch rewrite the
    // fields, and typing does not.
    val texts = List(WatchDrinkSizesPreferences.COUNT) { index ->
        rememberSaveable(chosenMilliliters, unitSystem) {
            mutableStateOf(chosenMilliliters?.let { hydrationInputAmountText(it[index].toDouble(), unitFormatter) }.orEmpty())
        }
    }
    val typed = watchDrinkSizesOf(texts.map { it.value }, unitSystem)

    OpenVitalsCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = stringResource(R.string.openwatch_drink_sizes_title), style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(R.string.openwatch_drink_sizes_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            texts.forEachIndexed { index, text ->
                OutlinedTextField(
                    value = text.value,
                    onValueChange = { next -> text.value = next.filter { it.isDigit() || it == '.' || it == ',' }.take(MaxFieldLength) },
                    label = { Text(stringResource(R.string.openwatch_drink_size_label, index + 1)) },
                    suffix = { Text(unit) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (unitSystem == UnitSystem.METRIC) KeyboardType.Number else KeyboardType.Decimal,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (typed == null && texts.any { it.value.isNotBlank() }) {
                Text(
                    text = stringResource(
                        R.string.hydration_drink_invalid_amount_range,
                        "${watchDrinkSizeBound(WatchDrinkSizesPreferences.MIN_MILLILITERS, unitSystem)} $unit",
                        "${watchDrinkSizeBound(WatchDrinkSizesPreferences.MAX_MILLILITERS, unitSystem)} $unit",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { typed?.let(onSave) }, enabled = typed != null && typed != chosenMilliliters) {
                    Text(stringResource(R.string.action_save))
                }
                if (chosenMilliliters != null) {
                    OutlinedButton(onClick = onRemove) { Text(stringResource(R.string.action_remove)) }
                }
            }
        }
    }
}

/** The fields' sizes in whole milliliters, or null unless each is a size the watch can be given. */
internal fun watchDrinkSizesOf(texts: List<String>, unitSystem: UnitSystem): List<Int>? =
    texts
        .map { text -> hydrationInputMilliliters(text, unitSystem)?.takeIf { it.isFinite() }?.roundToInt() ?: return null }
        .takeIf { WatchDrinkSizesPreferences.accepts(it) }

/**
 * A bound of the range in the field's unit, as input text. In fluid ounces it is the nearest
 * tenth inside the range, so every size the message names is taken.
 */
internal fun watchDrinkSizeBound(milliliters: Int, unitSystem: UnitSystem): String = when (unitSystem) {
    UnitSystem.METRIC -> milliliters.toString()
    UnitSystem.IMPERIAL -> if (milliliters == WatchDrinkSizesPreferences.MIN_MILLILITERS) "0.1" else "169"
}

/** "5000" and "169.0" both fit. */
private const val MaxFieldLength = 5
