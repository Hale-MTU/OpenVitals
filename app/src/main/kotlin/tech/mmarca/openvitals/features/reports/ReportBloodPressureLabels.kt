package tech.mmarca.openvitals.features.reports

import android.content.Context
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.core.presentation.labelRes
import tech.mmarca.openvitals.domain.model.ReportRequest
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeOfDay
import tech.mmarca.openvitals.domain.preferences.DailyTimeWindow
import tech.mmarca.openvitals.features.reports.pdf.ReportPdfBpTimeLabels

/**
 * Blood pressure's morning and evening labels for the PDF, each window named with its hours, and
 * the line saying which readings the section keeps when not all of them.
 */
internal fun bloodPressureTimeLabels(context: Context, request: ReportRequest): ReportPdfBpTimeLabels {
    val windows = request.bloodPressureTimeWindows
    fun named(timeOfDay: BloodPressureTimeOfDay) =
        "${context.getString(timeOfDay.labelRes())} (${context.windowHours(windows.window(timeOfDay))})"
    val kept = when (request.bloodPressureTimeFilter) {
        BloodPressureTimeFilter.ALL_DAY -> null
        BloodPressureTimeFilter.MORNING -> named(BloodPressureTimeOfDay.MORNING)
        BloodPressureTimeFilter.EVENING -> named(BloodPressureTimeOfDay.EVENING)
        BloodPressureTimeFilter.MORNING_AND_EVENING ->
            "${named(BloodPressureTimeOfDay.MORNING)} · ${named(BloodPressureTimeOfDay.EVENING)}"
    }
    return ReportPdfBpTimeLabels(
        windowsHeader = context.getString(R.string.settings_bp_windows_title),
        windows = mapOf(
            BloodPressureTimeFilter.MORNING to named(BloodPressureTimeOfDay.MORNING),
            BloodPressureTimeFilter.EVENING to named(BloodPressureTimeOfDay.EVENING),
            BloodPressureTimeFilter.MORNING_AND_EVENING to context.getString(R.string.bp_time_filter_morning_evening),
        ),
        pulse = context.getString(R.string.bp_pulse),
        filterLine = kept?.let { context.getString(R.string.report_pdf_bp_filter_line, it) },
    )
}

private fun Context.windowHours(window: DailyTimeWindow): String {
    val time = DateTimeFormatterProvider().shortTime()
    return getString(R.string.dashboard_time_range, time.format(window.start), time.format(window.end))
}
