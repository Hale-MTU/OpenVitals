package tech.mmarca.openvitals.features.reports

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openlink.OpenLinkEcgRecording
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.domain.model.ReportEcgRecording
import tech.mmarca.openvitals.domain.model.ReportEcgSection
import tech.mmarca.openvitals.features.reports.pdf.ReportPdfEcgLabels
import tech.mmarca.openvitals.openwatch.OpenWatchLink

/**
 * The ECGs for a report: read from OpenWatch over OpenLink when the report is built, never kept in
 * this app. Health Connect has no record type for an ECG.
 */
@Singleton
class ReportEcgLoader @Inject constructor(
    private val link: OpenWatchLink,
) {
    /** Whether OpenWatch lets this app read its watches' ECGs, so the builder can offer them. */
    fun isAvailable(): Boolean = link.ecgGranted()

    /** The ECGs recorded on the days [start] to [end] in [zone], oldest first. */
    suspend fun load(start: LocalDate, end: LocalDate, zone: ZoneId = ZoneId.systemDefault()): ReportEcgSection =
        ecgSection(link.ecgRecordings(start.atStartOfDay(zone).toInstant().toEpochMilli() - 1), start, end, zone)
}

/** Pure, for the tests: the recordings within the days, oldest first, in the report's terms. */
internal fun ecgSection(recordings: List<OpenLinkEcgRecording>, start: LocalDate, end: LocalDate, zone: ZoneId): ReportEcgSection {
    val from = start.atStartOfDay(zone).toInstant()
    val until = end.plusDays(1).atStartOfDay(zone).toInstant()
    return ReportEcgSection(
        recordings
            .map { ReportEcgRecording(Instant.ofEpochMilli(it.startMillis), it.sampleRateHz, flattenedEcg(it.microvolts, it.sampleRateHz), it.bpm, it.rhythm) }
            .filter { !it.start.isBefore(from) && it.start.isBefore(until) && it.sampleRateHz > 0 }
            .sortedBy { it.start },
    )
}

internal fun ecgLabels(context: Context): ReportPdfEcgLabels {
    val times = DateTimeFormatterProvider().mediumDateTime()
    return ReportPdfEcgLabels(
        title = context.getString(R.string.report_ecg_title),
        scope = context.getString(R.string.report_ecg_scope),
        none = context.getString(R.string.report_ecg_none),
        heading = { start, bpm, rhythm ->
            val parts = listOfNotNull(
                times.format(start.atZone(ZoneId.systemDefault())),
                bpm?.let { context.resources.getQuantityString(R.plurals.report_ecg_bpm, it, it) },
                context.getString(rhythmText(rhythm)),
            )
            parts.joinToString(" · ")
        },
    )
}

private fun rhythmText(rhythm: String?): Int = when (rhythm) {
    OpenLinkEcgRecording.RHYTHM_SINUS_LIKE -> R.string.report_ecg_rhythm_sinus_like
    OpenLinkEcgRecording.RHYTHM_REGULAR -> R.string.report_ecg_rhythm_regular
    OpenLinkEcgRecording.RHYTHM_IRREGULAR -> R.string.report_ecg_rhythm_irregular
    else -> R.string.report_ecg_rhythm_unclear
}
