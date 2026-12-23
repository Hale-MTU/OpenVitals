package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.SwitchRow
import tech.mmarca.openvitals.ui.theme.LayoutMetrics

private val LeadingIconSize = 20.dp

/** One switch: a workout with a GPS route takes the route's length as its distance. */
@Composable
internal fun RouteDistanceCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        SwitchRow(
            title = stringResource(R.string.settings_route_distance_title),
            body = stringResource(R.string.settings_route_distance_body),
            checked = enabled,
            onCheckedChange = onEnabledChange,
            icon = Icons.Outlined.Route,
            titleStyle = MaterialTheme.typography.titleSmall,
            contentPadding = PaddingValues(LayoutMetrics.cardPadding),
        )
    }
}
