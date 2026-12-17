package tech.mmarca.openvitals.features.activity

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.TextPaint
import android.text.TextUtils
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.launch
import tech.mmarca.healthcalculations.insights.toContinuousRouteSegments
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.routeBreakIndexes
import tech.mmarca.openvitals.core.performance.offMainIo
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.ui.components.OpenVitalsTextButton

@Composable
internal fun WorkoutPrivacyOption(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    WorkoutOutputCheck(stringResource(R.string.workout_endpoint_privacy, WorkoutEndpointPrivacyMeters), checked, onChange, enabled)
    Text(stringResource(R.string.workout_endpoint_privacy_body), style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun WorkoutOutputCheck(label: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun WorkoutShareImageDialog(
    workout: ExerciseData,
    gaps: List<RouteGap>,
    units: UnitFormatter,
    initialPrivacy: Boolean,
    routeGapsStillAvailable: suspend (ExerciseData, List<RouteGap>) -> Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showSummary by rememberSaveable { mutableStateOf(false) }
    var showRoute by rememberSaveable { mutableStateOf(false) }
    var dark by rememberSaveable { mutableStateOf(false) }
    var hideEndpoints by rememberSaveable { mutableStateOf(initialPrivacy) }
    var sharing by remember { mutableStateOf(false) }
    val privateRoute = showRoute && hideEndpoints
    val summary = showSummary && !privateRoute
    val title = if (summary) workout.title?.takeIf { it.isNotBlank() } ?: exerciseTypeLabel(workout.exerciseType)
        else stringResource(R.string.metric_workout)
    val metrics = if (summary) listOfNotNull(units.duration(workout.durationMs), workout.totalDistanceMeters?.let { units.distance(it).text })
        .joinToString("  •  ") else ""
    val preview by key(workout, gaps, title, metrics, showRoute, privateRoute, dark) {
        produceState<Result<Bitmap>?>(null) {
            value = offMainIo {
                val legs = if (!showRoute) emptyList() else {
                    val route = workout.routeForOutput(gaps, privateRoute)
                    val points = route.workout.sortedRoutePointsForExport()
                    points.toContinuousRouteSegments(route.workout.routeBreakIndexes(points, route.gaps))
                }
                renderWorkoutShareImage(title, metrics, legs, dark)
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!sharing) onDismiss() },
        title = { Text(stringResource(R.string.workout_share_image_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                preview?.getOrNull()?.let { Image(it.asImageBitmap(), listOf(title, metrics).filter(String::isNotBlank).joinToString(". "), Modifier.fillMaxWidth()) }
                if (preview?.isFailure == true) Text(stringResource(R.string.activity_route_export_failed))
                WorkoutOutputCheck(stringResource(R.string.workout_share_image_summary), summary, { showSummary = it }, !privateRoute && !sharing)
                WorkoutOutputCheck(stringResource(R.string.activity_workout_export_with_route), showRoute, { showRoute = it }, workout.route.points.isNotEmpty() && !sharing)
                if (showRoute) WorkoutPrivacyOption(hideEndpoints, { hideEndpoints = it }, !sharing)
                WorkoutOutputCheck(stringResource(R.string.settings_theme_dark), dark, { dark = it }, !sharing)
            }
        },
        confirmButton = {
            OpenVitalsTextButton(enabled = preview?.isSuccess == true && !sharing && (showRoute || summary), onClick = {
                val bitmap = preview?.getOrNull() ?: return@OpenVitalsTextButton
                val includesRoute = showRoute
                sharing = true
                scope.launch {
                    val shared = (!includesRoute || routeGapsStillAvailable(workout, gaps)) && offMainIo {
                        File(context.cacheDir, WorkoutExportCacheDirectory).stageWorkoutShare("workout.png") {
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }.mapCatching { context.shareWorkoutFile(it, "image/png", R.string.workout_share_image_title) }.isSuccess
                    sharing = false
                    if (shared) onDismiss()
                    else Toast.makeText(context, R.string.activity_workout_share_failed, Toast.LENGTH_LONG).show()
                }
            }) { Text(stringResource(R.string.workout_share_image_title)) }
        },
        dismissButton = { OpenVitalsTextButton(onClick = onDismiss, enabled = !sharing) { Text(stringResource(R.string.action_cancel)) } },
    )
}

internal fun renderWorkoutShareImage(
    title: String,
    metrics: String,
    legs: List<List<ExerciseRoutePoint>>,
    dark: Boolean,
): Bitmap {
    val bitmap = Bitmap.createBitmap(960, 720, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val foreground = if (dark) 0xfff0f7f5.toInt() else 0xff132f2b.toInt()
    canvas.drawColor(if (dark) 0xff132f2b.toInt() else 0xfff0f7f5.toInt())
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = foreground; textAlign = Paint.Align.CENTER }
    paint.textSize = 30f
    canvas.drawText("OpenVitals", 480f, 85f, paint)
    paint.textSize = 54f
    canvas.drawText(TextUtils.ellipsize(title, paint, 840f, TextUtils.TruncateAt.END).toString(), 480f, 171f, paint)
    paint.textSize = 38f
    canvas.drawText(TextUtils.ellipsize(metrics, paint, 840f, TextUtils.TruncateAt.END).toString(), 480f, 238f, paint)
    if (legs.isNotEmpty()) canvas.drawShareImageRoute(legs, foreground)
    return bitmap
}

private fun Canvas.drawShareImageRoute(legs: List<List<ExerciseRoutePoint>>, color: Int) {
    val points = legs.flatten()
    val minLon = points.minOf { it.longitude }
    val maxLon = points.maxOf { it.longitude }
    val minLat = points.minOf { it.latitude }
    val maxLat = points.maxOf { it.latitude }
    val lonScale = kotlin.math.cos(Math.toRadians((minLat + maxLat) / 2.0))
    val scale = minOf(800 / ((maxLon - minLon) * lonScale).coerceAtLeast(1e-8), 372 / (maxLat - minLat).coerceAtLeast(1e-8))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    legs.forEach { leg ->
        val path = Path()
        leg.forEachIndexed { index, point ->
            val x = 480f + ((point.longitude - (minLon + maxLon) / 2.0) * lonScale * scale).toFloat()
            val y = 470f - ((point.latitude - (minLat + maxLat) / 2.0) * scale).toFloat()
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, paint)
    }
}
