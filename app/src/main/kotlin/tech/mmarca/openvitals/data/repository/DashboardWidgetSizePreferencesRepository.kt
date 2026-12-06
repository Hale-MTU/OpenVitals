package tech.mmarca.openvitals.data.repository

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openvitals.data.repository.contract.DashboardWidgetSizePreferences

/**
 * In a preference file of its own: [PreferencesRepository] is at its size
 * ceiling. Stored as `STEPS=WIDE,SLEEP=LARGE`; what the names mean is the
 * dashboard's to decide, so an entry it no longer knows is dropped there.
 */
@Singleton
class DashboardWidgetSizePreferencesRepository @Inject constructor(
    @ApplicationContext context: Context,
) : DashboardWidgetSizePreferences {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun dashboardWidgetSizes(): Map<String, String> =
        prefs.getString(KEY_WIDGET_SIZES, null)
            .orEmpty()
            .split(ENTRY_SEPARATOR)
            .mapNotNull { entry ->
                val parts = entry.split(VALUE_SEPARATOR, limit = 2)
                val id = parts.getOrNull(0)?.trim().orEmpty()
                val size = parts.getOrNull(1)?.trim().orEmpty()
                if (id.isEmpty() || size.isEmpty()) null else id to size
            }
            .toMap()

    override fun setDashboardWidgetSizes(sizes: Map<String, String>) {
        prefs.edit {
            if (sizes.isEmpty()) {
                remove(KEY_WIDGET_SIZES)
            } else {
                putString(
                    KEY_WIDGET_SIZES,
                    sizes.entries.joinToString(ENTRY_SEPARATOR) { (id, size) -> "$id$VALUE_SEPARATOR$size" },
                )
            }
        }
    }

    companion object {
        const val PREFS_FILE = "openvitals_dashboard_layout_preferences"
        private const val KEY_WIDGET_SIZES = "dashboard_widget_sizes"
        private const val ENTRY_SEPARATOR = ","
        private const val VALUE_SEPARATOR = "="
    }
}
