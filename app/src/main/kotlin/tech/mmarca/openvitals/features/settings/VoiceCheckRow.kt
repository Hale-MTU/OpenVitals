package tech.mmarca.openvitals.features.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.features.manualentry.activity.recording.SpeechOutcome
import tech.mmarca.openvitals.features.manualentry.activity.recording.VoiceCheckResult
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton
import tech.mmarca.openvitals.ui.theme.Spacing

private val ProgressIndicatorSize = 18.dp
private val ProgressStrokeWidth = 2.dp

/** Android's text-to-speech settings: the default engine, its voices and languages. */
private const val TextToSpeechSettingsAction = "com.android.settings.TTS_SETTINGS"

/**
 * Test voice: says a sample run announcement through the recording's voice, then what came of
 * it. When the engine is the problem, a button opens Android's text-to-speech settings.
 */
@Composable
internal fun VoiceCheckRow(
    state: VoiceCheckState,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val running = state == VoiceCheckState.Running
    val result = (state as? VoiceCheckState.Done)?.result

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            OpenVitalsOutlinedButton(onClick = onCheck, enabled = !running) {
                Text(stringResource(R.string.settings_activity_recording_voice_check))
            }
            if (running) {
                CircularProgressIndicator(
                    modifier = Modifier.size(ProgressIndicatorSize),
                    strokeWidth = ProgressStrokeWidth,
                )
            }
        }
        result?.messageRes()?.let { message ->
            val engineProblem = result.isEngineProblem()
            Text(
                text = stringResource(message),
                style = MaterialTheme.typography.bodySmall,
                color = if (engineProblem || result.mediaVolumeOff) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (engineProblem) {
                OpenVitalsTextButton(onClick = { context.openTextToSpeechSettings() }) {
                    Text(stringResource(R.string.settings_activity_recording_voice_check_settings))
                }
            }
        }
    }
}

private fun VoiceCheckResult.isEngineProblem(): Boolean = when (outcome) {
    SpeechOutcome.NO_ENGINE, SpeechOutcome.LANGUAGE_UNAVAILABLE, SpeechOutcome.FAILED -> true
    SpeechOutcome.SPOKEN, SpeechOutcome.INTERRUPTED -> false
}

/** Null when there is nothing to say: a later line cut the sample off. */
private fun VoiceCheckResult.messageRes(): Int? = when (outcome) {
    SpeechOutcome.NO_ENGINE -> R.string.settings_activity_recording_voice_check_no_engine
    SpeechOutcome.LANGUAGE_UNAVAILABLE -> R.string.settings_activity_recording_voice_check_language
    SpeechOutcome.FAILED -> R.string.settings_activity_recording_voice_check_failed
    SpeechOutcome.SPOKEN -> if (mediaVolumeOff) {
        R.string.settings_activity_recording_voice_check_muted
    } else {
        R.string.settings_activity_recording_voice_check_spoken
    }
    SpeechOutcome.INTERRUPTED -> null
}

private fun Context.openTextToSpeechSettings() {
    runCatching {
        startActivity(Intent(TextToSpeechSettingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
