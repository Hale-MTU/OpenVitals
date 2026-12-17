package tech.mmarca.openvitals.features.manualentry.sleep

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bed
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.core.presentation.resolve
import tech.mmarca.openvitals.domain.model.SleepWriteRequest
import tech.mmarca.openvitals.features.manualentry.ManualEntryPickerButton
import tech.mmarca.openvitals.features.manualentry.ManualEntryTimePickerDialog
import tech.mmarca.openvitals.features.manualentry.ManualEntryWritePermissionCallout
import tech.mmarca.openvitals.features.manualentry.localizedDateText
import tech.mmarca.openvitals.features.manualentry.localizedTimeText
import tech.mmarca.openvitals.features.manualentry.rememberManualEntryWritePermissionRequester
import tech.mmarca.openvitals.ui.components.HealthDatePickerDialog
import tech.mmarca.openvitals.ui.components.OpenVitalsButton
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.LayoutMetrics
import tech.mmarca.openvitals.ui.theme.SleepColor
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
fun SleepEntryScreen(
    viewModel: SleepEntryViewModel,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onEntrySaved: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val requestWritePermissions = rememberManualEntryWritePermissionRequester {
        viewModel.refreshPermission()
    }

    LaunchedEffect(state.saveCompleted) {
        if (state.saveCompleted) {
            viewModel.onSaveCompletedHandled()
            onEntrySaved()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermission()
    }

    LazyColumn(contentPadding = PaddingValues(vertical = Spacing.sm)) {
        item {
            SleepEntryCard(
                state = state,
                unitFormatter = unitFormatter,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                onWakeDateChanged = viewModel::updateWakeDate,
                onFellAsleepChanged = viewModel::updateFellAsleep,
                onWokeUpChanged = viewModel::updateWokeUp,
                onSave = viewModel::save,
                onRequestWritePermission = { requestWritePermissions.launch(state.writePermissions) },
                modifier = Modifier.padding(horizontal = LayoutMetrics.screenGutter, vertical = Spacing.sm),
            )
        }
    }
}

private enum class SleepEntryPicker { WAKE_DATE, FELL_ASLEEP, WOKE_UP }

@Composable
internal fun SleepEntryCard(
    state: SleepEntryUiState,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onWakeDateChanged: (LocalDate) -> Unit,
    onFellAsleepChanged: (LocalTime) -> Unit,
    onWokeUpChanged: (LocalTime) -> Unit,
    onSave: () -> Unit,
    onRequestWritePermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var openPicker by rememberSaveable { mutableStateOf<SleepEntryPicker?>(null) }

    OpenVitalsCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SleepEntryHeader()

            if (!state.canWrite && !state.isCheckingPermission) {
                ManualEntryWritePermissionCallout(
                    body = stringResource(R.string.sleep_entry_permission_needed),
                    onGrant = onRequestWritePermission,
                )
            }

            ManualEntryPickerButton(
                label = stringResource(R.string.sleep_entry_wake_date_label),
                value = state.times.wakeDate.localizedDateText(),
                icon = Icons.Outlined.CalendarMonth,
                enabled = state.fieldsEnabled,
                onClick = { openPicker = SleepEntryPicker.WAKE_DATE },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ManualEntryPickerButton(
                    label = stringResource(R.string.sleep_entry_fell_asleep_label),
                    value = state.times.fellAsleep.localizedTimeText(),
                    icon = Icons.Outlined.Schedule,
                    enabled = state.fieldsEnabled,
                    onClick = { openPicker = SleepEntryPicker.FELL_ASLEEP },
                    modifier = Modifier.weight(1f),
                )
                ManualEntryPickerButton(
                    label = stringResource(R.string.sleep_entry_woke_up_label),
                    value = state.times.wokeUp.localizedTimeText(),
                    icon = Icons.Outlined.Schedule,
                    enabled = state.fieldsEnabled,
                    onClick = { openPicker = SleepEntryPicker.WOKE_UP },
                    modifier = Modifier.weight(1f),
                )
            }

            state.session?.let { session ->
                SleepEntrySummary(session, unitFormatter, dateTimeFormatterProvider)
            }

            OpenVitalsButton(
                onClick = onSave,
                enabled = state.canSave,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.action_save),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }

            state.entryError?.let { entryError ->
                Text(
                    text = sleepEntryErrorText(entryError, state.writeError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    SleepEntryPickerDialog(
        picker = openPicker,
        state = state,
        onDismiss = { openPicker = null },
        onWakeDateChanged = onWakeDateChanged,
        onFellAsleepChanged = onFellAsleepChanged,
        onWokeUpChanged = onWokeUpChanged,
    )
}

@Composable
private fun SleepEntryHeader() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Bed,
            contentDescription = null,
            tint = SleepColor,
            modifier = Modifier.size(22.dp),
        )
        Column(
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .weight(1f),
        ) {
            Text(
                text = stringResource(R.string.metric_sleep),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.sleep_entry_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What will be saved: how long, and from when to when with both dates, since the form asks for one. */
@Composable
private fun SleepEntrySummary(
    session: SleepWriteRequest,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
) {
    val zone = ZoneId.systemDefault()
    val formatter = dateTimeFormatterProvider.mediumDateTime()
    Column {
        Text(
            text = unitFormatter.duration(Duration.between(session.startTime, session.endTime).toMillis()),
            style = MaterialTheme.typography.headlineMedium,
            color = SleepColor,
        )
        Text(
            text = "${formatter.format(session.startTime.atZone(zone))} - ${formatter.format(session.endTime.atZone(zone))}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SleepEntryPickerDialog(
    picker: SleepEntryPicker?,
    state: SleepEntryUiState,
    onDismiss: () -> Unit,
    onWakeDateChanged: (LocalDate) -> Unit,
    onFellAsleepChanged: (LocalTime) -> Unit,
    onWokeUpChanged: (LocalTime) -> Unit,
) {
    when (picker) {
        SleepEntryPicker.WAKE_DATE -> HealthDatePickerDialog(
            selectedDate = state.times.wakeDate,
            onDismiss = onDismiss,
            onConfirm = { date ->
                onDismiss()
                onWakeDateChanged(date)
            },
        )

        SleepEntryPicker.FELL_ASLEEP -> ManualEntryTimePickerDialog(
            selectedTime = state.times.fellAsleep,
            title = stringResource(R.string.sleep_entry_fell_asleep_label),
            onDismiss = onDismiss,
            onConfirm = { time ->
                onDismiss()
                onFellAsleepChanged(time)
            },
        )

        SleepEntryPicker.WOKE_UP -> ManualEntryTimePickerDialog(
            selectedTime = state.times.wokeUp,
            title = stringResource(R.string.sleep_entry_woke_up_label),
            onDismiss = onDismiss,
            onConfirm = { time ->
                onDismiss()
                onWokeUpChanged(time)
            },
        )

        null -> Unit
    }
}

@Composable
private fun sleepEntryErrorText(
    error: SleepEntryError,
    writeError: ScreenError?,
): String = when (error) {
    SleepEntryError.SAME_TIMES -> stringResource(R.string.sleep_entry_same_times)
    SleepEntryError.NOT_OVER_YET -> stringResource(R.string.sleep_entry_not_over_yet)
    SleepEntryError.MISSING_WRITE_PERMISSION -> stringResource(R.string.sleep_entry_permission_needed)
    SleepEntryError.WRITE_FAILED -> stringResource(
        R.string.sleep_entry_write_failed,
        writeError.resolve() ?: stringResource(R.string.unknown_error),
    )
}
