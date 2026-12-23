package tech.mmarca.openvitals.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing

/** [insideGutter] is for a parent that already keeps the screen's distance from the edge. */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    insideGutter: Boolean = false,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // A heading, so a screen reader can jump from section to section.
        modifier = modifier
            .semantics { heading() }
            .then(if (insideGutter) Modifier else Modifier.padding(horizontal = LayoutMetrics.screenGutter))
            .padding(vertical = Spacing.sm),
    )
}
