package tech.mmarca.openvitals.features.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.components.SwitchRow
import tech.mmarca.openvitals.ui.theme.LayoutMetrics

/**
 * Whether what the user drinks counts in Daily Readiness, Body Energy and the stress
 * estimate. The whole row is the switch, so it reads as one control.
 */
@Composable
internal fun CountHydrationCard(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        SwitchRow(
            title = stringResource(R.string.settings_count_hydration_title),
            body = stringResource(R.string.settings_count_hydration_body),
            checked = checked,
            onCheckedChange = onCheckedChange,
            titleStyle = MaterialTheme.typography.titleSmall,
            contentPadding = PaddingValues(LayoutMetrics.cardPadding),
        )
    }
}
