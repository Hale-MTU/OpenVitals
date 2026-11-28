package tech.mmarca.openvitals.features.dashboard

import java.time.Instant
import java.time.LocalDate
import tech.mmarca.healthcalculations.model.SleepStage
import tech.mmarca.openvitals.core.presentation.DisplayValue
import tech.mmarca.openvitals.domain.model.DashboardTileDetail
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.ui.components.MetricLinePlotPoint

/** A two-column tile has room for a chart beside its figure. */
internal fun DashboardWidgetSize.drawsChart(): Boolean = columnSpan > 1

/** The series this tile's chart is drawn from, when it is one that has to be read for it. */
internal fun DashboardWidgetId.tileDetailOrNull(): DashboardTileDetail? = when (this) {
    DashboardWidgetId.STEPS -> DashboardTileDetail.STEPS_INTRADAY
    DashboardWidgetId.HYDRATION -> DashboardTileDetail.HYDRATION_WEEK
    // Sleep draws from the night the tile already loads.
    else -> null
}

/**
 * The series worth reading: one per tile drawn with its chart, plus the tile
 * the size sheet is showing, whose chart sizes are previews of the real thing.
 */
internal fun dashboardTileDetailsFor(
    widgetIds: Collection<DashboardWidgetId>,
    sizes: Map<DashboardWidgetId, DashboardWidgetSize>,
    previewing: DashboardWidgetId? = null,
): Set<DashboardTileDetail> =
    widgetIds
        .filter { id -> sizes.sizeOf(id).drawsChart() || id == previewing }
        .mapNotNullTo(mutableSetOf()) { it.tileDetailOrNull() }

/**
 * What a chart tile draws beside its figure. Built by the mapper, off the
 * main thread; the tile only draws it. Null on a tile's model means there is
 * nothing to chart, and the tile draws its plain look at that size.
 */
sealed interface DashboardTileDetailDisplay {

    /** The day's running step total against the goal. */
    data class Steps(
        val points: List<MetricLinePlotPoint>,
        val goal: Double,
        /** The top of the plot: the goal or the day's total, whichever is higher. */
        val maxValue: Double,
        val percent: Int,
        /** Steps left to the goal; null once it is reached. */
        val remaining: DisplayValue?,
        val distance: DisplayValue?,
        val activeCalories: DisplayValue?,
    ) : DashboardTileDetailDisplay

    /** Seven days ending on the day shown. */
    data class Hydration(
        val days: List<Day>,
        /** How far up the plot the goal sits; null without a goal. */
        val goalFraction: Float?,
        val percent: Int,
        /** What is left to drink today; null once the goal is reached. */
        val remaining: DisplayValue?,
    ) : DashboardTileDetailDisplay {
        data class Day(
            val date: LocalDate,
            /** The bar's height as a share of the plot. */
            val fraction: Float,
            val reachedGoal: Boolean,
        )
    }

    /** The night's stages on a clock. */
    data class Sleep(
        val stages: List<SleepStage>,
        val start: Instant,
        val end: Instant,
        val startLabel: String,
        val endLabel: String,
        /** Time per stage, longest first. */
        val totals: List<StageTotal>,
    ) : DashboardTileDetailDisplay {
        data class StageTotal(val stageType: Int, val duration: String)
    }
}
