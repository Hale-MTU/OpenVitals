package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.withTimeoutOrNull
import tech.mmarca.openvitals.core.presentation.UnitFormatter

/** What Settings' voice check found. [mediaVolumeOff]: the line was said into a muted stream. */
data class VoiceCheckResult(val outcome: SpeechOutcome, val mediaVolumeOff: Boolean)

/** Settings' voice check: says a sample run announcement through [RecordingVoice], the way a recording does. */
class RecordingVoiceCheck @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val unitFormatter: UnitFormatter,
    private val voice: RecordingVoice,
) {
    suspend fun run(): VoiceCheckResult {
        val outcome = withTimeoutOrNull(AnswerTimeoutMillis) {
            voice.sayAndWait(sampleVoiceAnnouncement(context, unitFormatter))
        } ?: SpeechOutcome.FAILED
        voice.shutdownWhenDone()
        return VoiceCheckResult(outcome, mediaVolumeOff = voice.mediaVolumeOff())
    }

    private companion object {
        /** Long enough for an engine to start and say the line; the voice gives up on a start sooner. */
        const val AnswerTimeoutMillis = 30_000L
    }
}
