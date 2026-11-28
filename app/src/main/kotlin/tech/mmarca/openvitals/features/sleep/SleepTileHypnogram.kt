package tech.mmarca.openvitals.features.sleep

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.model.SleepStage
import tech.mmarca.openvitals.ui.components.ChartReveal
import tech.mmarca.openvitals.ui.components.chartSemantics

private val HypnogramLaneGap = 2.dp
private val HypnogramCorner = 2.dp
private const val HypnogramMinBlockPx = 1.5f

private data class HypnogramBlock(
    val startFraction: Float,
    val widthFraction: Float,
    val lane: Int,
    val color: Color,
)

/**
 * A night's stages as blocks on lanes, awake on top and deep at the bottom:
 * the lane chart of the sleep screen without its labels, scrubbing or zoom,
 * small enough for a dashboard tile.
 */
@Composable
internal fun SleepTileHypnogram(
    stages: List<SleepStage>,
    start: Instant,
    end: Instant,
    description: String,
    modifier: Modifier = Modifier,
) {
    // One pass over the stages per night, not per frame.
    val lanes = remember(stages) { sleepStageLanes(stages) }
    val blocks = remember(stages, start, end, lanes) {
        val totalMs = Duration.between(start, end).toMillis().coerceAtLeast(1L).toFloat()
        stages.mapNotNull { stage ->
            val from = stage.startTime.coerceAtLeast(start)
            val to = stage.endTime.coerceAtMost(end)
            val durationMs = Duration.between(from, to).toMillis()
            if (durationMs <= 0L) return@mapNotNull null
            HypnogramBlock(
                startFraction = Duration.between(start, from).toMillis() / totalMs,
                widthFraction = durationMs / totalMs,
                lane = stageLaneIndex(stage.stageType, lanes),
                color = stageColor(stage.stageType),
            )
        }
    }
    ChartReveal { progress ->
        Spacer(
            modifier = modifier
                .chartSemantics(description)
                .drawBehind {
                    val gap = HypnogramLaneGap.toPx()
                    val laneHeight = ((size.height - gap * (lanes.size - 1)) / lanes.size).coerceAtLeast(1f)
                    val corner = CornerRadius(HypnogramCorner.toPx())
                    val revealed = size.width * progress
                    blocks.forEach { block ->
                        val left = block.startFraction * size.width
                        if (left > revealed) return@forEach
                        drawRoundRect(
                            color = block.color,
                            topLeft = Offset(left, block.lane * (laneHeight + gap)),
                            size = Size(
                                width = (block.widthFraction * size.width)
                                    .coerceAtLeast(HypnogramMinBlockPx)
                                    .coerceAtMost(revealed - left),
                                height = laneHeight,
                            ),
                            cornerRadius = corner,
                        )
                    }
                },
        )
    }
}
