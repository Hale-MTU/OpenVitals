package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import android.os.SystemClock
import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Duration
import java.time.Instant
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences

/**
 * Speaks a recording's progress and cues through the shared [RecordingVoice], at the rate and
 * with the fields the user chose. When the output the user was listening on goes away, it says
 * nothing more until [resume]: a cue must not start playing from the phone's speaker.
 */
internal class ActivityRecordingVoiceAnnouncer(
    private val context: Context,
    private val units: UnitFormatter,
    private val voice: RecordingVoice,
    private val currentState: () -> ActivityRecordingState,
    private val preferences: () -> ActivityRecordingPreferences,
    private val samples: () -> BleRecordingSampleBuffer,
    private val wasDisconnected: (Instant) -> Boolean,
    private val setDisconnected: (Instant, Boolean) -> Unit,
    private val showResume: (Boolean) -> Unit,
) {
    private val tracker = ActivityRecordingAnnouncementTracker()
    private val freeRunPace = FreeRunPaceTracker()
    private var session: Instant? = null
    private var previousPreferences: ActivityRecordingPreferences? = null
    private var disconnected = false
    private val routes = RecordingSpeechRoutes(context) { lost ->
        if (lost) {
            disconnected = true
            voice.silence()
            session?.let {
                setDisconnected(it, true)
                showResume(preferences().voiceOutputAllowed())
            }
        }
    }

    private fun canSpeak(): Boolean {
        routes.check()
        val state = currentState()
        return !disconnected && state.startTime == session && state.finishStatus == null &&
            state.status.needsCpuAwake() && preferences().voiceOutputAllowed()
    }

    fun onRecordingState(state: ActivityRecordingState, now: Instant = Instant.now()) {
        val prefs = preferences()
        if (state.startTime != session) {
            session?.let { setDisconnected(it, false) }
            session = state.startTime
            tracker.reset()
            freeRunPace.reset()
            disconnected = session?.let(wasDisconnected) == true
            showResume(disconnected && prefs.voiceOutputAllowed())
        }
        if (prefs != previousPreferences) {
            // What was queued was chosen under the old settings.
            if (previousPreferences != null) voice.silence()
            previousPreferences = prefs
            showResume(disconnected && prefs.voiceOutputAllowed())
        }
        if (state.finishStatus != null || !state.status.needsCpuAwake()) {
            tracker.next(state, prefs, now)
            return
        }
        if (state.gpsStatus != ActivityGpsStatus.FIX) freeRunPace.reset()
        if (state.status != ActivityRecordingStatus.RECORDING) return
        if (!state.isPlanRun && !state.isHeartRateRecoveryTest) {
            val event = tracker.next(state, prefs, now) ?: return
            say(prefs, flush = false) { event.spokenText(state, prefs, now, context, units, samples) }
        }
    }

    /** Plan, recovery, goal and free-run cues: each cuts off what was being said, as the one that matters now. */
    fun cue(text: () -> String?) = say(preferences(), flush = true, text = text)

    fun freeRunLocation(state: ActivityRecordingState, fix: PaceFix?) {
        val prefs = preferences()
        val bounds = prefs.voice.freeRunPace?.takeIf {
            state.recordingKind == ActivityRecordingKind.GPS_ROUTE && state.status == ActivityRecordingStatus.RECORDING &&
                state.planId == null && state.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        }
        val warning = freeRunPace.location(bounds, fix, SystemClock.elapsedRealtime()) ?: return
        say(prefs, flush = true) { warning.band.cueRes?.let(context::getString) }
    }

    /** Resume cues only after a tap following audio output loss. */
    fun resume() {
        val start = session?.takeIf { it == currentState().startTime } ?: return
        routes.check()
        disconnected = false
        setDisconnected(start, false)
        showResume(false)
    }

    /** The recording paused or changed state: what was being said no longer applies. */
    fun stopSpeech() {
        freeRunPace.reset()
        voice.silence()
    }

    /** The recording is over: the voice finishes what it was saying, then lets the engine go. */
    fun shutdown() {
        freeRunPace.reset()
        routes.close()
        voice.shutdownWhenDone()
    }

    private fun say(prefs: ActivityRecordingPreferences, flush: Boolean, text: () -> String?) {
        if (!canSpeak()) return
        val line = text()?.takeIf { it.isNotBlank() } ?: return
        voice.say(line, flush = flush, rate = prefs.voice.ratePercent / 100f)
    }
}

private fun ActivityRecordingPreferences.voiceOutputAllowed() = voiceAnnouncementsEnabled && voice.systemOutputAllowed

/** A run announcement as a recording says it, for Settings' voice check: 5 minutes, 1 km, first lap. */
internal fun sampleVoiceAnnouncement(context: Context, unitFormatter: UnitFormatter): String = context.getString(
    R.string.activity_recording_voice_summary,
    formatRecordingElapsed(SampleElapsed),
    unitFormatter.distance(SampleDistanceMeters).text,
    unitFormatter.averageSpeed(SampleDistanceMeters, SampleElapsed.toMillis()).text,
    1,
)

private val SampleElapsed: Duration = Duration.ofMinutes(5)
private const val SampleDistanceMeters = 1_000.0
