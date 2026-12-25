package tech.mmarca.openvitals.features.dashboard

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.model.DashboardData
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.testing.dashboardFixtureData
import tech.mmarca.openvitals.testing.dashboardFlowWidgetIds
import tech.mmarca.openvitals.testing.string
import tech.mmarca.openvitals.testing.testUnitFormatter
import tech.mmarca.openvitals.ui.theme.LocalReducedMotion
import tech.mmarca.openvitals.ui.theme.OpenVitalsTheme

/**
 * Kotlin's dashboard has no permission prompt in its body and no sensor-status row,
 * so those cases are true by construction and pinned as such.
 */
class DashboardContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rendersTheSummaryDashboardOnceLoaded() {
        setDashboard()

        composeRule.onAllNodesWithText("Steps").onFirst().assertIsDisplayed()
    }

    @Test
    fun missingPermissionsProduceNoPromptJustTheDashboard() {
        // An access problem goes to the shell's gate, not a prompt among the tiles.
        setDashboard()

        composeRule.onAllNodesWithText("Steps").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("Grant permission").assertDoesNotExist()
    }

    @Test
    fun editModeEntersAndExitsWithoutLosingTheGrid() {
        var editToggles = 0
        var editing = false
        composeRule.setContent {
            OpenVitalsTheme {
                val data = dashboardFixtureData()
                DashboardContent(
                    data = data,
                    display = DashboardPresentationMapper.build(
                        data = data,
                        dailyGoals = DashboardDailyGoals(),
                        unitFormatter = testUnitFormatter(),
                        dateTimeFormatterProvider = DateTimeFormatterProvider(),
                    ),
                    unitFormatter = testUnitFormatter(),
                    dateTimeFormatterProvider = DateTimeFormatterProvider(),
                    canGoForward = false,
                    isRefreshing = false,
                    dashboardWidgets = dashboardFlowWidgetIds,
                    isEditingDashboard = editing,
                    onPreviousDay = {},
                    onNextDay = {},
                    onOpenCalendar = {},
                    onMoveWidgetToTarget = { _, _ -> },
                    onRemoveWidget = {},
                    onAddWidget = {},
                    onOpenMetric = {},
                    onOpenActivities = {},
                    onOpenActivity = {},
                    onEditActivity = {},
                    onDeleteActivity = {},
                    onOpenLog = {},
                    onStartActivity = {},
                    onToggleDashboardEdit = { editToggles++ },
                )
            }
        }

        composeRule.onNodeWithContentDescription("Edit summary").performClick()
        composeRule.runOnIdle { editing = true }
        composeRule.waitForIdle()

        assertEquals(1, editToggles)
        // The grid survives the mode change.
        composeRule.onAllNodesWithText("Steps").onFirst().assertIsDisplayed()
    }

    @Test
    fun aTileOpensItsMetric() {
        var opened: DashboardWidgetId? = null
        setDashboard(onOpenMetric = { opened = it })

        composeRule.onAllNodesWithText("Steps").onFirst().performClick()
        composeRule.waitForIdle()

        assertEquals(DashboardWidgetId.STEPS, opened)
    }

    @Test
    fun aWideTileSpansBothColumnsAndASmallOneFillsTheGapAboveIt() {
        // The saved order puts the wide tile second; the grid must draw the packer's cells:
        // DISTANCE and HYDRATION share the first row, SLEEP takes the whole second one.
        setDashboard(
            isEditing = true,
            widgets = listOf(
                DashboardWidgetId.STEPS,
                DashboardWidgetId.WEEKLY_CARDIO_LOAD,
                DashboardWidgetId.DISTANCE,
                DashboardWidgetId.SLEEP,
                DashboardWidgetId.HYDRATION,
            ),
            sizes = mapOf(DashboardWidgetId.SLEEP to DashboardWidgetSize.WIDE),
        )

        val distance = tileBounds(R.string.metric_distance)
        val hydration = tileBounds(R.string.metric_hydration)
        val sleep = tileBounds(R.string.metric_sleep)

        assertEquals(distance.top, hydration.top)
        assertTrue(hydration.left > distance.right)
        assertTrue(sleep.top > distance.bottom)
        assertEquals(distance.left, sleep.left)
        assertEquals(hydration.right, sleep.right)
    }

    @Test
    fun aLargeTileTakesTheTopBlockAndTheRingsMoveToThePages() {
        setDashboard(
            isEditing = true,
            widgets = listOf(
                DashboardWidgetId.SLEEP,
                DashboardWidgetId.STEPS,
                DashboardWidgetId.WEEKLY_CARDIO_LOAD,
            ),
            sizes = mapOf(DashboardWidgetId.SLEEP to DashboardWidgetSize.LARGE),
        )

        val sleep = tileBounds(R.string.metric_sleep)
        val steps = tileBounds(R.string.metric_steps)
        val cardio = tileBounds(R.string.metric_weekly_cardio_load)

        // Both rings sit side by side under the large tile, each half its width.
        assertTrue(steps.top > sleep.bottom)
        assertEquals(steps.top, cardio.top)
        assertEquals(sleep.left, steps.left)
        assertEquals(sleep.right, cardio.right)
    }

    @Test
    fun theSizeSheetOffersATilesSizesAndReportsTheChoice() {
        var resized: Pair<DashboardWidgetId, DashboardWidgetSize>? = null
        setDashboard(isEditing = true, onResizeWidget = { id, size -> resized = id to size })

        openSizeSheet(R.string.metric_hydration)

        composeRule.onNodeWithText(string(R.string.dashboard_widget_size_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.dashboard_widget_size_small)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.dashboard_widget_size_wide)).performClick()
        composeRule.waitForIdle()

        assertEquals(DashboardWidgetId.HYDRATION to DashboardWidgetSize.WIDE, resized)
        composeRule.onNodeWithText(string(R.string.dashboard_widget_size_title)).assertDoesNotExist()
    }

    @Test
    fun theCardioRingOffersOnlyItsTwoSizes() {
        setDashboard(isEditing = true)

        openSizeSheet(R.string.metric_weekly_cardio_load)

        composeRule.onNodeWithText(string(R.string.dashboard_widget_size_tall)).assertIsSelected()
        composeRule.onNodeWithText(string(R.string.dashboard_widget_size_large)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.dashboard_widget_size_small)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.dashboard_widget_size_wide)).assertDoesNotExist()
    }

    @Test
    fun aWideTileDrawsItsChartOnceItHasTheSeries() {
        val day = dashboardFixtureData()
        val noon = day.date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()
        setDashboard(
            sizes = mapOf(DashboardWidgetId.STEPS to DashboardWidgetSize.WIDE),
            data = day.copy(
                stepsProgress = listOf(
                    ActivityProgressPoint(
                        time = noon,
                        totalSteps = day.steps.coerceAtLeast(1L),
                        totalDistanceMeters = null,
                        totalCaloriesBurnedKcal = null,
                    ),
                ),
            ),
        )

        composeRule.onNodeWithContentDescription(string(R.string.cd_dashboard_steps_day_chart), substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun aWideTileWithoutItsSeriesStillShowsTheFigure() {
        // Not read yet, or refused: the tile draws its plain look across both columns.
        setDashboard(sizes = mapOf(DashboardWidgetId.STEPS to DashboardWidgetSize.WIDE))

        composeRule.onAllNodesWithText(string(R.string.metric_steps)).onFirst().assertIsDisplayed()
        composeRule.onNodeWithContentDescription(string(R.string.cd_dashboard_steps_day_chart), substring = true)
            .assertDoesNotExist()
    }

    /** The tile's "change size" action: the button over it has no description to find it by. */
    private fun openSizeSheet(titleRes: Int) {
        val label = string(R.string.cd_resize_widget)
        val action = composeRule.onNodeWithContentDescription(string(titleRes))
            .fetchSemanticsNode()
            .config[SemanticsActions.CustomActions]
            .first { it.label == label }
        composeRule.runOnUiThread { action.action() }
        composeRule.waitForIdle()
    }

    /** In edit mode a tile is one node named after its metric. */
    private fun tileBounds(titleRes: Int): DpRect =
        composeRule.onNodeWithContentDescription(string(titleRes)).getUnclippedBoundsInRoot()

    private fun setDashboard(
        isEditing: Boolean = false,
        widgets: List<DashboardWidgetId> = dashboardFlowWidgetIds,
        sizes: Map<DashboardWidgetId, DashboardWidgetSize> = emptyMap(),
        onResizeWidget: (DashboardWidgetId, DashboardWidgetSize) -> Unit = { _, _ -> },
        data: DashboardData = dashboardFixtureData(),
        onOpenMetric: (DashboardWidgetId) -> Unit = {},
    ) {
        composeRule.setContent {
            OpenVitalsTheme {
                // Tiles wiggle while they are edited, and a tilted tile has other bounds than its cell.
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    val unitFormatter = testUnitFormatter()
                    val provider = DateTimeFormatterProvider()
                    DashboardContent(
                        data = data,
                        display = DashboardPresentationMapper.build(
                            data = data,
                            dailyGoals = DashboardDailyGoals(),
                            unitFormatter = unitFormatter,
                            dateTimeFormatterProvider = provider,
                        ),
                        unitFormatter = unitFormatter,
                        dateTimeFormatterProvider = provider,
                        canGoForward = false,
                        isRefreshing = false,
                        dashboardWidgets = widgets,
                        isEditingDashboard = isEditing,
                        widgetSizes = sizes,
                        onResizeWidget = onResizeWidget,
                        onPreviousDay = {},
                        onNextDay = {},
                        onOpenCalendar = {},
                        onMoveWidgetToTarget = { _, _ -> },
                        onRemoveWidget = {},
                        onAddWidget = {},
                        onOpenMetric = onOpenMetric,
                        onOpenActivities = {},
                        onOpenActivity = {},
                        onEditActivity = {},
                        onDeleteActivity = {},
                        onOpenLog = {},
                        onStartActivity = {},
                        onToggleDashboardEdit = {},
                    )
                }
            }
        }
    }
}
