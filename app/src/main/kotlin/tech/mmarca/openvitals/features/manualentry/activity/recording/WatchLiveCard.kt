package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.openwatch.WatchLiveState
import tech.mmarca.openvitals.ui.theme.ActiveCaloriesColor
import tech.mmarca.openvitals.ui.theme.DistanceColor
import tech.mmarca.openvitals.ui.theme.Emphasis
import tech.mmarca.openvitals.ui.theme.FloorsColor
import tech.mmarca.openvitals.ui.theme.StepsColor
import tech.mmarca.openvitals.ui.theme.VitalsColor

private val LiveGap = 12.dp
private val LiveSmallGap = 8.dp
private val LiveDot = 10.dp
private val LiveChipV = 6.dp

/** The minimum height of a button of the card: a touch target. */
internal val WatchTouchTarget = 48.dp

/**
 * The colour of a heart-rate zone, 1 (easy) to 5 (maximal): audited accents of the theme, cool to hot. A
 * zone is never told by colour alone: its number is written next to it.
 */
internal fun watchZoneColor(zone: Int): Color = when (zone) {
    1 -> DistanceColor
    2 -> StepsColor
    3 -> FloorsColor
    4 -> ActiveCaloriesColor
    else -> VitalsColor
}

/**
 * The live figures of the workout the watch records: heart rate with its zone, then time, distance, speed
 * and altitude as the watch sends them, and the plan's step. What the watch does not send is not shown.
 */
@Composable
internal fun WatchLiveCard(live: WatchLiveState, unitFormatter: UnitFormatter, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LiveGap)) {
        if (!live.hasFigures) {
            WaitingForWatch()
            return@Column
        }
        HeartRateFigure(live, unitFormatter)
        val figures = liveFigures(live, unitFormatter)
        figures.chunked(2).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LiveGap)) {
                row.forEach { figure -> LiveFigure(figure, Modifier.weight(1f)) }
                if (row.size == 1) Box(Modifier.weight(1f))
            }
        }
        live.stepNumber?.let { step ->
            val left = live.stepRemainingSeconds?.let { stringResource(R.string.watch_live_step_left, clock(it)) }
            Text(
                text = listOfNotNull(stringResource(R.string.watch_live_step, step), left).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

@Composable
private fun WaitingForWatch() {
    val waiting = stringResource(R.string.watch_live_waiting)
    Column(
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = waiting },
        verticalArrangement = Arrangement.spacedBy(LiveSmallGap),
    ) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clearAndSetSemantics { })
        Text(text = waiting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HeartRateFigure(live: WatchLiveState, unitFormatter: UnitFormatter) {
    val bpm = live.heartRateBpm
    if (bpm == null) {
        Text(
            text = stringResource(R.string.watch_live_no_heart_rate),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val description = live.zone?.let { stringResource(R.string.watch_live_heart_rate_zone_cd, unitFormatter.heartRate(bpm.toLong()).text, it) }
        ?: stringResource(R.string.watch_live_heart_rate_cd, unitFormatter.heartRate(bpm.toLong()).text)
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).clearAndSetSemantics { }) {
            Text(
                text = stringResource(R.string.watch_live_heart_rate),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "$bpm ${unitFormatter.heartRateUnit()}",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        live.zone?.let { zone ->
            Row(
                modifier = Modifier
                    .padding(start = LiveGap)
                    .clip(CircleShape)
                    .background(watchZoneColor(zone).copy(alpha = Emphasis.wash))
                    .padding(horizontal = LiveGap, vertical = LiveChipV)
                    .clearAndSetSemantics { },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LiveSmallGap),
            ) {
                Box(Modifier.size(LiveDot).clip(CircleShape).background(watchZoneColor(zone)))
                Text(text = stringResource(R.string.watch_live_zone, zone), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

private data class Figure(val label: Int, val value: String)

private fun liveFigures(live: WatchLiveState, unitFormatter: UnitFormatter): List<Figure> = buildList {
    live.elapsedSeconds?.let { add(Figure(R.string.watch_live_time, clock(it))) }
    live.distanceMeters?.let { add(Figure(R.string.watch_live_distance, unitFormatter.distance(it.toDouble()).text)) }
    live.speedMetersPerSecond?.let { add(Figure(R.string.watch_live_speed, unitFormatter.speed(it).text)) }
    live.altitudeMeters?.let { add(Figure(R.string.watch_live_altitude, unitFormatter.elevation(it.toDouble()).text)) }
    live.lapCount?.takeIf { it > 0 }?.let { add(Figure(R.string.watch_live_laps, unitFormatter.count(it))) }
}

@Composable
private fun LiveFigure(figure: Figure, modifier: Modifier = Modifier) {
    Column(modifier = modifier.semantics(mergeDescendants = true) { }) {
        Text(
            text = stringResource(figure.label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = figure.value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
}

internal fun clock(seconds: Int): String {
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = seconds % 60
    return if (hours > 0) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, rest)
    } else {
        String.format(Locale.getDefault(), "%d:%02d", minutes, rest)
    }
}
