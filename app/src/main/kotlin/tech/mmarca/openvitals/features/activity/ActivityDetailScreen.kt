package tech.mmarca.openvitals.features.activity

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.core.presentation.resolve
import tech.mmarca.healthcalculations.insights.ActivitySplits
import tech.mmarca.healthcalculations.insights.SplitSource
import tech.mmarca.healthcalculations.model.ActivityCadenceKind
import tech.mmarca.healthcalculations.insights.HeartRateRecoveryReading
import tech.mmarca.healthcalculations.model.ActivityCadenceSample
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.domain.model.CoMapsNavigationSnapshot
import tech.mmarca.openvitals.domain.model.PowerSample
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.SpeedSample
import tech.mmarca.openvitals.ui.components.ErrorMessage
import tech.mmarca.openvitals.ui.components.FullScreenLoading
import tech.mmarca.openvitals.ui.components.OpenVitalsButton
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.theme.Spacing
import tech.mmarca.openvitals.healthconnect.openHealthConnectPermissionSettings
import kotlinx.coroutines.launch

@Composable
internal fun ActivityDetailScreen(
    viewModel: ActivityDetailViewModel,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onEditActivity: (String) -> Unit = {},
    onDeleteActivity: () -> Unit = {},
    onOpenPlan: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val exportScope = rememberCoroutineScope()
    val error = state.error
    val workout = state.workout
    val routeGaps = state.routeGaps
    val exportWorkout = workout.takeIf { routeGaps != null }
    var hideEndpoints by rememberSaveable { mutableStateOf(false) }
    var imageOptions by rememberSaveable { mutableStateOf(false) }
    if (imageOptions && exportWorkout != null) {
        WorkoutShareImageDialog(
            exportWorkout, routeGaps.orEmpty(), unitFormatter, hideEndpoints,
            viewModel::routeGapsStillAvailable, onDismiss = { imageOptions = false },
        )
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshMarkers()
        viewModel.refreshRouteGapState()
    }
    val routeExports = rememberActivityRouteExportActions(
        exportWorkout, state.markers, routeGaps.orEmpty(), hideEndpoints, viewModel::routeGapsStillAvailable,
    )
    val series = ActivityWorkoutSeries(
        heartRate = state.heartRateSamples,
        speed = state.speedSamples,
        cadence = state.cadenceSamples,
        routeGaps = routeGaps.orEmpty(),
        power = state.powerSamples,
    )
    val workoutExports = rememberActivityWorkoutExportActions(
        exportWorkout, series, hideEndpoints, viewModel::routeGapsStillAvailable,
    )
    when {
        state.isLoading -> FullScreenLoading()
        error != null -> ErrorMessage(message = error.resolve().orEmpty())
        workout != null -> ActivityDetailContent(
            workout = workout,
            heartRateSamples = state.heartRateSamples,
            heartRateRecovery = state.heartRateRecovery,
            heartRateZones = state.heartRateZones,
            speedSamples = state.speedSamples,
            cadenceSamples = state.cadenceSamples,
            powerSamples = state.powerSamples,
            runDynamics = state.runDynamics,
            vo2Max = state.vo2Max,
            comparison = state.comparison,
            insights = state.insights,
            markers = state.markers,
            routeAnalysis = state.routeAnalysis,
            routeGaps = routeGaps,
            onRouteGapsRecovered = viewModel::load,
            coMapsSamples = state.coMapsSamples,
            splits = state.splits,
            splitDistanceMeters = state.splitDistanceMeters,
            slowestSplitPaceSeconds = state.slowestSplitPaceSeconds,
            fastestSplitPaceSeconds = state.fastestSplitPaceSeconds,
            splitSpeedTrace = state.splitSpeedTrace,
            elevationSamples = state.elevationSamples,
            isDeleting = state.isDeleting,
            unitFormatter = unitFormatter,
            dateTimeFormatterProvider = dateTimeFormatterProvider,
            onEditActivity = onEditActivity,
            onDeleteActivity = { viewModel.deleteActivity(onDeleteActivity) },
            linkedPlanTitle = state.linkedPlan?.title,
            onOpenPlan = onOpenPlan,
            onOpenRouteInMap = {
                val trimEndpoints = hideEndpoints
                if (routeGaps != null) exportScope.launch {
                    val opened = viewModel.routeGapsStillAvailable(workout, routeGaps) &&
                        context.openActivityRouteInMap(workout, routeGaps, trimEndpoints).isSuccess
                    if (!opened) Toast.makeText(context, R.string.activity_route_open_failed, Toast.LENGTH_LONG).show()
                }
            },
            onSaveRouteAsKml = { routeExports.save(ActivityRouteExportFormat.KML) },
            onShareRouteAsKml = { routeExports.share(ActivityRouteExportFormat.KML) },
            onHideEndpoints = { hideEndpoints = it },
            hideEndpoints = hideEndpoints,
            onShareImage = { imageOptions = true },
            onSaveRouteAsGpx = { routeExports.save(ActivityRouteExportFormat.GPX) },
            onSaveRouteAsKmz = { routeExports.save(ActivityRouteExportFormat.KMZ) },
            onShareRouteAsGpx = { routeExports.share(ActivityRouteExportFormat.GPX) },
            onShareRouteAsKmz = { routeExports.share(ActivityRouteExportFormat.KMZ) },
            onSaveWorkoutAsTcx = { workoutExports.save(ActivityWorkoutExportFormat.TCX) },
            onSaveWorkoutAsCsv = { workoutExports.save(ActivityWorkoutExportFormat.CSV) },
            onSaveWorkoutAsFit = { workoutExports.save(ActivityWorkoutExportFormat.FIT) },
            onShareWorkoutAsTcx = { workoutExports.share(ActivityWorkoutExportFormat.TCX) },
            onShareWorkoutAsCsv = { workoutExports.share(ActivityWorkoutExportFormat.CSV) },
            onShareWorkoutAsFit = { workoutExports.share(ActivityWorkoutExportFormat.FIT) },
            onSaveWorkoutAsFitWithRoute = { workoutExports.save(ActivityWorkoutExportFormat.FIT_WITH_ROUTE) },
            onShareWorkoutAsFitWithRoute = { workoutExports.share(ActivityWorkoutExportFormat.FIT_WITH_ROUTE) },
        )
    }
}

@Composable
internal fun ActivityDetailContent(
    workout: ExerciseData,
    heartRateSamples: List<HeartRateSample>,
    heartRateRecovery: HeartRateRecoveryReading?,
    heartRateZones: ActivityHeartRateZoneTime?,
    speedSamples: List<SpeedSample>,
    cadenceSamples: List<ActivityCadenceSample>,
    powerSamples: List<PowerSample> = emptyList(),
    runDynamics: ActivityRunDynamics? = null,
    vo2Max: Double? = null,
    comparison: WorkoutComparison? = null,
    insights: List<WorkoutInsight> = emptyList(),
    markers: List<ActivityRecordingMarker>,
    coMapsSamples: List<CoMapsNavigationSnapshot> = emptyList(),
    splits: ActivitySplits,
    splitDistanceMeters: Double,
    slowestSplitPaceSeconds: Double?,
    fastestSplitPaceSeconds: Double?,
    splitSpeedTrace: ActivitySplitSpeedTrace?,
    elevationSamples: List<ActivityElevationSample>,
    isDeleting: Boolean,
    unitFormatter: UnitFormatter,
    dateTimeFormatterProvider: DateTimeFormatterProvider,
    onEditActivity: (String) -> Unit,
    onDeleteActivity: () -> Unit,
    linkedPlanTitle: String? = null,
    onOpenPlan: (String) -> Unit = {},
    onOpenRouteInMap: () -> Unit,
    onSaveRouteAsGpx: () -> Unit,
    onSaveRouteAsKmz: () -> Unit,
    onShareRouteAsGpx: () -> Unit,
    onShareRouteAsKmz: () -> Unit,
    onSaveWorkoutAsTcx: () -> Unit = {},
    onSaveWorkoutAsCsv: () -> Unit = {},
    onSaveWorkoutAsFit: () -> Unit = {},
    onShareWorkoutAsTcx: () -> Unit = {},
    onShareWorkoutAsCsv: () -> Unit = {},
    onShareWorkoutAsFit: () -> Unit = {},
    onSaveWorkoutAsFitWithRoute: () -> Unit = {},
    onShareWorkoutAsFitWithRoute: () -> Unit = {},
    routeGaps: List<RouteGap>? = emptyList(),
    onRouteGapsRecovered: () -> Unit = {},
    routeAnalysis: SavedRouteAnalysis? = null,
    onSaveRouteAsKml: (() -> Unit)? = null,
    onShareRouteAsKml: (() -> Unit)? = null,
    onHideEndpoints: ((Boolean) -> Unit)? = null,
    hideEndpoints: Boolean = false,
    onShareImage: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val goal = remember(workout.notes) { WorkoutGoalResult.parse(workout.notes) }
    val watchFigures = remember(workout.notes) { WatchWorkoutFigures.parse(workout.notes) }
    // The dynamics card charts a run's step cadence; the cadence's own chart stays where that one would be missing or sparse.
    val cadenceKinds = remember(cadenceSamples, runDynamics, workout.startTime, workout.endTime) {
        val inDynamics = runDynamics?.chartsCadence(workout.startTime, workout.endTime) == true
        activityCadenceKinds(cadenceSamples).filterNot { it == ActivityCadenceKind.STEPS && inDynamics }
    }
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            WorkoutSummaryCard(
                workout = workout,
                unitFormatter = unitFormatter,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                onManageDataSources = { openHealthConnectPermissionSettings(context) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (routeGaps == null) item(key = "route-gap-recovery") {
            WorkoutRouteGapRecoveryPrompt(workout.id, onRouteGapsRecovered, Modifier.padding(Spacing.lg))
        }
        item(key = "key-stats") {
            WorkoutKeyStats(
                workout = workout,
                unitFormatter = unitFormatter,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
            )
        }
        if (watchFigures != null || vo2Max != null) {
            item(key = "figures") {
                WorkoutFiguresCard(
                    workout = workout,
                    figures = watchFigures,
                    vo2Max = vo2Max,
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                )
            }
        }
        if (comparison != null) {
            item(key = "comparison") {
                WorkoutComparisonCard(
                    comparison = comparison,
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                )
            }
        }
        goal?.let { goal ->
            item(key = "goal") {
                WorkoutGoalCard(
                    goal = goal,
                    zoneSharePercent = if (goal.kind == WorkoutGoalResult.Kind.ZONE) zoneSharePercent(heartRateZones, goal.target) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                )
            }
        }
        if (insights.isNotEmpty()) {
            item(key = "insights") {
                WorkoutInsightsCard(
                    insights = insights,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                )
            }
        }
        // Keyed, as cards above load later: an item without a key loses its open state when it moves.
        item(key = "metrics") {
            MetricsCard(
                workout = workout,
                unitFormatter = unitFormatter,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        workout.plannedExerciseSessionId?.let { planId ->
            item {
                ActivityLinkedPlanDetailCard(
                    planTitle = linkedPlanTitle,
                    onOpenPlan = { onOpenPlan(planId) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (splits.isNotEmpty) {
            item {
                ActivitySplitsCard(
                    splits = splits,
                    splitDistanceMeters = splitDistanceMeters,
                    slowestPaceSeconds = slowestSplitPaceSeconds,
                    fastestPaceSeconds = fastestSplitPaceSeconds,
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (heartRateSamples.isNotEmpty()) {
            item {
                ActivityHeartRateChartCard(
                    samples = heartRateSamples,
                    sessionStart = workout.startTime,
                    sessionEnd = workout.endTime,
                    pauses = workout.segments.toSessionPauses(),
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (heartRateZones != null) {
            item {
                ActivityHeartRateZonesCard(
                    zoneTime = heartRateZones,
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        // Only a reading with a measured peak is worth a card.
        if (heartRateRecovery != null && heartRateRecovery.peakBpm != null) {
            item {
                HeartRateRecoveryCard(
                    reading = heartRateRecovery,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        // Recorded speed, or the split-derived reconstruction, never both.
        if (speedSamples.isNotEmpty()) {
            item {
                ActivitySpeedChartCard(
                    samples = speedSamples,
                    sessionStart = workout.startTime,
                    sessionEnd = workout.endTime,
                    pauses = workout.segments.toSessionPauses(),
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        } else if (splitSpeedTrace != null) {
            item {
                ActivitySplitSpeedChartCard(
                    trace = splitSpeedTrace,
                    source = splits.source,
                    splitDistanceMeters = splitDistanceMeters,
                    sessionStart = workout.startTime,
                    sessionEnd = workout.endTime,
                    pauses = workout.segments.toSessionPauses(),
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (elevationSamples.isNotEmpty() && routeGaps != null && routeAnalysis?.hasBrokenElevation != true) {
            item {
                ActivityElevationChartCard(
                    samples = elevationSamples,
                    sessionStart = workout.startTime,
                    sessionEnd = workout.endTime,
                    pauses = workout.segments.toSessionPauses(),
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        cadenceKinds.forEach { cadenceKind ->
            item(key = "cadence-$cadenceKind") {
                ActivityCadenceChartCard(
                    samples = cadenceSamples,
                    kind = cadenceKind,
                    sessionStart = workout.startTime,
                    sessionEnd = workout.endTime,
                    pauses = workout.segments.toSessionPauses(),
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (powerSamples.isNotEmpty()) {
            item(key = "power") {
                ActivityPowerChartCard(
                    samples = powerSamples,
                    sessionStart = workout.startTime,
                    sessionEnd = workout.endTime,
                    pauses = workout.segments.toSessionPauses(),
                    unitFormatter = unitFormatter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (runDynamics != null) {
            item(key = "run-dynamics") {
                ActivityRunDynamicsCard(
                    dynamics = runDynamics,
                    sessionStart = workout.startTime,
                    sessionEnd = workout.endTime,
                    pauses = workout.segments.toSessionPauses(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
                )
            }
        }
        item {
            SegmentsCard(
                segments = workout.segments,
                unitFormatter = unitFormatter,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        // The device's laps are the splits card's rows, each with its time; a route's splits stand in for none.
        val lapsShownAsSplits = splits.isNotEmpty && (splits.source == SplitSource.DEVICE_LAPS || workout.laps.isEmpty())
        if (!lapsShownAsSplits) item {
            LapsCard(
                laps = workout.laps,
                unitFormatter = unitFormatter,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (routeGaps != null && workout.route.points.isNotEmpty() && onHideEndpoints != null) item {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs)) {
                WorkoutPrivacyOption(hideEndpoints, onHideEndpoints)
            }
        }
        if (routeGaps != null) item {
            RouteCard(
                workout = workout,
                unitFormatter = unitFormatter,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                onOpenRouteInMap = onOpenRouteInMap,
                routeGaps = routeGaps,
                analysis = routeAnalysis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        item(key = "session-details") {
            SessionDetailsCard(
                workout = workout,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (routeGaps != null) item {
            // Recovery blocks export; otherwise route formats need a route and metrics can stand alone.
            val hasExportableRoute = workout.route.status == ExerciseRouteStatus.DATA &&
                workout.route.points.isNotEmpty()
            WorkoutExportCard(
                onSaveAsTcx = onSaveWorkoutAsTcx,
                onSaveAsCsv = onSaveWorkoutAsCsv,
                onSaveAsFit = onSaveWorkoutAsFit,
                onShareAsTcx = onShareWorkoutAsTcx,
                onShareAsCsv = onShareWorkoutAsCsv,
                onShareAsFit = onShareWorkoutAsFit,
                onSaveRouteAsKml = onSaveRouteAsKml.takeIf { hasExportableRoute },
                onShareRouteAsKml = onShareRouteAsKml.takeIf { hasExportableRoute },
                onShareImage = onShareImage,
                onSaveRouteAsGpx = onSaveRouteAsGpx.takeIf { hasExportableRoute },
                onSaveRouteAsKmz = onSaveRouteAsKmz.takeIf { hasExportableRoute },
                onShareRouteAsGpx = onShareRouteAsGpx.takeIf { hasExportableRoute },
                onShareRouteAsKmz = onShareRouteAsKmz.takeIf { hasExportableRoute },
                onSaveRouteAsFit = onSaveWorkoutAsFitWithRoute.takeIf { hasExportableRoute },
                onShareRouteAsFit = onShareWorkoutAsFitWithRoute.takeIf { hasExportableRoute },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
            )
        }
        if (routeGaps != null) item {
            ActivityRouteAnalysisCard(
                workout = workout,
                markers = markers,
                histogram = routeAnalysis?.histogram.orEmpty(),
                routeGaps = routeGaps,
                unitFormatter = unitFormatter,
                dateTimeFormatterProvider = dateTimeFormatterProvider,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (coMapsSamples.isNotEmpty()) {
            item {
                ActivityCoMapsNavigationCard(
                    samples = coMapsSamples,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        if (workout.isOwnEntry && workout.id.isNotBlank()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OpenVitalsButton(
                        onClick = { onEditActivity(workout.id) },
                        enabled = !isDeleting,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.cd_edit_entry),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                    OpenVitalsOutlinedButton(
                        onClick = onDeleteActivity,
                        enabled = !isDeleting,
                        buttonColors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.action_delete),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
