package tech.mmarca.openvitals.features.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.ACTIVE_CALORIES
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.BMI
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.CAFFEINE
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.CALORIES_OUT
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.CARBS
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.DISTANCE
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.ELEVATION
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.FAT
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.FLOORS
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.HYDRATION
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.PROTEIN
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.SLEEP
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.STEPS
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.WEEKLY_CARDIO_LOAD
import tech.mmarca.openvitals.features.dashboard.DashboardWidgetId.WEIGHT

class DashboardLandingPreviewTest {

    private val hero = listOf(STEPS, WEEKLY_CARDIO_LOAD)
    private val firstPage = listOf(DISTANCE, CALORIES_OUT, ACTIVE_CALORIES, FLOORS, ELEVATION, SLEEP)
    private val secondPage = listOf(HYDRATION, PROTEIN, CARBS, FAT, CAFFEINE, WEIGHT)
    private val thirdPage = listOf(BMI)

    /** Both rings fill the top block; the small tiles fill two pages and start a third. */
    private val visibleIds = hero + firstPage + secondPage + thirdPage
    private val noSizes = emptyMap<DashboardWidgetId, DashboardWidgetSize>()

    private fun preview(draggedId: DashboardWidgetId, targetId: DashboardWidgetId) =
        dashboardLandingPreview(draggedId, targetId, visibleIds, noSizes)

    /** The page the drop itself leaves, to hold the preview against. */
    private fun pageAfterDrop(draggedId: DashboardWidgetId, targetId: DashboardWidgetId, page: Int) =
        dashboardWidgetSections(
            DashboardLayout(visibleIds, noSizes).movedToTarget(draggedId, targetId) { true }.order,
            noSizes,
        ).pageItems[page]

    @Test
    fun `the fixture packs the way the cases assume`() {
        val sections = dashboardWidgetSections(visibleIds, noSizes)

        assertEquals(hero, sections.heroItems)
        assertEquals(listOf(firstPage, secondPage, thirdPage), sections.pageItems)
    }

    @Test
    fun `a tile dragged to a later page takes the target's slot and the tiles before it close up`() {
        val preview = preview(ACTIVE_CALORIES, FAT)

        // HYDRATION leaves for the first page; FAT and the two before it move back one slot.
        assertEquals(
            DashboardLandingPreview(
                page = 1,
                ids = listOf(PROTEIN, CARBS, FAT, ACTIVE_CALORIES, CAFFEINE, WEIGHT),
                draggedId = ACTIVE_CALORIES,
            ),
            preview,
        )
        assertEquals(secondPage.indexOf(FAT), preview?.ids?.indexOf(ACTIVE_CALORIES))
    }

    @Test
    fun `a tile dragged to an earlier page takes the target's slot and the tiles after it make room`() {
        val preview = preview(CAFFEINE, FLOORS)

        // SLEEP is pushed to the second page; FLOORS and ELEVATION move on one slot.
        assertEquals(
            DashboardLandingPreview(
                page = 0,
                ids = listOf(DISTANCE, CALORIES_OUT, ACTIVE_CALORIES, CAFFEINE, FLOORS, ELEVATION),
                draggedId = CAFFEINE,
            ),
            preview,
        )
        assertEquals(firstPage.indexOf(FLOORS), preview?.ids?.indexOf(CAFFEINE))
    }

    @Test
    fun `the preview is the page the drop leaves`() {
        assertEquals(pageAfterDrop(ACTIVE_CALORIES, FAT, page = 1), preview(ACTIVE_CALORIES, FAT)?.ids)
        assertEquals(pageAfterDrop(CAFFEINE, FLOORS, page = 0), preview(CAFFEINE, FLOORS)?.ids)
        assertEquals(pageAfterDrop(DISTANCE, BMI, page = 2), preview(DISTANCE, BMI)?.ids)
    }

    @Test
    fun `a tile the move pulls in from a neighbouring page is left to the page that still draws it`() {
        // The second page ends on a wide tile. One more small tile pushes it to the third page,
        // and WEIGHT comes back from there to fill the cell left over.
        val ids = hero + listOf(DISTANCE, CALORIES_OUT, ACTIVE_CALORIES, FLOORS, ELEVATION, HYDRATION) +
            listOf(PROTEIN, CARBS, FAT, CAFFEINE, SLEEP) + listOf(WEIGHT, BMI)
        val sizes = mapOf(SLEEP to DashboardWidgetSize.WIDE)
        val dropped = DashboardLayout(ids, sizes).movedToTarget(BMI, CARBS) { true }

        val preview = dashboardLandingPreview(BMI, CARBS, ids, sizes)

        assertEquals(
            listOf(PROTEIN, BMI, CARBS, FAT, CAFFEINE, WEIGHT),
            dashboardWidgetSections(dropped.order, sizes).pageItems[1],
        )
        assertEquals(listOf(PROTEIN, BMI, CARBS, FAT, CAFFEINE), preview?.ids)
    }

    @Test
    fun `a page tile dragged onto a ring takes its place in the top block`() {
        val preview = preview(DISTANCE, WEEKLY_CARDIO_LOAD)

        // The drop also lifts CALORIES_OUT into the cell under it; the page still draws that one.
        assertEquals(DashboardLandingPreview(page = null, ids = listOf(STEPS, DISTANCE), draggedId = DISTANCE), preview)
        assertEquals(
            listOf(STEPS, DISTANCE, CALORIES_OUT),
            dashboardWidgetSections(
                DashboardLayout(visibleIds, noSizes).movedToTarget(DISTANCE, WEEKLY_CARDIO_LOAD) { true }.order,
                noSizes,
            ).heroItems,
        )
    }

    @Test
    fun `a ring dragged onto a page tile shows where the drop puts it, one slot up`() {
        val preview = preview(WEEKLY_CARDIO_LOAD, FLOORS)

        // FLOORS trades into the top block and DISTANCE follows it into the cell underneath,
        // so the page closes up by one and the ring lands a slot before the one FLOORS had.
        assertEquals(
            DashboardLandingPreview(
                page = 0,
                ids = listOf(CALORIES_OUT, ACTIVE_CALORIES, WEEKLY_CARDIO_LOAD, ELEVATION, SLEEP),
                draggedId = WEEKLY_CARDIO_LOAD,
            ),
            preview,
        )
        assertEquals(
            preview?.ids,
            pageAfterDrop(WEEKLY_CARDIO_LOAD, FLOORS, page = 0).filter { it == WEEKLY_CARDIO_LOAD || it in firstPage },
        )
    }

    @Test
    fun `a drag inside its own grid and a tile that is not on screen have no preview`() {
        assertNull(preview(DISTANCE, SLEEP))
        assertNull(preview(STEPS, WEEKLY_CARDIO_LOAD))
        assertNull(dashboardLandingPreview(BMI, DISTANCE, visibleIds - BMI, noSizes))
    }
}
