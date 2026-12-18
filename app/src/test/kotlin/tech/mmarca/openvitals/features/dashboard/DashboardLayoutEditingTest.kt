package tech.mmarca.openvitals.features.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.CALORIES_OUT
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.DISTANCE
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.FLOORS
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.HYDRATION
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.SLEEP
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.STEPS
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.WEEKLY_CARDIO_LOAD
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.WORKOUT

class DashboardLayoutEditingTest {

    private val everyTile: (DashboardWidgetId) -> Boolean = { true }

    /** Both rings fill the top block; the four small tiles share the first page. */
    private val layout = DashboardLayout(
        order = listOf(STEPS, WEEKLY_CARDIO_LOAD, DISTANCE, CALORIES_OUT, SLEEP, HYDRATION),
    )

    private fun DashboardLayout.heroIds() = dashboardWidgetSections(order, sizes).heroItems

    @Test
    fun `a removed tile forgets its size`() {
        val sized = layout.copy(sizes = mapOf(SLEEP to DashboardWidgetSize.WIDE))

        val removed = sized.removed(SLEEP)

        assertEquals(layout.order - SLEEP, removed.order)
        assertEquals(emptyMap<DashboardWidgetId, DashboardWidgetSize>(), removed.sizes)
        assertEquals(DashboardWidgetSize.SMALL, removed.added(SLEEP).sizes.sizeOf(SLEEP))
    }

    @Test
    fun `adding a tile that is there changes nothing`() {
        assertSame(layout, layout.added(SLEEP))
    }

    @Test
    fun `a resize keeps the size and leaves a page tile where it was`() {
        val resized = layout.resized(SLEEP, DashboardWidgetSize.WIDE, everyTile)

        assertEquals(layout.order, resized.order)
        assertEquals(mapOf(SLEEP to DashboardWidgetSize.WIDE), resized.sizes)
    }

    @Test
    fun `a tile shrunk on a later page leaves the wide tile on the first`() {
        // FLOORS comes before SLEEP in the saved list, but large it found no room on the first page.
        val passedOver = DashboardLayout(
            order = listOf(STEPS, WEEKLY_CARDIO_LOAD, DISTANCE, CALORIES_OUT, HYDRATION, FLOORS, SLEEP),
            sizes = mapOf(
                HYDRATION to DashboardWidgetSize.WIDE,
                FLOORS to DashboardWidgetSize.LARGE,
                SLEEP to DashboardWidgetSize.WIDE,
            ),
        )

        val resized = passedOver.resized(FLOORS, DashboardWidgetSize.SMALL, everyTile)

        assertEquals(
            listOf(listOf(DISTANCE, CALORIES_OUT, HYDRATION, SLEEP), listOf(FLOORS)),
            dashboardWidgetSections(resized.order, resized.sizes).pageItems,
        )
    }

    @Test
    fun `a resize back to the default drops the saved size`() {
        val wide = layout.resized(SLEEP, DashboardWidgetSize.WIDE, everyTile)

        assertEquals(layout, wide.resized(SLEEP, DashboardWidgetSize.SMALL, everyTile))
    }

    @Test
    fun `a size the tile has, a size it does not allow and a tile not placed all change nothing`() {
        assertSame(layout, layout.resized(STEPS, DashboardWidgetSize.TALL, everyTile))
        assertSame(layout, layout.resized(WEEKLY_CARDIO_LOAD, DashboardWidgetSize.SMALL, everyTile))
        assertSame(layout, layout.resized(FLOORS, DashboardWidgetSize.WIDE, everyTile))
    }

    @Test
    fun `a tile made large in the top block takes it over`() {
        val resized = layout.resized(WEEKLY_CARDIO_LOAD, DashboardWidgetSize.LARGE, everyTile)

        // Left second, the steps ring would have kept the block and pushed the resized tile out.
        assertEquals(WEEKLY_CARDIO_LOAD, resized.order.first())
        assertEquals(listOf(WEEKLY_CARDIO_LOAD), resized.heroIds())
        assertEquals(layout.order.toSet(), resized.order.toSet())
    }

    @Test
    fun `a tile made wide in the top block stays and small tiles take the row under it`() {
        val resized = layout.resized(STEPS, DashboardWidgetSize.WIDE, everyTile)

        assertEquals(listOf(STEPS, DISTANCE, CALORIES_OUT), resized.heroIds())
    }

    @Test
    fun `a move within a section closes the others up around the tile`() {
        val moved = layout.movedToTarget(HYDRATION, DISTANCE, everyTile)

        assertEquals(listOf(STEPS, WEEKLY_CARDIO_LOAD, HYDRATION, DISTANCE, CALORIES_OUT, SLEEP), moved.order)
    }

    @Test
    fun `a move across the two sections trades the pair`() {
        val moved = layout.movedToTarget(SLEEP, WEEKLY_CARDIO_LOAD, everyTile)

        assertEquals(listOf(STEPS, SLEEP, DISTANCE, CALORIES_OUT, WEEKLY_CARDIO_LOAD, HYDRATION), moved.order)
    }

    @Test
    fun `a tile dropped into the top block stays there when it is the bigger one`() {
        val large = layout.copy(sizes = mapOf(SLEEP to DashboardWidgetSize.LARGE))

        val moved = large.movedToTarget(SLEEP, WEEKLY_CARDIO_LOAD, everyTile)

        assertEquals(listOf(SLEEP), moved.heroIds())
        assertEquals(SLEEP, moved.order.first())
    }

    @Test
    fun `a ring dropped past the small tiles beside it takes the other column`() {
        val ringAndTwo = DashboardLayout(order = listOf(STEPS, DISTANCE, CALORIES_OUT, SLEEP))

        // Last of the three it has no room left in the block; one slot earlier it does.
        val moved = ringAndTwo.movedToTarget(STEPS, CALORIES_OUT, everyTile)

        assertEquals(listOf(DISTANCE, STEPS, CALORIES_OUT, SLEEP), moved.order)
        assertEquals(listOf(DISTANCE, STEPS, CALORIES_OUT), moved.heroIds())
    }

    @Test
    fun `a move the grid would draw the same way is not a move`() {
        // The page reads DISTANCE, SLEEP, then the wide CALORIES_OUT: SLEEP fills the gap beside DISTANCE.
        val wide = DashboardLayout(
            order = listOf(STEPS, WEEKLY_CARDIO_LOAD, DISTANCE, CALORIES_OUT, SLEEP),
            sizes = mapOf(CALORIES_OUT to DashboardWidgetSize.WIDE),
        )

        // Dropped on the wide tile, it would be drawn back in the same gap.
        assertSame(wide, wide.movedToTarget(SLEEP, CALORIES_OUT, everyTile))
    }

    @Test
    fun `a move lands where the screen shows the target, not where the saved list has it`() {
        val wide = DashboardLayout(
            order = listOf(STEPS, WEEKLY_CARDIO_LOAD, DISTANCE, CALORIES_OUT, SLEEP, HYDRATION),
            sizes = mapOf(CALORIES_OUT to DashboardWidgetSize.WIDE),
        )

        // On screen: DISTANCE, SLEEP / CALORIES_OUT (wide) / HYDRATION. In the saved list SLEEP comes
        // after the wide tile; HYDRATION still goes where SLEEP is drawn, and SLEEP starts the next row.
        val moved = wide.movedToTarget(HYDRATION, SLEEP, everyTile)

        assertEquals(
            listOf(DISTANCE, HYDRATION, SLEEP, CALORIES_OUT),
            dashboardWidgetSections(moved.order, moved.sizes).pageItems.single(),
        )
    }

    @Test
    fun `a tile the grid leaves out keeps its slot through a move`() {
        val withWorkout = DashboardLayout(order = listOf(STEPS, WORKOUT, WEEKLY_CARDIO_LOAD, DISTANCE, SLEEP))

        val moved = withWorkout.movedToTarget(SLEEP, DISTANCE) { it != WORKOUT }

        assertEquals(listOf(STEPS, WORKOUT, WEEKLY_CARDIO_LOAD, SLEEP, DISTANCE), moved.order)
    }

    @Test
    fun `a tile not on screen can be neither moved nor moved onto`() {
        assertSame(layout, layout.movedToTarget(FLOORS, SLEEP, everyTile))
        assertSame(layout, layout.movedToTarget(SLEEP, FLOORS, everyTile))
        assertSame(layout, layout.movedToTarget(SLEEP, SLEEP, everyTile))
    }
}
