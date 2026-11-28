package tech.mmarca.openvitals.features.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

private val DashboardEditControlInset = 6.dp
private val DashboardEditControlSize = 48.dp
private val DashboardEditControlGlyphSize = 18.dp

/**
 * The buttons edit mode lays over a tile: remove at the end corner, change
 * size at the start one. Opposite corners, so a small tile keeps its middle
 * free for the drag. Their labels are the tile's accessibility actions too,
 * which is why the icons carry no description of their own.
 */
@Composable
internal fun BoxScope.DashboardWidgetEditControls(
    removeLabel: String,
    onRemove: () -> Unit,
    resizeLabel: String,
    /** Null when the tile has a single size. */
    onResize: (() -> Unit)?,
) {
    if (onResize != null) {
        DashboardWidgetEditControl(
            icon = Icons.Outlined.AspectRatio,
            label = resizeLabel,
            onClick = onResize,
            modifier = Modifier.align(Alignment.TopStart),
        )
    }
    DashboardWidgetEditControl(
        icon = Icons.Outlined.Close,
        label = removeLabel,
        onClick = onRemove,
        modifier = Modifier.align(Alignment.TopEnd),
    )
}

@Composable
private fun DashboardWidgetEditControl(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .padding(DashboardEditControlInset)
            .size(DashboardEditControlSize)
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                shape = CircleShape,
            )
            .clickable(
                onClickLabel = label,
                onClick = onClick,
            ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(DashboardEditControlGlyphSize),
        )
    }
}
