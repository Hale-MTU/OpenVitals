package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer

@Singleton
class ActivityRecordingStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences(RecordingPreferencesName, Context.MODE_PRIVATE)
    private val routePointsFile = File(context.filesDir, RecordingRoutePointsFileName)
    private val finishedSamplesFile = File(context.filesDir, FinishedRecordingSamplesFileName)
    @Volatile private var finishedWritePending = false

    init {
        routePointsFile.stagedRewrite().delete()
        finishedSamplesFile.stagedRewrite().delete()
    }

    // Armed starts are checked on Main and intentionally never restored.
    internal var startArmed = false

    internal fun hasUnreviewedRecording(): Boolean = hasFinishedRecording()

    /** The live recording to resume. A finished one is not live: see [restoreFinished]. */
    fun restore(): ActivityRecordingState =
        if (preferences.contains(KeyFinishedAt)) ActivityRecordingState() else restoreState()

    /**
     * Keeps a finished recording until its entry is saved or discarded. Finish used to wipe
     * the store, and the workout then lived in memory alone. A process killed before Save,
     * on the way to the Health Connect permission screen for one, took the route, the laps
     * and the heart rate with it.
     */
    fun storeFinished(state: ActivityRecordingState, finishedAt: Instant, bleSamples: BleRecordingSampleBuffer) {
        finishedWritePending = true
        val routeText = state.points.encodeRoutePoints()
        routePointsFile.replaceRecordingText(routeText)
        finishedSamplesFile.replaceRecordingText(bleSamples.encodeSamples())
        // Publish the finished metadata together, only after both files are ready.
        val published = preferences.recordingMetadataEditor(state.finishedAt(finishedAt)).apply {
            putString(KeyPoints, routeText)
            putLong(KeyFinishedAt, finishedAt.toEpochMilli())
        }.commit()
        check(published) { "Unable to persist finished recording." }
        finishedWritePending = false
    }

    // Even a failed commit can expose the new values in memory.
    private fun hasFinishedRecording(): Boolean = !finishedWritePending && preferences.contains(KeyFinishedAt)

    /** The recording [storeFinished] kept, or null. */
    fun restoreFinished(): FinishedRecording? {
        if (!hasFinishedRecording()) return null
        val samples = finishedSamplesFile.takeIf { it.exists() }?.readText().orEmpty().decodeSamples()
        val finishedAt = Instant.ofEpochMilli(preferences.getLong(KeyFinishedAt, 0L))
        return FinishedRecording(
            state = restoreState().finishedAt(finishedAt),
            finishedAt = finishedAt,
            bleSamples = samples,
        )
    }

    /** Drops a finished recording. A live one is left alone. */
    fun clearFinished() {
        if (hasFinishedRecording()) clear()
    }

    private fun restoreState(): ActivityRecordingState {
        val restored = preferences.restoreRecordingState()
        val filePoints = routePointsFile
            .takeIf { it.exists() }
            ?.readText()
            .orEmpty()
            .decodeRoutePoints()
        return if (filePoints.isNotEmpty()) {
            restored.copy(points = filePoints)
        } else {
            restored
        }
    }

    fun storeMetadata(state: ActivityRecordingState) {
        if (state.status == ActivityRecordingStatus.IDLE) {
            clear()
        } else {
            // A new recording replaces a finished one that was never saved.
            if (preferences.contains(KeyFinishedAt)) {
                preferences.edit {
                    remove(KeyFinishedAt)
                }
                finishedSamplesFile.delete()
            }
            preferences.recordingMetadataEditor(state).apply()
        }
    }

    fun replaceRoutePoints(points: List<ExerciseRoutePoint>) {
        val text = points.encodeRoutePoints()
        routePointsFile.replaceRecordingText(text)
        preferences.edit { putString(KeyPoints, text) }
    }

    fun appendRoutePoint(point: ExerciseRoutePoint) {
        routePointsFile.parentFile?.mkdirs()
        routePointsFile.appendText(point.encodeRoutePoint() + "\n")
    }

    fun clear() {
        preferences.edit {
            clear()
        }
        routePointsFile.delete()
        finishedSamplesFile.delete()
        finishedWritePending = false
    }
}

// Finish drains live writes before replacing either recovery file.
private fun File.replaceRecordingText(text: String) {
    if (text.isEmpty()) {
        Files.deleteIfExists(toPath())
        return
    }
    val stage = stagedRewrite()
    try {
        stage.outputStream().use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        Files.move(stage.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        stage.delete()
    }
}

private fun File.stagedRewrite(): File = File(parentFile, name + RecordingRewriteSuffix)

/** What [ActivityRecordingStore.storeFinished] kept: the last live state, when it ended, and its samples. */
class FinishedRecording(
    val state: ActivityRecordingState,
    val finishedAt: Instant,
    val bleSamples: BleRecordingSampleBuffer,
)

internal const val RecordingPreferencesName = "activity_recording"
internal const val RecordingRoutePointsFileName = "activity_recording_points.csv"
internal const val FinishedRecordingSamplesFileName = "activity_recording_finished_samples.csv"
internal const val RecordingRewriteSuffix = ".new"
internal const val KeyFinishedAt = "finished_at"
