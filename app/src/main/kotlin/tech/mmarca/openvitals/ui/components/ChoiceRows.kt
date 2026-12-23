package tech.mmarca.openvitals.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * One choice of a group: the radio button, its [title] and an optional [body], as one control.
 * A `selectable` row gets no minimum size from Material, so the row sets the 48dp itself. Put the
 * rows in a `Column(Modifier.selectableGroup())`.
 */
@Composable
fun RadioRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    enabled: Boolean = true,
    titleStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    contentPadding: PaddingValues = PaddingValues(vertical = Spacing.xs),
) {
    ChoiceRow(
        title = title,
        body = body,
        titleStyle = titleStyle,
        contentPadding = contentPadding,
        modifier = modifier.selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = onSelect,
        ),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
    }
}

/** A checkbox, its [title] and an optional [body], as one control of at least 48dp. */
@Composable
fun CheckRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    enabled: Boolean = true,
    titleStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    contentPadding: PaddingValues = PaddingValues(vertical = Spacing.xs),
) {
    ChoiceRow(
        title = title,
        body = body,
        titleStyle = titleStyle,
        contentPadding = contentPadding,
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = onCheckedChange,
        ),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    body: String?,
    titleStyle: TextStyle,
    contentPadding: PaddingValues,
    modifier: Modifier,
    control: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = LayoutMetrics.minTouchTarget)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row reacts; the control only shows the state.
        control()
        Column(modifier = Modifier.weight(1f).padding(start = Spacing.md)) {
            Text(text = title, style = titleStyle)
            if (body != null) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
