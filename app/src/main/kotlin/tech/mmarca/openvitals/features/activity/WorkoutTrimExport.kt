package tech.mmarca.openvitals.features.activity

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.movingDurationMs
import tech.mmarca.healthcalculations.model.pausedDurationMs
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.export.stageExport
import tech.mmarca.openvitals.core.performance.offMainIo
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.features.activity.maps.OfflineRouteMapOrPreview
import tech.mmarca.openvitals.ui.components.FullScreenLoading
import tech.mmarca.openvitals.ui.components.OpenVitalsIconButton
import tech.mmarca.openvitals.ui.components.OpenVitalsOutlinedButton
import tech.mmarca.openvitals.ui.components.formatElapsedChartLabel
import tech.mmarca.openvitals.ui.theme.Spacing

/**
 * Trim: picks a start and an end on the workout's timeline, previews what is left, and saves or
 * shares only that as a file. The saved workout is not touched.
 *
 * Always composed beside the details, so the file picker's answer finds its launcher: opening the
 * picker stops the app, which closes the dialog. The ends picked stay for the next time.
 */
@Composable
internal fun WorkoutTrimExport(
    workout: ExerciseData,
    series: ActivityWorkoutSeries,
    routeGapMeters: Int?,
    units: UnitFormatter,
    dates: DateTimeFormatterProvider,
    show: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val timeline = remember(workout) { WorkoutTrimTimeline(workout) }
    var from by rememberSaveable(workout.id, timeline.lastSecond) { mutableIntStateOf(0) }
    var until by rememberSaveable(workout.id, timeline.lastSecond) { mutableIntStateOf(timeline.lastSecond) }
    var format by rememberSaveable { mutableStateOf(WorkoutFileFormat.FIT_WITH_ROUTE) }
    val range = timeline.range(from, until)

    fun toast(@StringRes message: Int) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    // Cut again from the ends on screen: the preview may still be a step behind them.
    suspend fun trimmedNow() = withContext(Dispatchers.Default) { workout.trimmedTo(range, series, routeGapMeters) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val destination = result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK }
            ?: return@rememberLauncherForActivityResult
        scope.launch {
            context.saveTrimmedWorkout(trimmedNow(), format, destination)
                .onSuccess { toast(R.string.activity_workout_export_saved) }
                .onFailure { toast(R.string.activity_workout_export_failed) }
        }
    }
    if (!show) return

    WorkoutFullScreenDialog(title = stringResource(R.string.activity_trim_action), onClose = onClose) {
        val preview by produceState<TrimmedWorkout?>(null, workout, series, routeGapMeters, range) {
            // A drag passes through many ends, and the map redraws its whole line for each.
            if (value != null) delay(PreviewSettleMillis)
            value = trimmedNow()
        }
        val trimmed = preview
        if (trimmed == null) {
            FullScreenLoading()
            return@WorkoutFullScreenDialog
        }
        val formats = WorkoutFileFormat.entries.filter { it.supports(trimmed.workout) }
        val chosen = format.takeIf { it in formats } ?: WorkoutFileFormat.FIT
        TrimLayout(
            map = if (workout.route.points.isEmpty()) null else { modifier -> TrimmedRoute(trimmed, modifier) },
        ) {
            Text(
                text = stringResource(R.string.activity_trim_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TrimEnds(timeline, from, until, dates) { newFrom, newUntil ->
                from = newFrom
                until = newUntil
            }
            FigureGrid(trimmedFigures(trimmed.workout, units))
            WorkoutFormatMenu(chosen, enabled = true, choices = formats) { format = it }
            TrimActions(
                // With both ends where they were, this is the full export under another name.
                enabled = from > 0 || until < timeline.lastSecond,
                onSave = {
                    format = chosen
                    try {
                        picker.launch(
                            ActivityResultContracts.CreateDocument(chosen.mimeType)
                                .createIntent(context, trimmed.fileName(chosen)),
                        )
                    } catch (_: ActivityNotFoundException) {
                        toast(R.string.activity_workout_export_failed)
                    }
                },
                onShare = {
                    scope.launch {
                        context.shareTrimmedWorkout(trimmedNow(), chosen)
                            .onFailure { toast(R.string.activity_workout_share_failed) }
                    }
                },
            )
        }
    }
}

/** The map over the controls, or beside them on a wide screen. The controls scroll when they do not fit. */
@Composable
private fun TrimLayout(map: (@Composable (Modifier) -> Unit)?, controls: @Composable () -> Unit) {
    val column = @Composable { modifier: Modifier ->
        Column(
            modifier = modifier.verticalScroll(rememberScrollState()).padding(vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) { controls() }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val controlsHeight = maxHeight * ControlsHeightShare
        when {
            map == null -> column(Modifier.fillMaxWidth())
            maxWidth > maxHeight -> Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                map(Modifier.weight(1f).fillMaxSize())
                column(Modifier.weight(1f))
            }
            else -> Column {
                map(Modifier.weight(1f).fillMaxWidth())
                column(Modifier.fillMaxWidth().heightIn(max = controlsHeight))
            }
        }
    }
}

@Composable
private fun TrimmedRoute(trimmed: TrimmedWorkout, modifier: Modifier) {
    OfflineRouteMapOrPreview(
        points = trimmed.workout.route.points,
        routeBreakIndexes = trimmed.routeBreakIndexes,
        // The route card's map stays open under this one.
        ownTileCache = true,
        modifier = modifier,
    )
}

/** The slider for a rough cut and, as a second is far less than a finger's width on it, a step either way per end. */
@Composable
private fun TrimEnds(
    timeline: WorkoutTrimTimeline,
    from: Int,
    until: Int,
    dates: DateTimeFormatterProvider,
    onChange: (from: Int, until: Int) -> Unit,
) {
    fun move(newFrom: Int, newUntil: Int) {
        val start = newFrom.coerceAtLeast(0)
        val end = newUntil.coerceAtMost(timeline.lastSecond)
        if (end - start >= MinTrimmedSeconds) onChange(start, end)
    }
    val range = timeline.range(from, until)
    val slider = remember(timeline) {
        val last = timeline.lastSecond.toFloat()
        RangeSliderState(startValue = 0f, endValue = last, trackRange = 0f..last)
    }
    // The ends are the caller's; the slider only shows them.
    slider.startValue = from.toFloat()
    slider.endValue = until.toFloat()
    RangeSlider(
        state = slider,
        onValueChange = { ends -> move(ends.start.roundToInt(), ends.endInclusive.roundToInt()) },
        // The ends start by the screen's edges, where Android would take the drag for Back and
        // close Trim. The padding leaves room for a finger that lands beside a handle.
        modifier = Modifier.systemGestureExclusion().padding(horizontal = Spacing.lg),
    )
    TrimEnd(stringResource(R.string.activity_trim_start), from, range.start, dates) { move(from + it, until) }
    TrimEnd(stringResource(R.string.activity_trim_end), until, range.end, dates) { move(from, until + it) }
}

@Composable
private fun TrimEnd(
    label: String,
    second: Int,
    time: Instant,
    dates: DateTimeFormatterProvider,
    onStep: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(
                text = dates.shortTime().format(time.atZone(ZoneId.systemDefault())),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OpenVitalsIconButton(onClick = { onStep(-StepSeconds) }) {
            Icon(Icons.Outlined.Remove, stringResource(R.string.activity_trim_earlier, label, StepSeconds))
        }
        // Moving time, as the session charts' axes read.
        Text(
            text = formatElapsedChartLabel(Duration.ofSeconds(second.toLong())),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = Spacing.xs),
        )
        OpenVitalsIconButton(onClick = { onStep(StepSeconds) }) {
            Icon(Icons.Outlined.Add, stringResource(R.string.activity_trim_later, label, StepSeconds))
        }
    }
}

@Composable
private fun TrimActions(enabled: Boolean, onSave: () -> Unit, onShare: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        OpenVitalsOutlinedButton(onClick = onSave, enabled = enabled, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.action_save))
        }
        OpenVitalsOutlinedButton(onClick = onShare, enabled = enabled, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.report_share_action))
        }
    }
}

/** What is left, by the metrics card's rule: a figure with a value, or one whose absence matters for the sport. */
@Composable
private fun trimmedFigures(workout: ExerciseData, units: UnitFormatter): List<Pair<String, String>> {
    val notAvailable = stringResource(R.string.not_available)
    val cells = mutableListOf<Pair<String, String>>()
    fun add(label: String, value: String?, metric: ActivityDetailMetric) {
        if (showsMetricRow(hasValue = value != null, metric = metric, exerciseType = workout.exerciseType)) {
            cells += label to (value ?: notAvailable)
        }
    }
    // To the second, unlike the metrics card: that is what the ends move by.
    fun time(millis: Long) = formatElapsedChartLabel(Duration.ofMillis(millis))
    add(stringResource(R.string.detail_duration), time(workout.durationMs), ActivityDetailMetric.DURATION)
    if (workout.pausedDurationMs() > 0L) {
        add(stringResource(R.string.detail_moving_time), time(workout.movingDurationMs()), ActivityDetailMetric.MOVING_TIME)
    }
    add(
        stringResource(R.string.metric_distance),
        workout.totalDistanceMeters?.let { units.distance(it).text },
        ActivityDetailMetric.DISTANCE,
    )
    add(
        stringResource(if (workout.readByPace()) R.string.metric_average_pace else R.string.metric_average_speed),
        workout.averagePaceOrSpeed(units)?.text,
        if (workout.readByPace()) ActivityDetailMetric.AVERAGE_PACE else ActivityDetailMetric.AVERAGE_SPEED,
    )
    workout.averageHeartRateBpm?.let {
        add(stringResource(R.string.metric_average_heart_rate), units.heartRate(it).text, ActivityDetailMetric.AVERAGE_HEART_RATE)
    }
    workout.elevationGainedMeters?.let {
        add(stringResource(R.string.metric_elevation_gained), units.elevation(it).text, ActivityDetailMetric.ELEVATION_GAINED)
    }
    return cells
}

private suspend fun Context.saveTrimmedWorkout(
    trimmed: TrimmedWorkout,
    format: WorkoutFileFormat,
    destination: Uri,
): Result<Unit> = offMainIo {
    // "wt" empties the file first. A trimmed route saved over the full one is shorter, and "w"
    // may leave the end that was cut off after it.
    contentResolver.openOutputStream(destination, "wt")?.use { output -> trimmed.write(format, output) }
        ?: error("Unable to open export destination.")
}

private suspend fun Context.shareTrimmedWorkout(trimmed: TrimmedWorkout, format: WorkoutFileFormat): Result<Unit> =
    offMainIo {
        File(cacheDir, WorkoutExportCacheDirectory)
            .stageExport(trimmed.fileName(format)) { output -> trimmed.write(format, output) }
    }.mapCatching { file -> openWorkoutShareSheet(file, format.mimeType) }

/** How far one press moves an end. */
private const val StepSeconds = 5

/** How long the ends rest before the preview follows them. */
private const val PreviewSettleMillis = 80L

/** The most of a tall screen the controls take from the map. */
private const val ControlsHeightShare = 0.6f
