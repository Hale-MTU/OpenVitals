package tech.mmarca.openvitals.features.activity

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.data.repository.contract.HeartRepository
import tech.mmarca.openvitals.features.activity.autoexport.LocalWorkoutExportFolder
import tech.mmarca.openvitals.features.activity.autoexport.WorkoutAutoExportFormat
import tech.mmarca.openvitals.features.activity.autoexport.isLocalWorkoutExportTree
import tech.mmarca.openvitals.features.activity.autoexport.publishFreshWorkoutFile
import tech.mmarca.openvitals.healthconnect.withStrictHealthConnectReads

internal data class BulkWorkoutExportRequest(
    val ids: List<String>?,
    val format: WorkoutAutoExportFormat,
    val hideEndpoints: Boolean,
    val zip: Boolean,
)

internal data class BulkWorkoutExportResult(val saved: Int = 0, val skipped: Int = 0, val failed: Int = 0)

internal data class BulkWorkoutExportState(
    val busy: Boolean = false,
    val result: BulkWorkoutExportResult? = null,
    val error: ScreenError? = null,
)

@HiltViewModel
internal class BulkWorkoutExportViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val activities: ActivityRepository,
    private val heart: HeartRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(BulkWorkoutExportState())
    val state = mutableState.asStateFlow()
    private var pending: BulkWorkoutExportRequest? = null

    fun prepare(request: BulkWorkoutExportRequest): Boolean {
        if (mutableState.value.busy || pending != null) return false
        pending = request
        mutableState.value = BulkWorkoutExportState()
        return true
    }

    fun onFolderPicked(tree: Uri?) {
        val request = pending ?: return
        pending = null
        if (tree == null) return
        mutableState.value = BulkWorkoutExportState(busy = true)
        viewModelScope.launch {
            mutableState.value = try {
                BulkWorkoutExportState(result = export(tree, request))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                BulkWorkoutExportState(error = error.toScreenError())
            }
        }
    }

    private suspend fun export(tree: Uri, request: BulkWorkoutExportRequest): BulkWorkoutExportResult = withContext(Dispatchers.IO) {
        require(tree.isLocalWorkoutExportTree())
        require(!request.zip || request.format == WorkoutAutoExportFormat.GPX)
        val resolver = context.contentResolver
        val folder = LocalWorkoutExportFolder(resolver, tree).apply { checkAccess(requirePersisted = false) }
        val ids = request.ids ?: activities.loadWorkoutExportHistory().map { it.id }
        val unique = UUID.randomUUID().toString()
        val directory = createTempDirectory(context.cacheDir.toPath(), "workout-bulk-").toFile()
        try {
            val payload = File(directory, "workout")
            val archive = File(directory, "workouts.zip")
            var result = BulkWorkoutExportResult()
            suspend fun writeFiles(save: (String, File) -> Boolean) {
                ids.distinct().forEachIndexed { index, id ->
                    coroutineContext.ensureActive()
                    val name = try {
                        stage(id, request, payload, index + 1, unique)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        result = result.copy(failed = result.failed + 1)
                        return@forEachIndexed
                    }
                    if (name == null) result = result.copy(skipped = result.skipped + 1)
                    else if (save(name, payload)) result = result.copy(saved = result.saved + 1)
                    else result = result.copy(failed = result.failed + 1)
                }
            }
            if (request.zip) {
                ZipOutputStream(archive.outputStream()).use { zip ->
                    val writer = WorkoutGpxZip(zip)
                    writeFiles { name, file ->
                        writer.write(name, file)
                        true
                    }
                }
                if (result.saved > 0) folder.publishFreshWorkoutFile("workouts-$unique.zip", archive)
            } else {
                writeFiles { name, file ->
                    try {
                        folder.publishFreshWorkoutFile(name, file)
                        true
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        false
                    }
                }
            }
            result
        } finally {
            directory.deleteRecursively()
        }
    }

    private suspend fun stage(id: String, request: BulkWorkoutExportRequest, payload: File, number: Int, unique: String): String? =
        withStrictHealthConnectReads {
            val (workout, gaps) = activities.loadWorkoutSnapshot(id) ?: throw IOException()
            if (request.format.includesRoute) {
                if (workout.route.status != ExerciseRouteStatus.DATA || workout.route.points.isEmpty()) return@withStrictHealthConnectReads null
                if (gaps == null || activities.routeGapsFor(workout) != gaps) throw IOException()
            }
            val routeGaps = gaps.orEmpty()
            val privateRoute = request.hideEndpoints && request.format.includesRoute
            val series = if (!request.format.needsSeries || privateRoute) ActivityWorkoutSeries(routeGaps = routeGaps)
                else series(workout, routeGaps)
            payload.outputStream().use { request.format.write(workout, series, it, privateRoute) }
            val extension = request.format.extension
            val prefix = if (privateRoute) "workout" else workout.exportFileName(extension, "workout").substringBeforeLast('.')
            "$prefix-$number-$unique.$extension"
        }

    private suspend fun series(workout: ExerciseData, gaps: List<RouteGap>): ActivityWorkoutSeries =
        ActivityWorkoutSeries(
            heartRate = heart.loadHeartRateSamples(workout.startTime, workout.endTime),
            speed = activities.loadSpeedSamples(workout.startTime, workout.endTime),
            cadence = activities.loadActivityCadenceSamples(workout.startTime, workout.endTime),
            power = activities.loadPowerSamples(workout.startTime, workout.endTime),
            routeGaps = gaps,
        )

}
