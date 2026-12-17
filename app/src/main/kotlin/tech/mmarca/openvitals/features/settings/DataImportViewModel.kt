package tech.mmarca.openvitals.features.settings

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.isPermissionFailure
import tech.mmarca.openvitals.features.activity.autoexport.isLocalWorkoutExportTree
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.domain.model.ActivityRecordSource
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.model.importSessionClientRecordId
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.data.repository.contract.HealthRepository
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.RecordingPreferences
import tech.mmarca.openvitals.data.repository.contract.UnitPreferences
import tech.mmarca.openvitals.data.repository.contract.BodyProfilePreferences
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openvitals.features.manualentry.activity.CalorieEstimateContext
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryType
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryUnits
import tech.mmarca.openvitals.features.manualentry.activity.DefaultActivityEntryTypes
import tech.mmarca.openvitals.features.manualentry.activity.buildWriteRequest
import tech.mmarca.openvitals.features.manualentry.activity.initialActivityEntryState
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RouteFileImport
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RouteFileImporter
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RouteFolderScanner
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.toImportWriteRequest
import tech.mmarca.openvitals.features.manualentry.activity.withRouteImport
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportPhase
import tech.mmarca.openvitals.features.imports.garmin.FitHrvImportService
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.FitHrvReading
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthExportFingerprint
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportAnalysisResult
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportCategory
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportErrorFormatter
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportProgress
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportResult
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportService
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportWorkController
import tech.mmarca.openvitals.features.imports.applehealth.AppleHealthImportWorker
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import androidx.work.WorkInfo
import androidx.compose.runtime.Immutable
import java.time.LocalDate
import java.time.Clock

/**
 * What the Data transfer screen shows: the Apple Health export, and the bulk route
 * and FIT imports.
 *
 * Its own ViewModel, as the Watches and Sync with another phone sections already are,
 * so Settings does not carry the import workflows as well. See architecture.md.
 */
/** Which Data transfer card started the running (or last finished) bulk import. */
enum class RouteBulkImportSource {
    /** The GPX/KML/KMZ/TCX card's multi-select picker. */
    ROUTE_FILES,

    /** The FIT card's folder import. */
    FIT_FOLDER,
}

@Immutable
data class RouteBulkImportProgress(
    val totalFiles: Int,
    val importedFiles: Int = 0,
    val failedFiles: Int = 0,
    val currentFileIndex: Int = 0,
)

@Immutable
data class RouteBulkImportResult(
    val totalFiles: Int,
    val importedFiles: Int,
    val failedFiles: Int,
)

@Immutable
data class DataImportUiState(
    val isLoading: Boolean = true,
    val availability: HealthConnectAvailability = HealthConnectAvailability.AVAILABLE,
    val grantedPermissions: Set<String> = emptySet(),
    val dataImportWritePermissions: Set<String> = emptySet(),
    val routeImportWritePermissions: Set<String> = emptySet(),
    /** Medical records exist only on Android 14 and newer with the Health Connect feature. */
    val medicalImportAvailable: Boolean = false,
    val isAnalyzingAppleHealth: Boolean = false,
    val isImportingAppleHealth: Boolean = false,
    val appleHealthAnalysisProgress: AppleHealthImportProgress? = null,
    val appleHealthImportAnalysis: AppleHealthImportAnalysisResult? = null,
    val selectedAppleHealthImportCategories: Set<AppleHealthImportCategory> = emptySet(),
    val appleHealthImportProgress: AppleHealthImportProgress? = null,
    val appleHealthImportResult: AppleHealthImportResult? = null,
    val appleHealthImportError: String? = null,
    val appleHealthImportPermissionDenied: Boolean = false,
    val isImportingRouteFiles: Boolean = false,
    val routeImportProgress: RouteBulkImportProgress? = null,
    val routeImportResult: RouteBulkImportResult? = null,
    val routeImportError: String? = null,
    /** Which card owns the bulk import surface. Two cards share one importer. */
    val routeImportSource: RouteBulkImportSource = RouteBulkImportSource.ROUTE_FILES,
    /** The FIT folder picker is up, or the tree is being walked. */
    val isScanningFitFolder: Boolean = false,
    /** The folder was readable and had no FIT files. Not an error. */
    val fitFolderHadNoFitFiles: Boolean = false,
    /** How many files were listed when more were found than the scan takes. */
    val fitFolderTruncatedAt: Int? = null,
    /** The scan itself failed. Import failures land in [routeImportError]. */
    val fitFolderScanError: String? = null,
    val isPreparingGpxImport: Boolean = false,
    val gpxFolderTruncatedAt: Int? = null,
    val gpxPreparationMessage: Int? = null,
) {
    val missingDataImportWritePermissions: Set<String>
        get() = dataImportWritePermissions - grantedPermissions

    val missingRouteImportWritePermissions: Set<String>
        get() = routeImportWritePermissions - grantedPermissions
}

@HiltViewModel
class DataImportViewModel @Inject constructor(
    private val repository: HealthRepository,
    private val activityRepository: ActivityRepository,
    private val recordingPreferences: RecordingPreferences,
    private val unitPreferences: UnitPreferences,
    private val appleHealthImportService: AppleHealthImportService,
    private val appleHealthImportWorkController: AppleHealthImportWorkController,
    private val routeFileImporter: RouteFileImporter,
    private val fitHrvImportService: FitHrvImportService,
    private val routeFolderScanner: RouteFolderScanner,
    private val medicalRecords: MedicalRecordsRepository? = null,
    private val bodyProfilePreferences: BodyProfilePreferences? = null,
    private val markerRepository: ActivityMarkerRepository? = null,
) : ViewModel() {
    companion object {
        private const val TAG = "DataImportViewModel"

        /** Bulk route import flushes one insert per this many files, or sooner by route points. */
        private const val MaxPendingImportFiles = 25
        private const val MaxPendingImportRoutePoints = 50_000
    }

    private val _uiState = MutableStateFlow(DataImportUiState())
    val uiState: StateFlow<DataImportUiState> = _uiState.asStateFlow()
    private var currentAppleHealthImportWorkId: UUID? = null
    private var pendingAppleHealthImportUri: Uri? = null
    private var lastAnalyzedAppleHealthExportFingerprint: AppleHealthExportFingerprint? = null
    private val clock: Clock = Clock.systemDefaultZone()

    private val isBulkImportBusy: Boolean
        get() = _uiState.value.run { isImportingRouteFiles || isScanningFitFolder || isPreparingGpxImport }

    init {
        refresh()
        observeAppleHealthImportWork()
    }

    /** Health Connect availability and what it has granted. The cards gate on both. */
    fun refresh() {
        viewModelScope.launch {
            val availability = repository.availability()
            val granted = if (availability == HealthConnectAvailability.AVAILABLE) {
                repository.grantedPermissions()
            } else {
                emptySet()
            }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                availability = availability,
                grantedPermissions = granted,
                dataImportWritePermissions = repository.dataImportWritePermissions,
                routeImportWritePermissions = activityRepository.activityWritePermissions(),
                medicalImportAvailable = medicalRecords?.isAvailable() == true,
            )
        }
    }

    /** The Apple Health export last analysed, which the medical import reads for its clinical records. */
    fun appleHealthExportUri(): Uri? = pendingAppleHealthImportUri

    /** The grant sheet closed; whatever it granted decides what the cards offer. */
    fun onPermissionsResult() {
        refresh()
    }

    fun analyzeAppleHealthExport(uri: Uri) {
        val state = _uiState.value
        if (state.isAnalyzingAppleHealth || state.isImportingAppleHealth) return

        val previousAnalysis = state.appleHealthImportAnalysis
        val previousCategories = state.selectedAppleHealthImportCategories
        val previousFingerprint = lastAnalyzedAppleHealthExportFingerprint

        viewModelScope.launch {
            val fingerprint = appleHealthImportService.fingerprintOf(uri)
            val canReuseAnalysis = previousAnalysis != null &&
                previousFingerprint != null &&
                fingerprint.isIdentifiable() &&
                fingerprint == previousFingerprint

            if (canReuseAnalysis) {
                reuseAppleHealthAnalysis(uri, previousAnalysis, previousCategories)
            } else {
                runFullAppleHealthAnalysis(uri, fingerprint)
            }
        }
    }

    private suspend fun reuseAppleHealthAnalysis(
        uri: Uri,
        analysis: AppleHealthImportAnalysisResult,
        categories: Set<AppleHealthImportCategory>,
    ) {
        pendingAppleHealthImportUri = uri
        _uiState.value = _uiState.value.copy(
            appleHealthImportAnalysis = analysis,
            selectedAppleHealthImportCategories = categories,
            appleHealthImportError = null,
            appleHealthImportPermissionDenied = false,
        )
        runCatching {
            appleHealthImportWorkController.persistReadPermission(uri)
        }.onFailure { error ->
            Log.e(AppleHealthImportWorker.LogTag, "Apple Health re-selection failed", error)
            pendingAppleHealthImportUri = null
            _uiState.value = _uiState.value.copy(
                appleHealthImportError = AppleHealthImportErrorFormatter.details(error),
                appleHealthImportPermissionDenied = AppleHealthImportErrorFormatter.isPermissionDenied(error),
            )
        }
    }

    private suspend fun runFullAppleHealthAnalysis(uri: Uri, fingerprint: AppleHealthExportFingerprint) {
        pendingAppleHealthImportUri = uri
        lastAnalyzedAppleHealthExportFingerprint = null
        _uiState.value = _uiState.value.copy(
            isAnalyzingAppleHealth = true,
            appleHealthAnalysisProgress = AppleHealthImportProgress(phase = AppleHealthImportPhase.QUEUED),
            appleHealthImportAnalysis = null,
            selectedAppleHealthImportCategories = emptySet(),
            appleHealthImportProgress = null,
            appleHealthImportResult = null,
            appleHealthImportError = null,
            appleHealthImportPermissionDenied = false,
        )

        runCatching {
            appleHealthImportWorkController.persistReadPermission(uri)
            appleHealthImportService.analyzeStagedAppleHealthExport(uri, fingerprint) { progress ->
                _uiState.value = _uiState.value.copy(
                    appleHealthAnalysisProgress = progress,
                )
            }
        }.onSuccess { analysis ->
            val detectedCategories = analysis.categorySummaries
                .mapTo(mutableSetOf()) { it.category }
            lastAnalyzedAppleHealthExportFingerprint = fingerprint.takeIf { it.isIdentifiable() }
            _uiState.value = _uiState.value.copy(
                isAnalyzingAppleHealth = false,
                appleHealthAnalysisProgress = null,
                appleHealthImportAnalysis = analysis,
                selectedAppleHealthImportCategories = detectedCategories,
                appleHealthImportError = null,
                appleHealthImportPermissionDenied = false,
            )
        }.onFailure { error ->
            Log.e(AppleHealthImportWorker.LogTag, "Apple Health analysis failed", error)
            pendingAppleHealthImportUri = null
            _uiState.value = _uiState.value.copy(
                isAnalyzingAppleHealth = false,
                appleHealthAnalysisProgress = null,
                appleHealthImportAnalysis = null,
                selectedAppleHealthImportCategories = emptySet(),
                appleHealthImportResult = null,
                appleHealthImportError = AppleHealthImportErrorFormatter.details(error),
                appleHealthImportPermissionDenied = AppleHealthImportErrorFormatter.isPermissionDenied(error),
            )
        }
    }

    fun setAppleHealthImportCategorySelected(category: AppleHealthImportCategory, selected: Boolean) {
        val current = _uiState.value.selectedAppleHealthImportCategories
        _uiState.value = _uiState.value.copy(
            selectedAppleHealthImportCategories = if (selected) {
                current + category
            } else {
                current - category
            },
        )
    }

    fun importSelectedAppleHealthExport() {
        val state = _uiState.value
        if (state.isAnalyzingAppleHealth || state.isImportingAppleHealth) return
        val uri = pendingAppleHealthImportUri ?: return
        val selectedCategories = state.selectedAppleHealthImportCategories
        if (selectedCategories.isEmpty()) return
        val expectedSelectedRecords = state.appleHealthImportAnalysis
            ?.categorySummaries
            ?.filter { it.category in selectedCategories }
            ?.sumOf { it.convertedRecords }
            ?: 0
        val expectedParsedElements = state.appleHealthImportAnalysis?.parsedElements ?: 0

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isImportingAppleHealth = true,
                appleHealthImportProgress = AppleHealthImportProgress(
                    phase = AppleHealthImportPhase.QUEUED,
                    expectedSelectedRecords = expectedSelectedRecords,
                    expectedParsedElements = expectedParsedElements,
                ),
                appleHealthImportResult = null,
                appleHealthImportError = null,
                appleHealthImportPermissionDenied = false,
            )

            runCatching {
                appleHealthImportWorkController.enqueue(
                    uri = uri,
                    selectedCategories = selectedCategories,
                    expectedSelectedRecords = expectedSelectedRecords,
                    expectedParsedElements = expectedParsedElements,
                )
            }
                .onSuccess { workId ->
                    currentAppleHealthImportWorkId = workId
                }
                .onFailure { error ->
                    Log.e(AppleHealthImportWorker.LogTag, "Apple Health import enqueue failed", error)
                    _uiState.value = _uiState.value.copy(
                        isImportingAppleHealth = false,
                        appleHealthImportProgress = null,
                        appleHealthImportResult = null,
                        appleHealthImportError = AppleHealthImportErrorFormatter.details(error),
                        appleHealthImportPermissionDenied = AppleHealthImportErrorFormatter.isPermissionDenied(error),
                    )
                }
        }
    }

    private fun observeAppleHealthImportWork() {
        viewModelScope.launch {
            appleHealthImportWorkController.workInfos.collect { workInfos ->
                val workInfo = workInfos.currentAppleHealthImportWork(currentAppleHealthImportWorkId)
                    ?: return@collect
                if (!workInfo.state.isFinished) {
                    currentAppleHealthImportWorkId = workInfo.id
                }
                when (workInfo.state) {
                    WorkInfo.State.ENQUEUED,
                    WorkInfo.State.BLOCKED,
                    WorkInfo.State.RUNNING,
                    -> {
	                        _uiState.value = _uiState.value.copy(
	                            isImportingAppleHealth = true,
	                            isAnalyzingAppleHealth = false,
	                            appleHealthImportProgress = appleHealthImportWorkController.progressFor(workInfo)
	                                ?: AppleHealthImportProgress(phase = AppleHealthImportPhase.QUEUED),
	                            appleHealthImportResult = null,
                            appleHealthImportError = null,
                            appleHealthImportPermissionDenied = false,
                        )
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        val result = appleHealthImportWorkController.resultFor(workInfo)
                        Log.d(
                            TAG,
                            "Apple Health import completed imported=${result?.importedRecords ?: 0} " +
                                "failed=${result?.failedRecords ?: 0}",
                        )
	                        _uiState.value = _uiState.value.copy(
	                            isImportingAppleHealth = false,
	                            isAnalyzingAppleHealth = false,
	                            appleHealthImportProgress = null,
	                            appleHealthImportAnalysis = null,
	                            selectedAppleHealthImportCategories = emptySet(),
	                            appleHealthImportResult = result,
	                            appleHealthImportError = null,
	                            appleHealthImportPermissionDenied = false,
	                        )
                    }
                    WorkInfo.State.FAILED -> {
                        val error = appleHealthImportWorkController.errorFor(workInfo)
                            ?: "Apple Health import failed."
                        // The report stays in the app; the log only says that it failed.
                        Log.e(AppleHealthImportWorker.LogTag, "Apple Health import failed")
	                        _uiState.value = _uiState.value.copy(
	                            isImportingAppleHealth = false,
	                            isAnalyzingAppleHealth = false,
	                            appleHealthImportProgress = null,
	                            appleHealthImportResult = null,
	                            appleHealthImportError = error,
	                            appleHealthImportPermissionDenied = appleHealthImportWorkController.permissionDeniedFor(workInfo),
                        )
                    }
                    WorkInfo.State.CANCELLED -> {
                        if (_uiState.value.isImportingAppleHealth) {
                            _uiState.value = _uiState.value.copy(
                                isImportingAppleHealth = false,
                                appleHealthImportProgress = null,
                            )
                        }
                    }
                }
            }
        }
    }

    fun importRouteFiles(uris: List<Uri>) {
        if (uris.isEmpty() || isBulkImportBusy) return

        _uiState.value = _uiState.value.copy(gpxPreparationMessage = null, gpxFolderTruncatedAt = null)
        viewModelScope.launch {
            runBulkUriImport(uris, RouteBulkImportSource.ROUTE_FILES)
        }
    }

    /**
     * Walks the picked tree and hands every FIT file to the bulk importer.
     * Scan outcomes land in the `fitFolder*` state; the import reports through
     * the shared surface tagged [RouteBulkImportSource.FIT_FOLDER].
     */
    fun importFitFolder(treeUri: Uri) {
        if (isBulkImportBusy) return

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isScanningFitFolder = true,
                fitFolderHadNoFitFiles = false,
                fitFolderTruncatedAt = null,
                fitFolderScanError = null,
            )

            val scan = try {
                routeFolderScanner.scan(treeUri, RouteFolderScanner.FitExtensions)
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                Log.e(TAG, "FIT folder scan failed", error)
                _uiState.value = _uiState.value.copy(
                    isScanningFitFolder = false,
                    fitFolderScanError = error.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: error.message?.takeIf { it.isNotBlank() }
                        ?: "The folder could not be read.",
                )
                return@launch
            }

            if (scan.files.isEmpty()) {
                _uiState.value = _uiState.value.copy(
                    isScanningFitFolder = false,
                    fitFolderHadNoFitFiles = true,
                )
                return@launch
            }

            _uiState.value = _uiState.value.copy(
                isScanningFitFolder = false,
                fitFolderTruncatedAt = scan.files.size.takeIf { scan.truncated },
            )
            // URIs, not bytes: each file is opened when the importer reaches it.
            runBulkUriImport(scan.files.map { it.uri }, RouteBulkImportSource.FIT_FOLDER)
        }
    }

    fun importGpxFolder(uri: Uri) = prepareGpxImport(R.string.workout_gpx_folder_failed) {
        require(uri.isLocalWorkoutExportTree())
        val scan = routeFolderScanner.scan(uri, listOf(".gpx"))
        _uiState.value = _uiState.value.copy(
            gpxFolderTruncatedAt = scan.files.size.takeIf { scan.truncated },
            gpxPreparationMessage = R.string.workout_gpx_folder_empty.takeIf { scan.files.isEmpty() },
        )
        if (scan.files.isNotEmpty()) {
            runBulkImport(scan.files.map { it.uri }, RouteBulkImportSource.ROUTE_FILES, routeFileImporter::importGpxDocument)
        }
    }

    fun importGpxZip(uri: Uri) = prepareGpxImport(R.string.workout_gpx_zip_failed) {
        routeFileImporter.withGpxArchive(uri) { entries ->
            runBulkImport(entries, RouteBulkImportSource.ROUTE_FILES, load = { (name, file) ->
                routeFileImporter.importGpxEntry(name, file)
            })
        }
    }

    private fun prepareGpxImport(errorRes: Int, block: suspend () -> Unit) {
        if (isBulkImportBusy) return
        _uiState.value = _uiState.value.copy(
            isPreparingGpxImport = true, gpxPreparationMessage = null, gpxFolderTruncatedAt = null,
            routeImportProgress = null, routeImportResult = null, routeImportError = null,
        )
        viewModelScope.launch {
            try {
                block()
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                _uiState.value = _uiState.value.copy(
                    gpxPreparationMessage = if (error.isPermissionFailure()) R.string.screen_error_permission_denied else errorRes,
                    isImportingRouteFiles = false,
                )
            } finally {
                _uiState.value = _uiState.value.copy(isPreparingGpxImport = false)
            }
        }
    }

    private suspend fun runBulkUriImport(uris: List<Uri>, source: RouteBulkImportSource) = runBulkImport(
        uris, source, routeFileImporter::import, routeFileImporter::importFitWellnessHrv,
    )

    private suspend fun <T> runBulkImport(
        files: List<T>,
        source: RouteBulkImportSource,
        load: suspend (T) -> RouteFileImport,
        loadHrv: suspend (T) -> List<FitHrvReading> = { emptyList() },
    ) {
        val totalFiles = files.size
        var importedFiles = 0
        var failedFiles = 0
        var lastError: String? = null

        _uiState.value = _uiState.value.copy(
            isImportingRouteFiles = true,
            routeImportSource = source,
            routeImportProgress = RouteBulkImportProgress(totalFiles = totalFiles),
            routeImportResult = null,
            routeImportError = null,
        )

        // Each insert also hands Health Connect what waits in the local copy, and Health Connect
        // rate-limits per call: one insert per file would be one call per file. Flush in batches.
        val pending = mutableListOf<Pair<ActivityWriteRequest, List<ActivityRecordingMarker>>>()
        var pendingRoutePoints = 0
        // Garmin wellness FIT files carry nightly HRV; they batch separately.
        val pendingHrvFiles = mutableListOf<List<FitHrvReading>>()

        suspend fun flushHrv() {
            if (pendingHrvFiles.isEmpty()) return
            val files = pendingHrvFiles.toList()
            pendingHrvFiles.clear()
            try {
                val outcome = fitHrvImportService.writeFiles(files)
                importedFiles += outcome.importedFiles
                failedFiles += outcome.failedFiles
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                failedFiles += files.size
                lastError = error.localizedMessage ?: error.message ?: "HRV import failed."
                Log.e(TAG, "Garmin HRV import failed", error)
            }
        }

        suspend fun flush() {
            if (pending.isEmpty()) return
            val batch = pending.toList()
            pending.clear()
            pendingRoutePoints = 0
            val ids = try {
                activityRepository.writeActivityEntries(batch.map { it.first })
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                Log.w(TAG, "Route bulk import batch failed; retrying file by file", error)
                null
            }
            if (ids != null) {
                batch.forEachIndexed { index, (request, markers) ->
                    val id = request.importSessionClientRecordId() ?: ids.getOrNull(index)
                    try {
                        if (id != null) markerRepository?.storeImportedMarkers(id, markers)
                        importedFiles++
                    } catch (error: IllegalStateException) {
                        // Health Connect has already saved the workout. Do not retry its write for local metadata.
                        failedFiles++
                        lastError = error.message
                    }
                }
                recordingPreferences.lastActivityExerciseType = batch.last().first.exerciseType
                return
            }
            // The batched insert is atomic; retry file by file so only the bad one fails.
            for ((request, markers) in batch) {
                try {
                    val id = activityRepository.writeActivityEntry(request)
                    markerRepository?.storeImportedMarkers(request.importSessionClientRecordId() ?: id, markers)
                    importedFiles += 1
                    recordingPreferences.lastActivityExerciseType = request.exerciseType
                } catch (error: Throwable) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    failedFiles += 1
                    lastError = error.localizedMessage ?: error.message ?: "Route import failed."
                    Log.e(TAG, "Route bulk import file failed in batch retry", error)
                }
            }
        }

        for ((index, file) in files.withIndex()) {
            _uiState.value = _uiState.value.copy(
                routeImportProgress = RouteBulkImportProgress(
                    totalFiles = totalFiles,
                    importedFiles = importedFiles,
                    failedFiles = failedFiles,
                    currentFileIndex = index + 1,
                ),
            )

            runCatching { loadBulkRoute(load(file)) }.onSuccess { (request, markers) ->
                pending += request to markers
                pendingRoutePoints += request.routePoints.size
                if (pending.size >= MaxPendingImportFiles || pendingRoutePoints >= MaxPendingImportRoutePoints) {
                    flush()
                }
            }.onFailure { error ->
                // A non-activity FIT may be a wellness file with nightly HRV.
                if (error is kotlinx.coroutines.CancellationException) throw error
                val hrvReadings = loadHrv(file)
                if (hrvReadings.isNotEmpty()) {
                    pendingHrvFiles += hrvReadings
                    if (pendingHrvFiles.size >= MaxPendingImportFiles) {
                        flushHrv()
                    }
                } else {
                    failedFiles += 1
                    lastError = error.localizedMessage ?: error.message ?: "Route import failed."
                    Log.e(TAG, "Route bulk import failed index=${index + 1}", error)
                }
            }
        }
        flush()
        flushHrv()

        _uiState.value = _uiState.value.copy(
            isImportingRouteFiles = false,
            routeImportProgress = null,
            routeImportResult = RouteBulkImportResult(
                totalFiles = totalFiles,
                importedFiles = importedFiles,
                failedFiles = failedFiles,
            ),
            routeImportError = lastError.takeIf { failedFiles > 0 },
        )
    }

    private suspend fun loadBulkRoute(routeImport: RouteFileImport): Pair<ActivityWriteRequest, List<ActivityRecordingMarker>> {
        val preferredType = preferredActivityType(requireGpsRoute = routeImport.points.isNotEmpty())
        // Exact times and a deterministic client id keep repeated imports from creating duplicate workouts.
        val request = routeImport.toImportWriteRequest(preferredType, ActivityRecordSource.FILE, calorieContext())
            ?: formWriteRequest(routeImport, preferredType)
            ?: throw IllegalArgumentException("Imported route could not be converted into an activity.")
        if (!activityRepository.hasActivityWritePermission(request)) {
            throw SecurityException("Activity import write permissions are missing.")
        }
        return request to routeImport.markers
    }

    /** A route with no timestamps has no time of its own. The entry form's defaults supply one, as before. */
    private fun formWriteRequest(routeImport: RouteFileImport, preferredType: ActivityEntryType): ActivityWriteRequest? {
        // Any consistent unit pair works: nobody reads the text.
        val importUnits = ActivityEntryUnits.uniform(unitPreferences.unitSystem)
        val routeState = initialActivityEntryState(
            clock = clock,
            repository = activityRepository,
            selectedActivityType = preferredType,
        ).withRouteImport(
            routeImport = routeImport,
            units = importUnits,
            clock = clock,
            calorieContext = calorieContext(),
        )
        return buildWriteRequest(routeState, importUnits)
    }

    private fun calorieContext() = CalorieEstimateContext(
        profile = bodyProfilePreferences?.bodyProfile() ?: BodyProfile(),
        today = LocalDate.now(clock),
    )

    private fun preferredActivityType(requireGpsRoute: Boolean = false) =
        DefaultActivityEntryTypes
            .filter { !requireGpsRoute || it.supportsGpsRoute }
            .ifEmpty { DefaultActivityEntryTypes }
            .let { activityTypes ->
                val preferredExerciseType = recordingPreferences.favoriteActivityExerciseType
                    ?.takeIf { exerciseType -> activityTypes.any { it.exerciseType == exerciseType } }
                    ?: recordingPreferences.lastActivityExerciseType
                        ?.takeIf { exerciseType -> activityTypes.any { it.exerciseType == exerciseType } }
                activityTypes.firstOrNull { it.exerciseType == preferredExerciseType }
                    ?: activityTypes.first()
            }
}

internal fun List<WorkInfo>.currentAppleHealthImportWork(currentWorkId: UUID?): WorkInfo? {
    if (currentWorkId != null) {
        firstOrNull { workInfo -> workInfo.id == currentWorkId }?.let { return it }
    }
    return firstOrNull { workInfo -> !workInfo.state.isFinished }
}
