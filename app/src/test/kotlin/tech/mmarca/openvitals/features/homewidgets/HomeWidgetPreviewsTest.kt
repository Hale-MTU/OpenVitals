package tech.mmarca.openvitals.features.homewidgets

import java.time.LocalDate
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The widget picker's previews: made-up values through the real builders, never an empty tile. */
class HomeWidgetPreviewsTest {

    private val context = stringResourceContext()
    private val today = LocalDate.of(2026, 11, 28)

    @Before
    fun setUp() {
        mockUriCodec()
    }

    @After
    fun tearDown() {
        unmockUriCodec()
    }

    @Test
    fun `every preview shows its sample values, not a tile's empty state`() {
        assertEquals("8,214", previewMetricSnapshot(context, unitFormatter(), today).value)
        assertNotEquals("--", previewDailyReadinessSnapshot(context, today).value)

        val bodyEnergy = previewBodyEnergySnapshot(context, today)
        assertEquals("64", bodyEnergy.value)
        assertTrue("the curve needs points", bodyEnergy.series.size >= 2)

        val todayVitals = previewTodayVitalsSnapshot(context, unitFormatter(), today)
        assertTrue(todayVitals.rows.toString(), todayVitals.rows.none { it.value == "--" })

        assertEquals("250ml", previewQuickBeverageSnapshot(context, unitFormatter()).amount)
        assertEquals(HomeCycleWidgetState.StatusAvailable, HomeWidgetPreviewSamples.cycle(today).status)

        val medications = HomeMedicationsView.of(
            HomeWidgetPreviewSamples.medications(today),
            today.atTime(HomeWidgetPreviewSamples.medicationsSeenAt),
        )
        assertEquals(LocalTime.of(13, 0), medications?.nextDose)
        assertEquals(0, medications?.notLogged)
    }

    @Test
    fun `a preview is drawn again for another version, language or units`() {
        val drawn = homeWidgetPreviewKey(versionCode = 7, languageTag = "en-US", units = "METRIC,METRIC")

        assertNotEquals(drawn, homeWidgetPreviewKey(8, "en-US", "METRIC,METRIC"))
        assertNotEquals(drawn, homeWidgetPreviewKey(7, "de-DE", "METRIC,METRIC"))
        assertNotEquals(drawn, homeWidgetPreviewKey(7, "en-US", "IMPERIAL,METRIC"))
    }
}
