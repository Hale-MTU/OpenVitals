package tech.mmarca.openvitals.features.activity

import tech.mmarca.openvitals.ui.theme.Spacing
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import tech.mmarca.healthcalculations.insights.ActivitySplit
import tech.mmarca.healthcalculations.insights.ActivitySplits
import tech.mmarca.healthcalculations.insights.SplitSource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.MinusSign
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.preferences.UnitQuantity
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.ui.components.OpenVitalsCard
import tech.mmarca.openvitals.ui.theme.WorkoutColor
import tech.mmarca.openvitals.ui.theme.accentTextColor

/**
 * The splits card: one row per split with a pace bar. The header states
 * the provenance, and the estimated case says its even pace is an artefact.
 */
@Composable
internal fun ActivitySplitsCard(
    splits: ActivitySplits,
    splitDistanceMeters: Double,
    slowestPaceSeconds: Double?,
    fastestPaceSeconds: Double?,
    unitFormatter: UnitFormatter,
    modifier: Modifier = Modifier,
) {
    val rows = splits.splits
    if (rows.isEmpty()) return

    val unitMeters = when (unitFormatter.unitSystem(UnitQuantity.DISTANCE)) {
        UnitSystem.METRIC -> 1000.0
        UnitSystem.IMPERIAL -> 1609.344
    }

    val title: String
    val subtitle: String?
    when (splits.source) {
        SplitSource.DEVICE_LAPS -> {
            title = stringResource(R.string.activity_splits_laps_title)
            subtitle = stringResource(R.string.activity_splits_laps_body)
        }
        SplitSource.ROUTE, SplitSource.SPEED_SAMPLES -> {
            title = stringResource(
                R.string.activity_splits_derived_title,
                splitDistanceLabel(unitFormatter, splitDistanceMeters),
            )
            subtitle = null
        }
        SplitSource.ESTIMATED -> {
            title = stringResource(R.string.activity_splits_estimated_title)
            subtitle = stringResource(R.string.activity_splits_estimated_body)
        }
    }

    OpenVitalsCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Timeline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            rows.forEach { split ->
                SplitRow(
                    split = split,
                    unitFormatter = unitFormatter,
                    unitMeters = unitMeters,
                    slowestPaceSeconds = slowestPaceSeconds,
                    fastestPaceSeconds = fastestPaceSeconds,
                    // The estimated source gives every split the same pace; no bar.
                    showBar = splits.source != SplitSource.ESTIMATED,
                )
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun SplitRow(
    split: ActivitySplit,
    unitFormatter: UnitFormatter,
    unitMeters: Double,
    slowestPaceSeconds: Double?,
    fastestPaceSeconds: Double?,
    showBar: Boolean,
) {
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val pace = unitFormatter.averagePace(split.distanceMeters, split.elapsedMs)
    val delta = split.paceDeltaSecondsPerUnit(unitMeters)
    val paceKm = split.paceSecondsPerUnit(1000.0)
    val isFastest = showBar && paceKm != null && fastestPaceSeconds != null &&
        slowestPaceSeconds != null && slowestPaceSeconds > fastestPaceSeconds &&
        paceKm <= fastestPaceSeconds + 0.5
    val shownDelta = delta?.takeIf { it.roundToInt() != 0 }
    val deltaText = shownDelta?.let { if (it < 0) "$MinusSign${formatSplitDeltaSeconds(abs(it))}" else "+${formatSplitDeltaSeconds(it)}" }
    // The sign and the colour say it on screen; a screen reader says it in words.
    val deltaSpoken = shownDelta?.let {
        stringResource(
            if (it < 0) R.string.activity_splits_faster else R.string.activity_splits_slower,
            formatSplitDeltaSeconds(abs(it)),
        )
    }
    val deltaColor = if (delta != null && delta < 0) accentTextColor(WorkoutColor) else mutedColor

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = split.index.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = mutedColor,
            modifier = Modifier.width(Spacing.xxl),
        )
        Column(modifier = Modifier.width(Dp112)) {
            Text(
                text = pace?.text ?: "--",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isFastest) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isFastest) accentTextColor(WorkoutColor) else MaterialTheme.colorScheme.onSurface,
            )
            val distance = unitFormatter.distance(split.distanceMeters).text
            Text(
                text = if (split.isPartial) "$distance (${stringResource(R.string.activity_splits_partial)})" else distance,
                style = MaterialTheme.typography.labelSmall,
                color = mutedColor,
            )
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm)) {
            if (showBar) {
                PaceBar(
                    paceSeconds = paceKm,
                    slowestPaceSeconds = slowestPaceSeconds,
                    fastestPaceSeconds = fastestPaceSeconds,
                    highlight = isFastest || (delta != null && delta < 0),
                )
            }
            val extra = splitDetailLine(split, unitFormatter)
            if (extra.isNotEmpty()) {
                Text(text = extra, style = MaterialTheme.typography.labelSmall, color = mutedColor)
            }
        }
        Text(
            text = deltaText ?: "",
            style = MaterialTheme.typography.labelLarge,
            color = deltaColor,
            textAlign = TextAlign.End,
            modifier = Modifier
                .width(Dp44)
                .semantics { deltaSpoken?.let { contentDescription = it } },
        )
    }
}

/** The split's moving time, avg HR, elevation. A missing datum is dropped, not shown as zero. */
private fun splitDetailLine(
    split: ActivitySplit,
    unitFormatter: UnitFormatter,
): String {
    // A lap's time is its main figure where its length went unrecorded (an interval rep).
    val parts = mutableListOf(DateUtils.formatElapsedTime(split.elapsedMs / 1000))
    split.averageHeartRateBpm?.let { bpm ->
        parts.add(unitFormatter.heartRate(bpm.roundToLong()).text)
    }
    val gain = split.elevationGainMeters
    val loss = split.elevationLossMeters
    if (gain != null && loss != null) {
        parts.add(
            "↑ ${unitFormatter.elevation(gain).text}  ↓ ${unitFormatter.elevation(loss).text}",
        )
    }
    return parts.joinToString("  ·  ")
}

/** `0:08` / `1:12` — the delta's magnitude as minutes:seconds. */
private fun formatSplitDeltaSeconds(seconds: Double): String {
    val total = seconds.roundToInt()
    val minutes = total / 60
    val rest = total % 60
    return "$minutes:${rest.toString().padStart(2, '0')}"
}

/**
 * A pace bar: the fastest split fills the track, so longer is faster. Not zero-based, or the few
 * percent between fastest and slowest vanish. Floor at 25% of the track.
 */
@Composable
private fun PaceBar(
    paceSeconds: Double?,
    slowestPaceSeconds: Double?,
    fastestPaceSeconds: Double?,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    if (paceSeconds == null || slowestPaceSeconds == null || fastestPaceSeconds == null) {
        Spacer(modifier = modifier.height(6.dp))
        return
    }

    val minFraction = 0.25
    val span = slowestPaceSeconds - fastestPaceSeconds
    val fraction = if (span <= 0) {
        1.0
    } else {
        minFraction + (1 - minFraction) * ((slowestPaceSeconds - paceSeconds) / span)
    }
    val color = if (highlight) {
        WorkoutColor
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(minFraction, 1.0).toFloat())
                .fillMaxHeight()
                .clip(RoundedCornerShape(3.dp))
                .background(color),
        )
    }
}

private val Dp112 = 112.dp

private val Dp44 = 44.dp
