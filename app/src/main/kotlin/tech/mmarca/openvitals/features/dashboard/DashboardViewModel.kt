package tech.mmarca.openvitals.features.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import tech.mmarca.openvitals.R
import tech.mmarca.healthcalculations.model.DatePeriod
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.openvitals.core.performance.DefaultDispatcherProvider
import tech.mmarca.openvitals.core.performance.AppForegroundGate
import tech.mmarca.openvitals.data.mirror.sync.MirrorSync
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.core.performance.LoadCoordinator
import tech.mmarca.openvitals.data.repository.BleDeviceRepository
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability
import tech.mmarca.openvitals.domain.model.RefreshMode
import tech.mmarca.openvitals.domain.preferences.ActivityWeekMode
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.healthcalculations.preferences.SleepWindow
import tech.mmarca.openvitals.domain.model.BleRecordingMetrics
import tech.mmarca.openvitals.domain.model.DashboardData
import tech.mmarca.openvitals.domain.model.DashboardMetric
import tech.mmarca.openvitals.domain.model.DashboardQuery
import tech.mmarca.openvitals.domain.model.DashboardTileDetail
import tech.mmarca.openvitals.domain.model.dashboardMetricLoadGroups
import tech.mmarca.openvitals.domain.model.mergeLoaded
import tech.mmarca.openvitals.data.repository.contract.ActivityRepository
import tech.mmarca.openvitals.data.repository.contract.BodyEnergyRepository
import tech.mmarca.openvitals.data.repository.contract.BodyEnergyTimelineQuery
import tech.mmarca.openvitals.data.repository.contract.DashboardWidgetSizePreferences
import tech.mmarca.openvitals.data.repository.contract.HealthRepository
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.domain.usecase.LoadDashboardDayUseCase
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.data.sync.BodyEnergyChainSyncService
import tech.mmarca.openvitals.data.sync.HistorySyncScheduler
import tech.mmarca.openvitals.features.homewidgets.HomeWidgetRefreshScheduler
import tech.mmarca.openvitals.features.medications.dashboardTile
import java.time.LocalDate
import tech.mmarca.openvitals.healthconnect.HealthConnectFeature
import tech.mmarca.openvitals.healthconnect.withHealthConnectReadOutcome
import tech.mmarca.openvitals.sensors.ble.BleSensorCoordinator
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val loadDashboardDayUseCase: LoadDashboardDayUseCase,
    private val repository: HealthRepository,
    private val prefs: PreferencesRepository,
    private val unitFormatter: UnitFormatter,
    private val dateTimeFormatterProvider: DateTimeFormatterProvider,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
    private val activityRepository: ActivityRepository? = null,
    private val bodyEnergyRepository: BodyEnergyRepository? = null,
    private val bleDeviceRepository: BleDeviceRepository? = null,
    private val bleSensorCoordinator: BleSensorCoordinator? = null,
    private val historySyncScheduler: HistorySyncScheduler? = null,
    private val homeWidgetRefreshScheduler: HomeWidgetRefreshScheduler? = null,
    private val chainSyncService: BodyEnergyChainSyncService? = null,
    private val medicalRecords: MedicalRecordsRepository? = null,
    private val foregroundGate: AppForegroundGate? = null,
    private val mirrorSync: MirrorSync? = null,
    private val openWatchLink: tech.mmarca.openvitals.openwatch.OpenWatchLink? = null,
    private val writeEpoch: tech.mmarca.openvitals.core.performance.HealthDataWriteEpoch? = null,
    private val widgetSizePrefs: DashboardWidgetSizePreferences? = null,
    private val medications: tech.mmarca.openvitals.data.repository.contract.MedicationRepository? = null,
) : ViewModel() {

    val minimumOnboardingPermissions get() = repository.minimumOnboardingPermissions

    private val _uiState = MutableStateFlow(
        DashboardUiState(
            // Appends widgets added by an update to a layout saved before them.
            dashboardWidgets = dashboardWidgetIdsWithNewOnesAppended(
                storedIds = prefs.dashboardWidgetOrder(),
                knownIds = prefs.dashboardKnownWidgetIds(),
                persist = { order, known ->
                    order?.let(prefs::setDashboardWidgetOrder)
                    prefs.setDashboardKnownWidgetIds(known)
                },
            ),
            placedDashboardWidgets = prefs.dashboardWidgetOrder()
                ?.let { stored -> dashboardWidgetIdsFromStored(stored).toSet() }
                .orEmpty(),
            dashboardWidgetSizes = dashboardWidgetSizesFromStored(
                widgetSizePrefs?.dashboardWidgetSizes().orEmpty(),
            ),
            dailyGoals = prefs.dashboardDailyGoals(),
            sleepWindow = prefs.sleepWindow,
            activityWeekMode = prefs.activityWeekMode,
            showOpenVitalsCalculatedCalories = prefs.showOpenVitalsCalculatedCalories,
        )
    )
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()
    private val loadCoordinator = LoadCoordinator()
    private var userPinnedPastDay = false
    private var permissionPromptDismissedForLoad = false
    private var loadGeneration = 0L

    /** The tile the size sheet was last opened for: its chart is read while the user compares sizes. */
    private var sizePreviewWidget: DashboardWidgetId? = null

    /** Serialises publishing: each merge is a read-modify-write of the shared state. */
    private val publishMutex = Mutex()

    /**
     * The day being loaded, or null once settled. A NORMAL request for the
     * same day is absorbed; FORCE and date changes restart.
     */
    private var inFlightLoadDate: LocalDate? = null

    /** The copy changed while a load was reading it: some tiles may show what was there before. */
    private var copyChangedDuringLoad = false

    /** Lets a resume keep the day on screen. Absent without the write count, and then every resume reloads. */
    private val resumeFreshness = writeEpoch?.let { writes ->
        DashboardResumeFreshness({ writes.value + prefs.changeEpoch })
    }

    init {
        observeOpenWatch()
        observeMedications()
        observeSensorStatus()
        observeBodyEnergyRebuild()
        observeRateLimit()
        observeMirror()
        load(_uiState.value.selectedDate)
    }

    /** A pull of the local copy brought something new: the day on screen is read again from it. */
    private fun observeMirror() {
        val sync = mirrorSync ?: return
        viewModelScope.launch {
            sync.dataChanged.collect {
                // A load under way is left to finish, then the day is read again: on a return to the app
                // the pull often ends before the load does.
                if (inFlightLoadDate == null) reloadSelectedDay() else copyChangedDuringLoad = true
            }
        }
    }

    private fun reloadSelectedDay() = forceLoad(_uiState.value.selectedDate, RefreshMode.NORMAL)

    /** The banner counts down from the deadline; when it passes, the degraded tiles are asked for again. */
    private fun observeRateLimit() {
        viewModelScope.launch {
            repository.rateLimitDeadlineEpochMillis.collect { deadline ->
                _uiState.update { state -> state.copy(rateLimitDeadlineEpochMillis = deadline.takeIf { it > 0L }) }
            }
        }
        DashboardRateLimitRecovery(
            deadlines = repository.rateLimitDeadlineEpochMillis,
            canReload = {
                _uiState.value.degradedWidgets.isNotEmpty() &&
                    inFlightLoadDate == null &&
                    foregroundGate?.isForeground != false
            },
            reload = ::reloadDegradedWidgets,
        ).start(viewModelScope)
    }

    /** Reloads only the tiles whose reads were refused; the others keep what they have. */
    private fun reloadDegradedWidgets() {
        val degraded = _uiState.value.degradedWidgets
        if (degraded.isEmpty()) return
        forceLoad(_uiState.value.selectedDate, RefreshMode.NORMAL, onlyWidgets = degraded)
    }

    private fun observeBodyEnergyRebuild() {
        val service = chainSyncService ?: return
        viewModelScope.launch {
            // The rebuild dropped today's Body Energy row; reload so the card re-chains.
            service.chainRebuilt.collect {
                forceLoad(_uiState.value.selectedDate, RefreshMode.NORMAL)
            }
        }
    }

    fun refresh() {
        load(_uiState.value.selectedDate, RefreshMode.FORCE)
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    /** The OpenWatch tile follows OpenLink's state; a change rebuilds the grid around it. */
    private fun observeOpenWatch() {
        val link = openWatchLink ?: return
        _uiState.update { it.copy(openWatch = link.tile.value) }
        viewModelScope.launch {
            link.tile.collect { tile ->
                if (tile != _uiState.value.openWatch) {
                    _uiState.update { it.copy(openWatch = tile) }
                    rebuildDisplay()
                }
            }
        }
    }

    /** The medications tile follows the app's own tables: a change there reads it again, and so does a return to the screen. */
    private fun observeMedications() {
        val repository = medications ?: return
        viewModelScope.launch {
            refreshMedicationsTile()
            repository.changes().collect { refreshMedicationsTile() }
        }
    }

    private suspend fun refreshMedicationsTile() {
        val tile = runCatching { medications?.dashboardTile(java.time.LocalDateTime.now()) }
            .getOrElse { if (it is CancellationException) throw it else null }
        if (tile != _uiState.value.medications) {
            _uiState.update { it.copy(medications = tile) }
            rebuildDisplay()
        }
    }

    /** The tile's sync button: the watch it shows, through OpenWatch. */
    fun syncWatchNow() {
        val deviceId = _uiState.value.openWatch?.deviceId ?: return
        openWatchLink?.requestSync(deviceId)
    }

    /** The tile itself: OpenWatch, or its consent screen while it waits. */
    fun openOpenWatch(context: android.content.Context) {
        openWatchLink?.open(context)
    }

    private fun observeSensorStatus() {
        val deviceRepository = bleDeviceRepository ?: return
        val metricsFlow = bleSensorCoordinator?.metrics ?: flowOf(BleRecordingMetrics())
        viewModelScope.launch {
            combine(
                deviceRepository.devicesFlow,
                metricsFlow,
            ) { devices, metrics ->
                devices.toDashboardSensorStatus(metrics.deviceStatuses)
            }.collect { sensorStatus ->
                _uiState.update { it.copy(sensorStatus = sensorStatus) }
            }
        }
    }

    fun deleteActivityEntry(entryId: String) {
        if (entryId.isBlank()) return
        val activityRepository = activityRepository ?: return
        val entry = _uiState.value.data?.workouts.orEmpty()
            .plus(_uiState.value.data?.workout)
            .filterNotNull()
            .firstOrNull { it.id == entryId } ?: return
        if (!entry.isOwnEntry) return

        viewModelScope.launch {
            runCatching {
                activityRepository.deleteActivityEntry(entryId)
            }.onSuccess {
                refresh()
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    error = error.toScreenError(R.string.screen_error_delete_activity),
                )
            }
        }
    }

    fun refreshPreferences() {
        val sleepWindow = prefs.sleepWindow
        val activityWeekMode = prefs.activityWeekMode
        val showOpenVitalsCalculatedCalories = prefs.showOpenVitalsCalculatedCalories
        val dailyGoals = prefs.dashboardDailyGoals()
        val current = _uiState.value
        val sleepRangeChanged = current.sleepWindow != sleepWindow
        val activityWeekModeChanged = current.activityWeekMode != activityWeekMode
        val calorieModeChanged = current.showOpenVitalsCalculatedCalories != showOpenVitalsCalculatedCalories
        if (
            sleepRangeChanged ||
            activityWeekModeChanged ||
            calorieModeChanged ||
            current.dailyGoals != dailyGoals
        ) {
            viewModelScope.launch {
                val display = current.data?.let { data ->
                    buildDisplay(data, dailyGoals, current.loadingWidgets)
                } ?: current.display
                _uiState.value = current.copy(
                    sleepWindow = sleepWindow,
                    activityWeekMode = activityWeekMode,
                    showOpenVitalsCalculatedCalories = showOpenVitalsCalculatedCalories,
                    dailyGoals = dailyGoals,
                    display = display,
                )
            }
        }
        if (sleepRangeChanged || activityWeekModeChanged || calorieModeChanged) {
            // Bypasses the in-flight dedupe: the running load read old preferences.
            forceLoad(current.selectedDate, RefreshMode.NORMAL)
        }
    }

    fun resumeCurrentDay() {
        refreshPreferences()
        // A dose may have come due while the screen was away, whether or not the day's readings are fresh.
        viewModelScope.launch { refreshMedicationsTile() }
        // A return to today reloads unless this app changed nothing since a recent load:
        // see [DashboardResumeFreshness]. Other apps' writes arrive through the copy's pull.
        if (!userPinnedPastDay) {
            val today = LocalDate.now()
            if (_uiState.value.selectedDate == today && resumeFreshness?.isFresh(today) == true) return
            load(today)
        }
    }

    fun load(date: LocalDate, refreshMode: RefreshMode = RefreshMode.NORMAL) {
        val clampedDate = date.coerceAtMost(LocalDate.now())
        if (refreshMode == RefreshMode.NORMAL && clampedDate == inFlightLoadDate) return
        forceLoad(date = clampedDate, refreshMode = refreshMode)
    }

    private fun forceLoad(
        date: LocalDate,
        refreshMode: RefreshMode,
        /** A partial pass: only these tiles are read and marked loading. Null reads the whole day. */
        onlyWidgets: Set<DashboardWidgetId>? = null,
    ) {
        val clampedDate = date.coerceAtMost(LocalDate.now())
        // The date flips before any read, so the navigator answers instantly.
        _uiState.value = _uiState.value.copy(
            selectedDate = clampedDate,
            sortEmptyTilesLast = prefs.dashboardSortEmptyTilesLast,
        )
        val generation = ++loadGeneration
        inFlightLoadDate = clampedDate
        // A whole load starting now reads the copy as it is; a partial one still owes the other tiles.
        if (onlyWidgets == null) copyChangedDuringLoad = false
        val freshnessStamp = resumeFreshness?.begin(clampedDate)
        loadCoordinator.launch(viewModelScope) load@{
            try {
                val clean = runLoadPass(
                    clampedDate = clampedDate,
                    refreshMode = refreshMode,
                    generation = generation,
                    onlyWidgets = onlyWidgets,
                )
                // Only a pass that read every tile, with none refused, is worth keeping on a resume.
                if (clean && onlyWidgets == null && freshnessStamp != null) resumeFreshness.settle(freshnessStamp)
            } finally {
                // A superseded job must not clear the newer load's marker.
                if (isCurrent) inFlightLoadDate = null
            }
            if (isCurrent && copyChangedDuringLoad) reloadSelectedDay()
        }
    }

    private suspend fun LoadCoordinator.LoadScope.runLoadPass(
        clampedDate: LocalDate,
        refreshMode: RefreshMode,
        generation: Long,
        onlyWidgets: Set<DashboardWidgetId>? = null,
    ): Boolean {
        val sleepWindow = prefs.sleepWindow
        val activityWeekMode = prefs.activityWeekMode
        val showOpenVitalsCalculatedCalories = prefs.showOpenVitalsCalculatedCalories
        val dailyGoals = prefs.dashboardDailyGoals()
        permissionPromptDismissedForLoad = false
        val current = _uiState.value
        val availability = repository.availability()
        val granted = if (availability == HealthConnectAvailability.AVAILABLE) {
            repository.grantedPermissions()
        } else {
            emptySet()
        }
        _uiState.value = current.copy(
            selectedDate = clampedDate,
            isRefreshing = true,
            error = null,
            sleepWindow = sleepWindow,
            activityWeekMode = activityWeekMode,
            showOpenVitalsCalculatedCalories = showOpenVitalsCalculatedCalories,
            dailyGoals = dailyGoals,
            healthConnectSyncEnabled = prefs.healthConnectSyncEnabled,
            healthConnectAvailability = availability,
            minimumPermissionsGranted = repository.minimumOnboardingPermissions.all { it in granted },
            loadingWidgets = emptySet(),
        )
        // A partial pass reads the tiles it was given and leaves the others as they are.
        val widgets = _uiState.value.dashboardWidgets.filter { onlyWidgets == null || it in onlyWidgets }
        // Widget order is load order: first-screen tiles read first.
        val orderedMetrics = widgets.mapNotNull { it.toDashboardMetricOrNull() }.distinct()
        val groups = dashboardMetricLoadGroups(orderedMetrics)
        val metricWidgetIds = widgets.filter { it.toDashboardMetricOrNull() != null }.toSet()
        val wantsBodyEnergy = bodyEnergyRepository != null &&
            DashboardWidgetId.BODY_ENERGY in widgets

        // Nothing here may await a metric: the screen shows "loading" tiles at once.
        val existingData = current.data?.takeIf { it.date == clampedDate }
        val hadExistingData = existingData != null
        val seed = (existingData ?: DashboardData(date = clampedDate))
            // A reload re-establishes these; the merge can only add to the set. A partial pass keeps them.
            .let { if (onlyWidgets == null) it.copy(missingPermissions = emptySet()) else it }
        publishDashboardData(
            data = seed,
            loadingWidgets = metricWidgetIds + listOfNotNull(
                DashboardWidgetId.BODY_ENERGY.takeIf { wantsBodyEnergy },
            ),
            sleepWindow = sleepWindow,
            activityWeekMode = activityWeekMode,
            goals = dailyGoals,
        )

        // Children of the coordinator's job, so the next load cancels them.
        val failures = coroutineScope {
            val metricPasses = groups.map { group ->
                async {
                    loadMetricGroup(
                        metrics = group,
                        date = clampedDate,
                        sleepWindow = sleepWindow,
                        activityWeekMode = activityWeekMode,
                        generation = generation,
                    )
                }
            }
            if (wantsBodyEnergy) {
                launch {
                    loadBodyEnergy(
                        date = clampedDate,
                        refreshMode = refreshMode,
                        generation = generation,
                    )
                }
            }
            metricPasses.awaitAll()
        }

        if (!isCurrent) return false
        // One metric failing is that tile's problem. Every metric failing is the screen's.
        val firstFailure = failures.filterNotNull().firstOrNull()
        if (onlyWidgets == null && firstFailure != null && failures.size == groups.size && failures.none { it == null }) {
            _uiState.value = _uiState.value.copy(
                error = firstFailure.toScreenError(R.string.screen_error_generic),
                // Nothing shown before: the error is the whole screen. Otherwise a toast.
                data = if (hadExistingData) _uiState.value.data else null,
                isLoading = false,
                isRefreshing = false,
            )
        }
        // Once per app open, after the load settles: the background passes. Not after a
        // load Health Connect refused; those reads come first when it answers again.
        historySyncScheduler?.let { scheduler ->
            val cleanLoad = failures.all { it == null } && repository.rateLimitRetryAfterMillis() == 0L
            viewModelScope.launch {
                // Three services in a row. Their bookkeeping stays off Main.
                runCatching { withContext(dispatchers.default) { scheduler.drainIncrementalOnce(cleanLoad) } }
            }
        }
        // The home screen shows today, so a settled read of today is its cue.
        if (clampedDate == LocalDate.now()) homeWidgetRefreshScheduler?.refreshNow()
        return failures.all { it == null } && _uiState.value.degradedWidgets.isEmpty()
    }

    /**
     * Loads one group of metrics and merges it in. A failed group is not an
     * error state; [rateLimitedRetryAfterMinutes] separates "no data" from
     * "Health Connect will not answer".
     */
    private suspend fun loadMetricGroup(
        metrics: Set<DashboardMetric>,
        date: LocalDate,
        sleepWindow: SleepWindow,
        activityWeekMode: ActivityWeekMode,
        generation: Long,
    ): Throwable? {
        val widgetIds = _uiState.value.dashboardWidgets
            .filter { it.toDashboardMetricOrNull() in metrics }
            .toSet()
        val query = DashboardQuery(
            date = date,
            sleepWindow = sleepWindow,
            activityWeekMode = activityWeekMode,
            visibleMetrics = metrics,
            // Nothing is gated on a pass any more, so the tile can afford these reads.
            includeHistoricalBaselines = true,
            includeWeeklyTrainingSignals = DashboardMetric.WEEKLY_CARDIO_LOAD in metrics,
            // A chart tile's series comes with its figure, so one loading state covers both.
            tileDetails = dashboardTileDetailsFor(widgetIds, _uiState.value.dashboardWidgetSizes, sizePreviewWidget),
        )
        var failure: Throwable? = null
        var degraded = false
        val loaded = try {
            withHealthConnectReadOutcome { loadDashboardDayUseCase(query) }
                .also { degraded = it.degraded }
                .value
        } catch (error: CancellationException) {
            if (!currentCoroutineContext().isActive) throw error
            failure = error
            null
        } catch (error: Throwable) {
            failure = error
            null
        }
        publishMerged(generation = generation, date = date, clearing = widgetIds, degraded = degraded) { current ->
            if (loaded == null) current else current.mergeLoaded(loaded)
        }
        return failure
    }

    private suspend fun loadBodyEnergy(
        date: LocalDate,
        refreshMode: RefreshMode,
        generation: Long,
    ) {
        val repository = bodyEnergyRepository ?: return
        var degraded = false
        val timeline = try {
            withHealthConnectReadOutcome {
                repository.loadTimeline(
                    BodyEnergyTimelineQuery(
                        period = DatePeriod(date, date),
                        range = TimeRange.DAY,
                        refreshMode = refreshMode,
                    )
                ).latestDay
            }.also { degraded = it.degraded }.value
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            null
        }
        publishMerged(
            generation = generation,
            date = date,
            clearing = setOf(DashboardWidgetId.BODY_ENERGY),
            degraded = degraded,
        ) { current ->
            if (timeline == null) current else current.copy(bodyEnergyTimeline = timeline)
        }
    }

    /** Merges one finished pass into the state under [publishMutex]. [degraded]: its reads were refused. */
    private suspend fun publishMerged(
        generation: Long,
        date: LocalDate,
        clearing: Set<DashboardWidgetId>,
        degraded: Boolean = false,
        merge: (DashboardData) -> DashboardData,
    ) {
        publishMutex.withLock {
            if (generation != loadGeneration) return
            val state = _uiState.value
            if (state.selectedDate != date) return
            val currentData = state.data?.takeIf { it.date == date } ?: return
            _uiState.update {
                it.copy(degradedWidgets = if (degraded) it.degradedWidgets + clearing else it.degradedWidgets - clearing)
            }
            publishDashboardData(
                data = merge(currentData),
                loadingWidgets = state.loadingWidgets - clearing,
                sleepWindow = state.sleepWindow,
                activityWeekMode = state.activityWeekMode,
                goals = state.dailyGoals,
            )
        }
    }

    private suspend fun publishDashboardData(
        data: DashboardData,
        loadingWidgets: Set<DashboardWidgetId>,
        sleepWindow: SleepWindow,
        activityWeekMode: ActivityWeekMode,
        goals: DashboardDailyGoals,
    ) {
        // A reload that found nothing new keeps the old instances, or every
        // animation replays on every sync.
        val current = _uiState.value
        val stableData = if (data == current.data) current.data ?: data else data
        val builtDisplay = buildDisplay(stableData, goals, loadingWidgets)
        val display = if (builtDisplay == current.display) current.display else builtDisplay
        _uiState.value = _uiState.value.copy(
            data = stableData,
            isLoading = false,
            // Done when the last tile stops loading.
            isRefreshing = loadingWidgets.isNotEmpty(),
            unacknowledgedWidgetPermissions = unacknowledgedWidgetPermissions(data.missingPermissions),
            sleepWindow = sleepWindow,
            activityWeekMode = activityWeekMode,
            showOpenVitalsCalculatedCalories = prefs.showOpenVitalsCalculatedCalories,
            dailyGoals = goals,
            display = display,
            loadingWidgets = loadingWidgets,
        )
    }

    fun previousDay() {
        val date = _uiState.value.selectedDate.minusDays(1)
        userPinnedPastDay = date.isBefore(LocalDate.now())
        load(date)
    }

    fun nextDay() {
        val today = LocalDate.now()
        val next = _uiState.value.selectedDate.plusDays(1)
        if (!next.isAfter(today)) {
            userPinnedPastDay = next.isBefore(today)
            load(next)
        }
    }

    fun selectDate(date: LocalDate) {
        val today = LocalDate.now()
        val clampedDate = date.coerceAtMost(today)
        userPinnedPastDay = clampedDate.isBefore(today)
        load(clampedDate)
    }

    fun acknowledgeWidgetMissingPermissions() {
        val missing = _uiState.value.unacknowledgedWidgetPermissions
        if (missing.isEmpty()) return
        prefs.acknowledgePermissionsFor(HealthConnectFeature.DASHBOARD, missing)
        permissionPromptDismissedForLoad = true
        _uiState.value = _uiState.value.copy(unacknowledgedWidgetPermissions = emptySet())
    }

    private fun unacknowledgedWidgetPermissions(missingPermissions: Set<String>): Set<String> =
        if (permissionPromptDismissedForLoad) emptySet()
        else missingPermissions - prefs.acknowledgedPermissionsFor(HealthConnectFeature.DASHBOARD)

    fun toggleDashboardEdit() {
        val editing = !_uiState.value.isEditingDashboard
        sizePreviewWidget = null
        _uiState.value = _uiState.value.copy(isEditingDashboard = editing)
        // Edit mode materialises unsupported metrics; rebuild the display, same data.
        rebuildDisplay()
    }

    private fun rebuildDisplay() {
        val current = _uiState.value
        val data = current.data ?: return
        viewModelScope.launch {
            val display = buildDisplay(data, current.dailyGoals, current.loadingWidgets)
            _uiState.update { it.copy(display = display) }
        }
    }

    fun removeDashboardWidget(widgetId: DashboardWidgetId) {
        updateDashboardLayout(dashboardLayout().removed(widgetId))
    }

    fun addDashboardWidget(widgetId: DashboardWidgetId) {
        // Saved even when it was there: recording the placement keeps an unsupported metric in the grid.
        updateDashboardLayout(dashboardLayout().added(widgetId))
    }

    fun moveDashboardWidget(widgetId: DashboardWidgetId, offset: Int) {
        val current = _uiState.value.dashboardWidgets
        val fromIndex = current.indexOf(widgetId)
        if (fromIndex == -1) return

        val toIndex = (fromIndex + offset).coerceIn(current.indices)
        if (fromIndex == toIndex) return

        updateDashboardLayout(
            dashboardLayout().copy(
                order = current.toMutableList().apply {
                    removeAt(fromIndex)
                    add(toIndex, widgetId)
                },
            )
        )
    }

    fun moveDashboardWidgetToTarget(widgetId: DashboardWidgetId, targetWidgetId: DashboardWidgetId) {
        val layout = dashboardLayout()
        val moved = layout.movedToTarget(widgetId, targetWidgetId, ::isLaidOut)
        // A move the grid would draw the same way is not one.
        if (moved != layout) updateDashboardLayout(moved)
    }

    fun resizeDashboardWidget(widgetId: DashboardWidgetId, size: DashboardWidgetSize) {
        val layout = dashboardLayout()
        val resized = layout.resized(widgetId, size, ::isLaidOut)
        sizePreviewWidget = null
        if (resized == layout) return
        updateDashboardLayout(resized)
        if (size.drawsChart()) loadMissingTileDetail(widgetId)
    }

    /** The size sheet opened for [widgetId]: its chart sizes are drawn from the real series. */
    fun prepareWidgetSizePreviews(widgetId: DashboardWidgetId) {
        sizePreviewWidget = widgetId
        loadMissingTileDetail(widgetId)
    }

    /** Reads [widgetId]'s tile again when its chart has no series yet; the other tiles keep what they have. */
    private fun loadMissingTileDetail(widgetId: DashboardWidgetId) {
        val state = _uiState.value
        val data = state.data ?: return
        val missing = when (widgetId.tileDetailOrNull()) {
            DashboardTileDetail.STEPS_INTRADAY -> data.stepsProgress == null
            DashboardTileDetail.HYDRATION_WEEK -> data.hydrationWeek == null
            null -> false
        }
        if (!missing || widgetId !in state.dashboardWidgets) return
        // A partial pass would cancel a load still running and strand its tiles; that one starts over.
        val onlyWidgets = setOf(widgetId).takeIf { inFlightLoadDate == null }
        forceLoad(state.selectedDate, RefreshMode.NORMAL, onlyWidgets = onlyWidgets)
    }

    private fun dashboardLayout(): DashboardLayout =
        DashboardLayout(order = _uiState.value.dashboardWidgets, sizes = _uiState.value.dashboardWidgetSizes)

    /**
     * The same tiles the grid lays out: an unsupported metric the user never placed is in the
     * tray, not the rows. Counting it put the section boundary one tile off the screen's.
     */
    private fun isLaidOut(widgetId: DashboardWidgetId): Boolean {
        val state = _uiState.value
        return widgetId != DashboardWidgetId.WORKOUT &&
            !(widgetId in state.display.unsupportedIds && widgetId !in state.placedDashboardWidgets)
    }

    private fun updateDashboardLayout(layout: DashboardLayout) {
        val customizableWidgets = customizableDashboardWidgetIds(layout.order)
        prefs.setDashboardWidgetOrder(customizableWidgets.map { it.name })
        if (layout.sizes != _uiState.value.dashboardWidgetSizes) {
            widgetSizePrefs?.setDashboardWidgetSizes(layout.sizes.toStoredDashboardWidgetSizes())
        }
        _uiState.value = _uiState.value.copy(
            dashboardWidgets = customizableWidgets,
            placedDashboardWidgets = customizableWidgets.toSet(),
            dashboardWidgetSizes = layout.sizes,
        )
    }

    private suspend fun buildDisplay(
        data: DashboardData,
        dailyGoals: DashboardDailyGoals,
        loadingWidgets: Set<DashboardWidgetId> = emptySet(),
    ): DashboardDisplayState = withContext(dispatchers.default) {
        DashboardPresentationMapper.build(
            data = data,
            dailyGoals = dailyGoals,
            unitFormatter = unitFormatter,
            dateTimeFormatterProvider = dateTimeFormatterProvider,
            loadingWidgets = loadingWidgets,
            degradedWidgets = _uiState.value.degradedWidgets,
            bodyEnergySetupCompleted = prefs.bodyEnergyCalibration().setupCompleted,
            // Only edit mode shows unsupported metrics, in the add tray.
            includeUnsupported = _uiState.value.isEditingDashboard,
            medicalRecordsAvailable = medicalRecords?.isAvailable() == true,
            openWatch = _uiState.value.openWatch,
            medications = _uiState.value.medications,
        )
            // A reload marks every tile loading. Without the last answers, the sort would reshuffle.
            .withLastDemoted(_uiState.value.display.lastDemoted)
    }
}
