package tech.mmarca.openvitals.features.manualentry.phonesensor

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.font.FontFamily
import tech.mmarca.openvitals.BuildConfig
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.resolve
import tech.mmarca.openvitals.domain.model.PhoneSensorMeasurement
import tech.mmarca.openvitals.features.manualentry.ManualEntryWritePermissionCallout
import tech.mmarca.openvitals.features.manualentry.rememberManualEntryWritePermissionRequester
import tech.mmarca.openvitals.ui.components.KeepScreenOnEffect
import tech.mmarca.openvitals.ui.components.OpenVitalsButton
import tech.mmarca.openvitals.ui.components.OpenVitalsButtonStyle
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.ui.theme.VitalsColor

private val EntryIconSize = 28.dp
private val TitleIconSize = 22.dp
private val ButtonIconSize = 18.dp
private val ButtonIconGap = 6.dp

@Composable
fun PhoneSensorMeasureScreen(
    viewModel: PhoneSensorMeasureViewModel,
    onMeasurementSaved: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val requestWritePermissions = rememberManualEntryWritePermissionRequester {
        viewModel.refreshPermission()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshPermission() }
    // The finger is on the back, so nobody touches the display for the half minute a reading takes.
    KeepScreenOnEffect(enabled = state.isRunning)
    // The sensor's light stays on only while the screen is in front. A rotation is not leaving it.
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) viewModel.stop()
    }
    LaunchedEffect(state.isSaved) {
        if (state.isSaved) onMeasurementSaved()
    }

    LazyColumn(contentPadding = PaddingValues(vertical = Spacing.sm)) {
        item {
            PhoneSensorMeasureCard(
                state = state,
                onStart = viewModel::start,
                onStop = viewModel::stop,
                onSave = viewModel::save,
                onRequestWritePermission = { requestWritePermissions.launch(state.writePermissions) },
                modifier = Modifier.padding(horizontal = LayoutMetrics.screenGutter, vertical = Spacing.sm),
            )
        }
    }
}

/** Manual entry's way in, shown only on phones that have the sensor. */
@Composable
fun PhoneSensorMeasureEntryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.padding(LayoutMetrics.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.MonitorHeart,
                contentDescription = null,
                tint = VitalsColor,
                modifier = Modifier.size(EntryIconSize),
            )
            Column(modifier = Modifier.padding(start = Spacing.lg)) {
                Text(
                    text = stringResource(R.string.phone_sensor_measure_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.phone_sensor_measure_card_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PhoneSensorMeasureCard(
    state: PhoneSensorMeasureUiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSave: () -> Unit,
    onRequestWritePermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(LayoutMetrics.cardPadding),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.MonitorHeart,
                    contentDescription = null,
                    tint = VitalsColor,
                    modifier = Modifier.size(TitleIconSize),
                )
                Text(
                    text = stringResource(R.string.phone_sensor_measure_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = Spacing.md),
                )
            }

            if (state.phase == PhoneSensorPhase.UNAVAILABLE) {
                Text(
                    text = stringResource(R.string.phone_sensor_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }

            Text(
                text = stringResource(R.string.phone_sensor_instructions),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!state.canWrite && !state.isCheckingPermission) {
                ManualEntryWritePermissionCallout(
                    body = stringResource(R.string.phone_sensor_permission_needed),
                    onGrant = onRequestWritePermission,
                )
            }

            PhoneSensorStatus(state)

            if (BuildConfig.OPENVITALS_DIAGNOSTICS && state.phase != PhoneSensorPhase.IDLE) {
                PhoneSensorRawReadout(state)
            }

            state.result?.let { PhoneSensorResult(it) }

            PhoneSensorActions(
                state = state,
                onStart = onStart,
                onStop = onStop,
                onSave = onSave,
            )

            state.writeError?.let { error ->
                Text(
                    text = stringResource(
                        R.string.phone_sensor_save_failed,
                        error.resolve() ?: stringResource(R.string.unknown_error),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun PhoneSensorStatus(state: PhoneSensorMeasureUiState) {
    val statusRes = when (state.phase) {
        PhoneSensorPhase.WAITING_FOR_FINGER -> R.string.phone_sensor_status_waiting
        PhoneSensorPhase.MEASURING -> R.string.phone_sensor_status_measuring
        PhoneSensorPhase.COMPLETE -> if (state.isSaved) R.string.phone_sensor_saved else R.string.phone_sensor_status_complete
        PhoneSensorPhase.NO_READING -> R.string.phone_sensor_status_no_reading
        PhoneSensorPhase.IDLE, PhoneSensorPhase.UNAVAILABLE -> null
    } ?: return
    Text(
        text = stringResource(statusRes),
        style = MaterialTheme.typography.bodyMedium,
        color = if (state.phase == PhoneSensorPhase.NO_READING) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurface
        },
    )
    if (state.phase == PhoneSensorPhase.MEASURING) {
        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
        // The sensor gives heart rate live; SpO2 only comes with its result.
        val heartRate = state.liveHeartRateBpm
        val spo2 = state.liveSpo2Percent
        if (heartRate != null) {
            val heartRateText = stringResource(R.string.phone_sensor_value_bpm, heartRate)
            Text(
                text = if (spo2 == null) {
                    heartRateText
                } else {
                    "$heartRateText · " + stringResource(R.string.phone_sensor_value_percent, spo2)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else if (state.phase == PhoneSensorPhase.WAITING_FOR_FINGER) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Debug builds only: how many events the sensor sent and the last one as it came, index by
 * index, so its layout can be checked on a new phone. It stays on screen and is never logged.
 */
@Composable
private fun PhoneSensorRawReadout(state: PhoneSensorMeasureUiState) {
    // A whole number shows as one; a fraction keeps its digits, since a value like 0.97 says something.
    val values = state.lastRawValues.withIndex().joinToString("  ") { (index, value) ->
        "[$index] " + if (value % 1f == 0f) value.toInt().toString() else value.toString()
    }
    Text(
        text = "#${state.sensorEventCount}  $values",
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PhoneSensorResult(result: PhoneSensorMeasurement) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        PhoneSensorResultRow(
            label = stringResource(R.string.screen_heart_rate),
            value = stringResource(R.string.phone_sensor_value_bpm, result.heartRateBpm),
        )
        PhoneSensorResultRow(
            label = stringResource(R.string.screen_spo2),
            value = stringResource(R.string.phone_sensor_value_percent, result.spo2Percent),
        )
        result.hrvMillis?.let { hrv ->
            PhoneSensorResultRow(
                label = stringResource(R.string.screen_hrv),
                value = stringResource(R.string.phone_sensor_value_ms, hrv),
            )
        }
    }
}

@Composable
private fun PhoneSensorResultRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Text(text = value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun PhoneSensorActions(
    state: PhoneSensorMeasureUiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSave: () -> Unit,
) {
    if (state.isRunning) {
        OpenVitalsButton(
            onClick = onStop,
            style = OpenVitalsButtonStyle.Outlined,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.phone_sensor_stop))
        }
        return
    }
    if (state.result != null && !state.isSaved) {
        OpenVitalsButton(
            onClick = onSave,
            enabled = state.canWrite && !state.isSaving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(imageVector = Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
            Text(text = stringResource(R.string.phone_sensor_save), modifier = Modifier.padding(start = ButtonIconGap))
        }
    }
    OpenVitalsButton(
        onClick = onStart,
        enabled = !state.isSaving,
        style = if (state.result == null) OpenVitalsButtonStyle.Filled else OpenVitalsButtonStyle.Outlined,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(
                if (state.result == null && state.phase != PhoneSensorPhase.NO_READING) {
                    R.string.phone_sensor_start
                } else {
                    R.string.phone_sensor_measure_again
                },
            ),
        )
    }
}
