package tech.mmarca.openvitals.data.repository

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import tech.mmarca.openvitals.util.FakeSharedPreferences

class DashboardWidgetSizePreferencesRepositoryTest {

    private fun repository(prefs: SharedPreferences) = DashboardWidgetSizePreferencesRepository(
        mockk<Context> {
            every {
                getSharedPreferences("openvitals_dashboard_layout_preferences", Context.MODE_PRIVATE)
            } returns prefs
        },
    )

    @Test
    fun `nothing saved reads as no sizes`() {
        assertEquals(emptyMap<String, String>(), repository(FakeSharedPreferences()).dashboardWidgetSizes())
    }

    @Test
    fun `sizes round-trip through a fresh instance`() {
        val prefs = FakeSharedPreferences()
        val sizes = mapOf("STEPS" to "WIDE", "SLEEP" to "LARGE")

        repository(prefs).setDashboardWidgetSizes(sizes)

        assertEquals(sizes, repository(prefs).dashboardWidgetSizes())
        assertEquals("STEPS=WIDE,SLEEP=LARGE", prefs.getString("dashboard_widget_sizes", null))
    }

    @Test
    fun `saving no sizes removes the entry`() {
        val prefs = FakeSharedPreferences()
        repository(prefs).setDashboardWidgetSizes(mapOf("STEPS" to "WIDE"))

        repository(prefs).setDashboardWidgetSizes(emptyMap())

        assertFalse(prefs.contains("dashboard_widget_sizes"))
    }

    @Test
    fun `a malformed entry is skipped and the rest are kept`() {
        val prefs = FakeSharedPreferences()
        prefs.edit().putString("dashboard_widget_sizes", "STEPS=WIDE,,SLEEP,=TALL,HYDRATION= LARGE ").apply()

        assertEquals(
            mapOf("STEPS" to "WIDE", "HYDRATION" to "LARGE"),
            repository(prefs).dashboardWidgetSizes(),
        )
    }
}
