package tech.mmarca.openvitals.features.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize

class DashboardWidgetSizesTest {

    @Test
    fun `only the two rings are tall by default`() {
        val tall = DashboardWidgetId.entries.filter { it.defaultSize() == DashboardWidgetSize.TALL }

        assertEquals(listOf(DashboardWidgetId.STEPS, DashboardWidgetId.WEEKLY_CARDIO_LOAD), tall)
        assertTrue((DashboardWidgetId.entries - tall.toSet()).all { it.defaultSize() == DashboardWidgetSize.SMALL })
    }

    @Test
    fun `every tile may take its default size`() {
        DashboardWidgetId.entries.forEach { id ->
            assertTrue("$id", id.defaultSize() in id.allowedSizes())
        }
    }

    @Test
    fun `the two cardio load tiles share the sizes out and never draw the same tile`() {
        val ring = DashboardWidgetId.WEEKLY_CARDIO_LOAD.allowedSizes()
        val pill = DashboardWidgetId.CARDIO_LOAD.allowedSizes()

        assertTrue(ring.all { it.drawsRing() })
        assertTrue(pill.none { it.drawsRing() })
        assertEquals(DashboardWidgetSize.entries.toSet(), (ring + pill).toSet())
    }

    @Test
    fun `a tile without a chosen size draws at its default`() {
        val sizes = mapOf(DashboardWidgetId.SLEEP to DashboardWidgetSize.WIDE)

        assertEquals(DashboardWidgetSize.WIDE, sizes.sizeOf(DashboardWidgetId.SLEEP))
        assertEquals(DashboardWidgetSize.TALL, sizes.sizeOf(DashboardWidgetId.STEPS))
        assertEquals(DashboardWidgetSize.SMALL, sizes.sizeOf(DashboardWidgetId.HYDRATION))
    }

    @Test
    fun `a size the tile does not allow falls back to its default`() {
        val sizes = mapOf(DashboardWidgetId.CARDIO_LOAD to DashboardWidgetSize.LARGE)

        assertEquals(DashboardWidgetSize.SMALL, sizes.sizeOf(DashboardWidgetId.CARDIO_LOAD))
    }

    @Test
    fun `saved sizes come back, and what this version cannot use is dropped`() {
        val sizes = dashboardWidgetSizesFromStored(
            mapOf(
                "SLEEP" to "LARGE",
                "HYDRATION" to "WIDE",
                // A widget and a size from another version, a size its tile does not allow, a default.
                "TELEPATHY" to "WIDE",
                "DISTANCE" to "ENORMOUS",
                "CARDIO_LOAD" to "TALL",
                "STEPS" to "TALL",
            ),
        )

        assertEquals(
            mapOf(
                DashboardWidgetId.SLEEP to DashboardWidgetSize.LARGE,
                DashboardWidgetId.HYDRATION to DashboardWidgetSize.WIDE,
            ),
            sizes,
        )
    }

    @Test
    fun `only sizes that differ from the default are saved`() {
        val stored = mapOf(
            DashboardWidgetId.STEPS to DashboardWidgetSize.TALL,
            DashboardWidgetId.SLEEP to DashboardWidgetSize.LARGE,
        ).toStoredDashboardWidgetSizes()

        assertEquals(mapOf("SLEEP" to "LARGE"), stored)
    }

    @Test
    fun `the default layout keeps both rings in the top block`() {
        val sections = dashboardWidgetSections(DefaultDashboardWidgetIds, emptyMap())

        assertEquals(listOf(DashboardWidgetId.STEPS, DashboardWidgetId.WEEKLY_CARDIO_LOAD), sections.heroItems)
        // Six small tiles to a page, in the saved order.
        assertEquals(DefaultDashboardWidgetIds.drop(2).chunked(6), sections.pageItems)
    }
}
