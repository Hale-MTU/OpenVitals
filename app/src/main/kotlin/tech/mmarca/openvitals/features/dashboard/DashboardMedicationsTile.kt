package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.DisplayValue
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.features.medications.MedicationsTileDisplay
import tech.mmarca.openvitals.features.medications.MedicationsTileDose
import tech.mmarca.openvitals.features.medications.labelRes
import tech.mmarca.openvitals.ui.components.AutoResizeText
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.ui.theme.accentSurfaceContainerColor

// The chart tiles' frame, so the two kinds of tile sit together.
private val TilePaddingHorizontal = 12.dp
private val TilePaddingVertical = 10.dp
private val TileIconSize = 28.dp
private val TileIconGlyphSize = 16.dp
private val TileIconGap = 10.dp
private val DoseLineGap = 2.dp
private val DoseMarkSize = 12.dp

/**
 * The medications tile. Small, it is one figure and what it is: the doses not logged, in the
 * colour of something missed; else the time of the next dose; else how many were taken today.
 * Given more room it lists today's doses with how each stands: the tall and the wide tile from
 * the first one still open, the large one the whole day. The dashboard is inside the app, so the
 * names show here, as they never do on the home-screen widget.
 */
internal fun MutableList<DashboardWidgetSpec>.addMedicationsTile(
    model: DashboardWidgetDisplayModel,
    title: String,
    meta: DashboardWidgetMeta,
    onClick: (() -> Unit)?,
) {
    add(
        DashboardWidgetSpec(model.id, title) { modifier, size ->
            val tile = model.medications
            val subtitle = tileSubtitle(tile)
            val subtitleColor = if (tile?.hasUnlogged == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            val value = model.value ?: DisplayValue("", "")
            if (tile == null || tile.doses.isEmpty() || size == DashboardWidgetSize.SMALL) {
                DashboardPillWidget(
                    title = title,
                    value = value,
                    icon = meta.icon,
                    accentColor = meta.accentColor,
                    subtitle = subtitle,
                    subtitleColor = subtitleColor,
                    modifier = modifier,
                    onClick = onClick,
                )
            } else {
                MedicationsDosesTile(
                    title = title,
                    value = value.text,
                    subtitle = subtitle,
                    subtitleColor = subtitleColor,
                    icon = meta.icon,
                    accentColor = meta.accentColor,
                    doses = tile.listedFor(size),
                    modifier = modifier,
                    onClick = onClick,
                )
            }
        },
    )
}

@Composable
private fun tileSubtitle(tile: MedicationsTileDisplay?): String = when {
    tile?.hasUnlogged == true -> stringResource(R.string.medications_not_logged)
    tile?.nextDose != null && tile.nextDoseTomorrow -> stringResource(R.string.medications_next_dose) + " · " + stringResource(R.string.medications_tomorrow)
    tile?.nextDose != null -> stringResource(R.string.medications_next_dose)
    else -> stringResource(R.string.medications_taken)
}

/** The large tile lists the whole day; a smaller one starts at the first dose still open, which is the one that matters. */
private fun MedicationsTileDisplay.listedFor(size: DashboardWidgetSize): List<MedicationsTileDose> {
    if (size == DashboardWidgetSize.LARGE) return doses
    val firstOpen = doses.indexOfFirst { it.isOpen }
    return if (firstOpen < 0) doses else doses.drop(firstOpen)
}

/** The figure at the top, and under it as many of the doses as fit at the user's font size. */
@Composable
private fun MedicationsDosesTile(
    title: String,
    value: String,
    subtitle: String,
    subtitleColor: Color,
    icon: ImageVector,
    accentColor: Color,
    doses: List<MedicationsTileDose>,
    modifier: Modifier,
    onClick: (() -> Unit)?,
) {
    val formatters = remember { DateTimeFormatterProvider() }
    OpenVitalsCard(modifier = modifier.fillMaxSize(), onClick = onClick, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = TilePaddingHorizontal, vertical = TilePaddingVertical)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(TileIconSize)
                        .background(
                            color = accentSurfaceContainerColor(accentColor, amoledAlpha = 0.16f, fallback = MaterialTheme.colorScheme.surfaceContainerHighest),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(TileIconGlyphSize))
                }
                Spacer(Modifier.width(TileIconGap))
                Column(modifier = Modifier.weight(1f)) {
                    AutoResizeText(text = title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.size(Spacing.xs))
            val lineStyle = MaterialTheme.typography.bodySmall
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
                // Line heights are in sp, so the count follows the user's font size.
                val fit = with(LocalDensity.current) { (maxHeight / (lineStyle.lineHeight.toDp() + DoseLineGap)).toInt().coerceIn(0, doses.size) }
                Column(verticalArrangement = Arrangement.spacedBy(DoseLineGap)) {
                    doses.take(fit).forEach { dose -> DoseLine(dose, formatters) }
                }
            }
        }
    }
}

@Composable
private fun DoseLine(dose: MedicationsTileDose, formatters: DateTimeFormatterProvider) {
    val (icon, tint) = when (dose.standing) {
        DoseStanding.TAKEN -> Icons.Filled.CheckCircle to MaterialTheme.colorScheme.primary
        DoseStanding.SKIPPED -> Icons.Outlined.Cancel to MaterialTheme.colorScheme.onSurfaceVariant
        DoseStanding.NOT_LOGGED -> Icons.Outlined.RadioButtonUnchecked to MaterialTheme.colorScheme.error
        else -> Icons.Outlined.RadioButtonUnchecked to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(imageVector = icon, contentDescription = stringResource(dose.standing.labelRes), tint = tint, modifier = Modifier.size(DoseMarkSize))
        Spacer(Modifier.width(Spacing.xs))
        Text(
            text = formatters.shortTime().format(dose.time) + " · " + dose.name,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
