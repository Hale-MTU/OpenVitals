package tech.mmarca.openvitals.features.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.UnitFormatter
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.features.sleep.SleepTileHypnogram
import tech.mmarca.openvitals.features.sleep.sleepStageLabel
import tech.mmarca.openvitals.features.sleep.stageColor

/**
 * Gives the tiles that have a chart their two-column look. At the one-column
 * sizes, and while a tile has nothing to chart (still loading, no data, a
 * read Health Connect refused), the spec draws what it drew before.
 */
@Composable
internal fun List<DashboardWidgetSpec>.withChartTiles(
    display: DashboardDisplayState,
    unitFormatter: UnitFormatter,
    isEditingDashboard: Boolean,
    onOpenMetric: (DashboardWidgetId) -> Unit,
): List<DashboardWidgetSpec> = map { spec ->
    val model = display.widgets[spec.id]
    val detail = model?.detail?.takeUnless { model.isLoading } ?: return@map spec
    // Taps are for moving a tile while editing, as on every other tile.
    val onClick = if (isEditingDashboard) null else ({ onOpenMetric(spec.id) })
    spec.copy(
        content = { modifier, size ->
            if (size.drawsChart()) {
                DashboardChartTileFor(spec.title, model, detail, unitFormatter, size, modifier, onClick)
            } else {
                spec.content(modifier, size)
            }
        },
    )
}

@Composable
private fun DashboardChartTileFor(
    title: String,
    model: DashboardWidgetDisplayModel,
    detail: DashboardTileDetailDisplay,
    unitFormatter: UnitFormatter,
    size: DashboardWidgetSize,
    modifier: Modifier,
    onClick: (() -> Unit)?,
) {
    val meta = dashboardWidgetMeta(model.id)
    val goalLabel = model.progress?.toWidgetProgress()?.label
    when (detail) {
        is DashboardTileDetailDisplay.Steps -> DashboardChartTile(
            title = title,
            value = model.value?.value.orEmpty(),
            icon = meta.icon,
            accentColor = meta.accentColor,
            lines = listOfNotNull(
                goalLabel?.let { DashboardChartTileLine(it, trailing = percentText(detail.percent)) },
                DashboardChartTileLine(remainingText(detail.remaining?.let(::dashboardDisplayValue))),
                detail.distance?.let {
                    DashboardChartTileLine(stringResource(R.string.metric_distance), trailing = dashboardDisplayValue(it))
                },
                detail.activeCalories?.let {
                    DashboardChartTileLine(
                        text = stringResource(R.string.metric_active_calories),
                        trailing = dashboardDisplayValue(it),
                    )
                },
            ),
            size = size,
            modifier = modifier,
            onClick = onClick,
            axis = { DashboardTileSpanAxis(start = DayStartLabel, end = DayEndLabel) },
        ) { chartModifier -> DashboardStepsTileChart(detail, meta.accentColor, chartModifier) }

        is DashboardTileDetailDisplay.Hydration -> DashboardChartTile(
            title = title,
            value = model.value?.let(::dashboardDisplayValue).orEmpty(),
            icon = meta.icon,
            accentColor = meta.accentColor,
            lines = listOfNotNull(
                goalLabel?.let { DashboardChartTileLine(it, trailing = percentText(detail.percent)) },
                DashboardChartTileLine(remainingText(detail.remaining?.let(::dashboardDisplayValue))),
            ),
            size = size,
            modifier = modifier,
            onClick = onClick,
            axis = { DashboardHydrationTileAxis(detail) },
        ) { chartModifier -> DashboardHydrationTileChart(detail, meta.accentColor, chartModifier) }

        is DashboardTileDetailDisplay.Sleep -> DashboardChartTile(
            title = title,
            value = model.value?.value.orEmpty(),
            icon = meta.icon,
            accentColor = meta.accentColor,
            lines = listOfNotNull(
                model.sleepScore?.let { DashboardChartTileLine(it.toSubtitle(unitFormatter)) },
                DashboardChartTileLine(
                    stringResource(R.string.dashboard_time_range, detail.startLabel, detail.endLabel),
                ),
            ) + detail.totals.map { total ->
                DashboardChartTileLine(
                    text = sleepStageLabel(total.stageType),
                    trailing = total.duration,
                    dotColor = stageColor(total.stageType),
                )
            },
            size = size,
            modifier = modifier,
            onClick = onClick,
            // The times are a line of their own beside the chart; under it they would say it twice.
            axis = null,
        ) { chartModifier ->
            SleepTileHypnogram(
                stages = detail.stages,
                start = detail.start,
                end = detail.end,
                description = stringResource(R.string.cd_dashboard_sleep_stages_chart),
                modifier = chartModifier,
            )
        }
    }
}

/** The two ends of a day's axis. Digits only, the same in every language the app ships. */
private const val DayStartLabel = "00:00"
private const val DayEndLabel = "24:00"

@Composable
private fun percentText(percent: Int): String =
    stringResource(R.string.dashboard_cardio_load_percent_only, percent)

/** What is left to the goal, or that there is nothing left. */
@Composable
private fun remainingText(remaining: String?): String =
    if (remaining != null) {
        stringResource(R.string.dashboard_to_goal, remaining)
    } else {
        stringResource(R.string.dashboard_goal_reached)
    }
