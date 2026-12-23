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

/** Asks for the device's own unlock before the app shows anything. */
@Composable
internal fun AppLockCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ScreenPrivacyCard(
        title = stringResource(R.string.settings_app_lock_title),
        body = stringResource(R.string.settings_app_lock_body),
        checked = enabled,
        onCheckedChange = onEnabledChange,
        modifier = modifier,
    )
}

/** Keeps the app's screens out of screenshots, screen recordings and the recent-apps list. */
@Composable
internal fun BlockScreenshotsCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ScreenPrivacyCard(
        title = stringResource(R.string.settings_block_screenshots_title),
        body = stringResource(R.string.settings_block_screenshots_body),
        checked = enabled,
        onCheckedChange = onEnabledChange,
        modifier = modifier,
    )
}

/** The whole row is the switch, so it reads as one control. */
@Composable
private fun ScreenPrivacyCard(
    title: String,
    body: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        SwitchRow(
            title = title,
            body = body,
            checked = checked,
            onCheckedChange = onCheckedChange,
            titleStyle = MaterialTheme.typography.titleSmall,
            contentPadding = PaddingValues(LayoutMetrics.cardPadding),
        )
    }
}
