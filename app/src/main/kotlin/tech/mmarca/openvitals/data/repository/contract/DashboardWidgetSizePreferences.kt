package tech.mmarca.openvitals.data.repository.contract

/** The size the user gave a dashboard tile, by widget id name. A tile left at its default has no entry. */
interface DashboardWidgetSizePreferences {
    fun dashboardWidgetSizes(): Map<String, String>

    fun setDashboardWidgetSizes(sizes: Map<String, String>)
}
