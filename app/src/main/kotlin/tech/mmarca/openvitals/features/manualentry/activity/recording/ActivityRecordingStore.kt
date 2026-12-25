package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.features.activity.exportSavedRecording

@Singleton
class ActivityRecordingStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences(RecordingPreferencesName, Context.MODE_PRIVATE)
    private val routePointsFile = File(context.filesDir, RecordingRoutePointsFileName)
    private val finishedSamplesFile = File(context.filesDir, FinishedRecordingSamplesFileName)

    internal val saveMutex = Mutex()
    @Volatile private var finishedCompletionWriteFailed = false

    internal val pendingFinish: Long?
        get() = if (!preferences.contains(KeyFinishedAt) || finishedSaveCompleted()) null
        else preferences.getLong(KeyFinishedAt, 0L)

    /**
     * When the recordings that are in Health Connect were finished. The store lets go of a recording
     * when it is saved and when it is discarded, and a screen left open on its review can still tap
     * Save. In memory, as those screens are.
     */
    private val writtenFinishes = ConcurrentHashMap.newKeySet<Long>().apply {
        if (finishedSaveRowId() != null) pendingFinish?.let(::add)
    }

    internal fun isWritten(finishedAt: Long): Boolean = finishedAt in writtenFinishes

    internal fun markWritten(finishedAt: Long) {
        writtenFinishes.add(finishedAt)
    }

    @Synchronized
    internal fun reserveFinishedSave(start: Instant, finishedAt: Long): FinishedRecordingSave? {
        if (pendingFinish != finishedAt) return null
        val clientId = preferences.getString(KeySaveClientId, null) ?: "openvitals_activity_${start.toEpochMilli()}_${java.util.UUID.randomUUID()}"
        // A failed commit can already be visible in memory; always flush before calling Health Connect.
        check(preferences.edit().putString(KeySaveClientId, clientId).commit()) { "Unable to reserve recording save." }
        return FinishedRecordingSave(clientId, finishedSaveRowId())
    }

    private fun finishedSaveRowId(): String? = preferences.getString(KeySaveRowId, null)

    internal fun confirmedSave(): FinishedRecordingSave? {
        val id = finishedSaveRowId() ?: return null
        val client = preferences.getString(KeySaveClientId, null) ?: return null
        return FinishedRecordingSave(client, id).takeIf { pendingFinish != null }
    }

    @Synchronized
    internal fun confirmFinishedSave(clientId: String, rowId: String): Boolean {
        if (!isPending(clientId)) return false
        check(preferences.edit().putString(KeySaveRowId, rowId).commit()) { "Unable to confirm recording save." }
        return true
    }

    @Synchronized
    internal fun completeFinishedSave(clientId: String): Boolean {
        if (!isPending(clientId)) return false
        finishedCompletionWriteFailed = true
        check(preferences.edit().putBoolean(KeySaveCompleted, true).commit()) { "Unable to finish recording save." }
        finishedCompletionWriteFailed = false
        clear()
        return true
    }

    /** The recording is in Health Connect as [workoutId]: its file follows, when the user asked for one. */
    internal fun exportSaved(workoutId: String) = context.exportSavedRecording(workoutId)

    private fun isPending(clientId: String): Boolean =
        preferences.getString(KeySaveClientId, null) == clientId && pendingFinish != null

    private fun finishedSaveCompleted(): Boolean = !finishedCompletionWriteFailed &&
        preferences.contains(KeyFinishedAt) && preferences.getBoolean(KeySaveCompleted, false)

    /** The live recording to resume. A finished one is not live: see [restoreFinished]. */
    fun restore(): ActivityRecordingState =
        if (preferences.contains(KeyFinishedAt)) ActivityRecordingState() else restoreState()

    /**
     * Keeps a finished recording until its entry is saved or discarded. Finish used to wipe
     * the store, and the workout then lived in memory alone. A process killed before Save,
     * on the way to the Health Connect permission screen for one, took the route, the laps
     * and the heart rate with it.
     */
    @Synchronized
    fun storeFinished(state: ActivityRecordingState, finishedAt: Instant, bleSamples: BleRecordingSampleBuffer) {
        preferences.storeRecordingMetadata(state)
        replaceRoutePoints(state.points)
        if (bleSamples.isEmpty()) finishedSamplesFile.delete() else finishedSamplesFile.writeText(bleSamples.encodeSamples())
        // Last, so the flag never marks a half-written set.
        preferences.edit {
            remove(KeySaveClientId)
            remove(KeySaveRowId)
            remove(KeySaveCompleted)
            putLong(KeyFinishedAt, finishedAt.toEpochMilli())
        }
        finishedCompletionWriteFailed = false
    }

    /** The recording [storeFinished] kept, or null. */
    fun restoreFinished(): FinishedRecording? {
        if (!preferences.contains(KeyFinishedAt) || finishedSaveCompleted()) return null
        val samples = finishedSamplesFile.takeIf { it.exists() }?.readText().orEmpty().decodeSamples()
        return FinishedRecording(
            state = restoreState(),
            finishedAt = Instant.ofEpochMilli(preferences.getLong(KeyFinishedAt, 0L)),
            bleSamples = samples,
        )
    }

    /** Drops a finished recording. A live one is left alone. */
    fun clearFinished() {
        if (preferences.contains(KeyFinishedAt)) clear()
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
            // Idle is also written after Finish, for a sensor's late reading: an unsaved recording stays.
            if (pendingFinish == null) clear()
        } else {
            // A new recording replaces a finished one that was never saved.
            if (preferences.contains(KeyFinishedAt)) {
                preferences.edit { remove(KeyFinishedAt) }
                finishedSamplesFile.delete()
            }
            preferences.storeRecordingMetadata(state)
        }
    }

    fun replaceRoutePoints(points: List<ExerciseRoutePoint>) {
        if (points.isEmpty()) {
            routePointsFile.delete()
        } else {
            routePointsFile.writeText(points.encodeRoutePoints())
        }
        preferences.edit {
            putString(KeyPoints, points.encodeRoutePoints())
        }
    }

    fun appendRoutePoint(point: ExerciseRoutePoint) {
        routePointsFile.parentFile?.mkdirs()
        routePointsFile.appendText(point.encodeRoutePoint() + "\n")
    }

    @Synchronized
    fun clear() {
        preferences.edit {
            clear()
        }
        routePointsFile.delete()
        finishedSamplesFile.delete()
        context.cancelLongStopNotification()
    }
}

/** What [ActivityRecordingStore.storeFinished] kept: the last live state, when it ended, and its samples. */
class FinishedRecording(
    val state: ActivityRecordingState,
    val finishedAt: Instant,
    val bleSamples: BleRecordingSampleBuffer,
)

internal data class FinishedRecordingSave(val clientId: String, val rowId: String?)

private const val KeySaveClientId = "finished_save_client_id"
private const val KeySaveRowId = "finished_save_row_id"
private const val KeySaveCompleted = "finished_save_completed"
