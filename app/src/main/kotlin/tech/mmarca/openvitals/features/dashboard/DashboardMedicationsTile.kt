package tech.mmarca.openvitals.features.dashboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DisplayValue

/**
 * The medications tile: one figure and what it is. Doses not logged lead, in the colour of
 * something missed; else the time of the next dose; else how many were taken today.
 */
internal fun MutableList<DashboardWidgetSpec>.addMedicationsTile(
    model: DashboardWidgetDisplayModel,
    title: String,
    meta: DashboardWidgetMeta,
    onClick: (() -> Unit)?,
) {
    add(
        DashboardWidgetSpec(model.id, title) { modifier, _ ->
            val tile = model.medications
            DashboardPillWidget(
                title = title,
                value = model.value ?: DisplayValue("", ""),
                icon = meta.icon,
                accentColor = meta.accentColor,
                subtitle = stringResource(
                    when {
                        tile?.hasUnlogged == true -> R.string.medications_not_logged
                        tile?.nextDose != null -> R.string.medications_next_dose
                        else -> R.string.medications_taken
                    },
                ),
                subtitleColor = if (tile?.hasUnlogged == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier,
                onClick = onClick,
            )
        },
    )
}
