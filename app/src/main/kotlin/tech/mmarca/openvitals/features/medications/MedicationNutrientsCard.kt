package tech.mmarca.openvitals.features.medications

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.math.BigDecimal
import java.util.Locale
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.domain.model.labelUnit
import tech.mmarca.openvitals.features.nutrition.titleRes
import tech.mmarca.openvitals.ui.components.DetailRow
import tech.mmarca.openvitals.ui.components.DetailSectionCard
import tech.mmarca.openvitals.ui.components.InlineGrantPrompt
import tech.mmarca.openvitals.ui.components.rememberHealthConnectPermissionLauncher

/**
 * What one unit of the medication holds, in the units its label prints, and the way to let
 * OpenVitals write nutrition when it may not, since a dose taken then adds nothing to it.
 * Nothing shows for a medication that holds no nutrients.
 */
@Composable
internal fun MedicationNutrientsCard(
    nutrients: Map<NutritionNutrient, Double>,
    canWrite: Boolean,
    permissions: Set<String>,
    onLookAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (nutrients.isEmpty()) return
    val locale = LocalConfiguration.current.locales[0]
    val launcher = rememberHealthConnectPermissionLauncher(onResult = onLookAgain)
    // Back from Health Connect's settings: the answer may have changed.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (!canWrite) onLookAgain() }
    val rows = remember(nutrients) { nutrients.entries.sortedBy { it.key.ordinal } }
    DetailSectionCard(title = stringResource(R.string.food_nutrients), modifier = modifier) {
        Text(
            text = stringResource(R.string.medications_nutrients_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        rows.forEach { (nutrient, value) ->
            DetailRow(label = stringResource(nutrient.titleRes()), value = labelAmountText(nutrient, value, locale))
        }
        if (!canWrite) {
            InlineGrantPrompt(
                message = stringResource(R.string.medications_nutrients_needs_access),
                actionLabel = stringResource(R.string.action_grant),
                onGrant = { launcher.launch(permissions) },
            )
        }
    }
}

/** A stored amount as the label prints it: 0.000025 g of vitamin D reads "25 µg". */
private fun labelAmountText(nutrient: NutritionNutrient, storedValue: Double, locale: Locale): String {
    val unit = nutrient.labelUnit
    val inLabelUnit = BigDecimal.valueOf(storedValue).movePointRight(unit.decimalShift).toDouble()
    return "${amountText(inLabelUnit, locale)} ${unit.symbol}"
}
