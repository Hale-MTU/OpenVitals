package tech.mmarca.openvitals.features.medications

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.theme.DistanceColor
import tech.mmarca.openvitals.ui.theme.FloorsColor
import tech.mmarca.openvitals.ui.theme.HeartColor
import tech.mmarca.openvitals.ui.theme.MindfulnessColor
import tech.mmarca.openvitals.ui.theme.SleepColor
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.ui.theme.StepsColor
import tech.mmarca.openvitals.ui.theme.VitalsColor
import tech.mmarca.openvitals.ui.theme.WeightColor
import tech.mmarca.openvitals.ui.theme.WorkoutColor

/**
 * The colours a medication can be given, to tell it from the others in a list. A medication stores
 * the name, so a later palette can redraw the same choice; a name this build does not know reads
 * as no colour.
 */
internal val MedicationColors: List<Pair<String, Color>> = listOf(
    "red" to VitalsColor,
    "pink" to HeartColor,
    "orange" to WeightColor,
    "yellow" to FloorsColor,
    "green" to StepsColor,
    "teal" to WorkoutColor,
    "blue" to DistanceColor,
    "purple" to SleepColor,
    "mauve" to MindfulnessColor,
)

/** The colour stored under [name], or null for none and for a name unknown here. */
internal fun medicationColor(name: String?): Color? = MedicationColors.firstOrNull { it.first == name }?.second

/** The tint of a medication's icon: its own colour, else the quiet one every icon has. */
@Composable
internal fun medicationTint(name: String?): Color = medicationColor(name) ?: MaterialTheme.colorScheme.onSurfaceVariant

/** A row of swatches, the first of which is no colour. A swatch is named by its place, since the hue tells a screen reader's user nothing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MedicationColorPicker(selected: String?, onSelect: (String?) -> Unit) {
    Text(text = stringResource(R.string.medications_field_color), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        val none = stringResource(R.string.medications_color_none)
        Swatch(color = null, description = none, selected = medicationColor(selected) == null) { onSelect(null) }
        MedicationColors.forEachIndexed { index, (name, color) ->
            val description = stringResource(R.string.medications_color_option, index + 1)
            Swatch(color = color, description = description, selected = selected == name) { onSelect(name) }
        }
    }
}

@Composable
private fun Swatch(color: Color?, description: String, selected: Boolean, onClick: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(SwatchSize)
            .clip(CircleShape)
            .border(BorderStroke(if (selected) SelectedRing else PlainRing, ring), CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description },
    ) {
        if (color == null) {
            Icon(imageVector = Icons.Outlined.Block, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Box(modifier = Modifier.size(SwatchSize - SwatchInset).clip(CircleShape).background(color))
        }
    }
}

private val SwatchSize = 48.dp
private val SwatchInset = 14.dp
private val SelectedRing = 3.dp
private val PlainRing = 1.dp
