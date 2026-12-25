package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.SwitchRow

@Composable
internal fun RecordingWithoutGpsSwitch(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    SwitchRow(
        title = stringResource(R.string.activity_recording_without_gps_title),
        body = stringResource(R.string.activity_recording_without_gps_body),
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
    )
}

