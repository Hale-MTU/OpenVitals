package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import java.time.Duration
import java.time.Instant
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences

/** Speaks a GPS recording's progress through the shared [RecordingVoice]. */
internal class ActivityRecordingVoiceAnnouncer(
    private val context: Context,
    private val unitFormatter: UnitFormatter,
    private val voice: RecordingVoice,
) {
    private val tracker = ActivityRecordingAnnouncementTracker()

    fun onRecordingState(
        state: ActivityRecordingState,
        preferences: ActivityRecordingPreferences,
        now: Instant = Instant.now(),
    ) {
        if (!preferences.voiceAnnouncementsEnabled || state.recordingKind != ActivityRecordingKind.GPS_ROUTE) return
        val text = tracker.announcementFor(state, preferences, now, context, unitFormatter) ?: return
        voice.say(text)
    }

    /** The recording is over: the voice finishes what it was saying, then lets the engine go. */
    fun shutdown() {
        voice.shutdownWhenDone()
    }
}

internal class ActivityRecordingAnnouncementTracker {
    private var lastTimeBucket = 0L
    private var lastDistanceBucket = 0L
    private var lastLapCount = 0
    private var wasIdle = false

    fun announcementFor(
        state: ActivityRecordingState,
        preferences: ActivityRecordingPreferences,
        now: Instant,
        context: Context,
        unitFormatter: UnitFormatter,
    ): String? {
        if (state.status != ActivityRecordingStatus.RECORDING && !state.isMotionPaused) return null

        if (preferences.voiceLapAnnouncementsEnabled && state.manualLaps.size > lastLapCount) {
            lastLapCount = state.manualLaps.size
            return context.getString(
                R.string.activity_recording_voice_lap,
                lastLapCount,
                state.summaryAnnouncement(now, context, unitFormatter),
            )
        }

        val idle = state.isMotionPaused || state.isAutoIdle(now)
        if (preferences.voiceIdleAnnouncementsEnabled && idle && !wasIdle) {
            wasIdle = true
            return context.getString(R.string.activity_recording_voice_idle)
        }
        if (preferences.voiceIdleAnnouncementsEnabled && wasIdle && !idle) {
            wasIdle = false
            return context.getString(R.string.activity_recording_voice_resumed)
        }

        if (state.isMotionPaused) return null
        preferences.voiceAnnouncementTimeIntervalMinutes?.let { minutes ->
            val intervalMillis = minutes * 60_000L
            if (intervalMillis > 0L) {
                val bucket = state.elapsedDuration(now).toMillis() / intervalMillis
                if (bucket > lastTimeBucket) {
                    lastTimeBucket = bucket
                    return state.summaryAnnouncement(now, context, unitFormatter)
                }
            }
        }

        preferences.voiceAnnouncementDistanceIntervalMeters?.let { meters ->
            if (meters > 0) {
                val bucket = (state.liveDistanceMeters / meters.toDouble()).toLong()
                if (bucket > lastDistanceBucket) {
                    lastDistanceBucket = bucket
                    return state.summaryAnnouncement(now, context, unitFormatter)
                }
            }
        }

        return null
    }

    fun reset() {
        lastTimeBucket = 0L
        lastDistanceBucket = 0L
        lastLapCount = 0
        wasIdle = false
    }
}

private fun ActivityRecordingState.summaryAnnouncement(
    now: Instant,
    context: Context,
    unitFormatter: UnitFormatter,
): String = voiceSummary(
    context = context,
    unitFormatter = unitFormatter,
    elapsed = elapsedDuration(now),
    distanceMeters = liveDistanceMeters,
    movingMillis = movingDuration(now).toMillis(),
    lap = manualLaps.size + 1,
)

/** A run announcement as a recording says it, for Settings' voice check: 5 minutes, 1 km, first lap. */
internal fun sampleVoiceAnnouncement(context: Context, unitFormatter: UnitFormatter): String = voiceSummary(
    context = context,
    unitFormatter = unitFormatter,
    elapsed = SampleElapsed,
    distanceMeters = SampleDistanceMeters,
    movingMillis = SampleElapsed.toMillis(),
    lap = 1,
)

private val SampleElapsed: Duration = Duration.ofMinutes(5)
private const val SampleDistanceMeters = 1_000.0

private fun voiceSummary(
    context: Context,
    unitFormatter: UnitFormatter,
    elapsed: Duration,
    distanceMeters: Double,
    movingMillis: Long,
    lap: Int,
): String = context.getString(
    R.string.activity_recording_voice_summary,
    formatRecordingElapsed(elapsed),
    unitFormatter.distance(distanceMeters).text,
    unitFormatter.averageSpeed(distanceMeters, movingMillis).text,
    lap,
)
