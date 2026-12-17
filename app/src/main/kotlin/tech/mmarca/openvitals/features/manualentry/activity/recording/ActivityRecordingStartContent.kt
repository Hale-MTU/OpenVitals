package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingStartMode
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun ActivityRecordingStartMode.startModeLabel(): String = when (this) {
    ActivityRecordingStartMode.Manual -> stringResource(R.string.recording_start_manual)
    ActivityRecordingStartMode.GpsReady -> stringResource(R.string.recording_start_on_gps)
    ActivityRecordingStartMode.Movement -> stringResource(R.string.recording_start_on_movement)
    is ActivityRecordingStartMode.Countdown -> stringResource(R.string.recording_start_after_delay, seconds)
}

@Composable
internal fun ArmedRecordingStartContent(state: ActivityRecordingState, onCancel: () -> Unit, modifier: Modifier) {
    var now by remember(state.startCountdownUntilMillis) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(state.startCountdownUntilMillis) {
        while (now < state.startCountdownUntilMillis) {
            delay(200L)
            now = SystemClock.elapsedRealtime()
        }
    }
    BackHandler(onBack = onCancel)
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val status = state.armedStartStatus(now)
        if (status == R.string.recording_start_countdown) {
            Text(stringResource(status, state.startSecondsRemaining(now)))
        } else {
            Text(stringResource(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        OpenVitalsOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
internal fun DiscardLiveRecordingDialog(onDiscard: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.recording_discard_confirm)) },
        confirmButton = { OpenVitalsTextButton(onClick = onDiscard) { Text(stringResource(R.string.action_discard)) } },
        dismissButton = { OpenVitalsTextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}
