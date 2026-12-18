package tech.mmarca.openvitals.features.reports

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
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
    /** Whether OpenWatch lets this app read its watches' ECGs, so the builder can offer them; it follows the grant. */
    val availability: Flow<Boolean> get() = link.ecgGrants

    /**
     * The ECGs recorded on the days [start] to [end] in [zone], oldest first. Throws when OpenWatch
     * could not be read, so the report fails instead of saying no ECG was recorded.
     */
    suspend fun load(start: LocalDate, end: LocalDate, zone: ZoneId = ZoneId.systemDefault()): ReportEcgSection {
        val recordings = link.ecgRecordings(start.atStartOfDay(zone).toInstant().toEpochMilli() - 1)
        // Flattening goes over every sample, so it stays off the main thread.
        return withContext(Dispatchers.Default) { ecgSection(recordings, start, end, zone) }
    }
}

/**
 * Pure, for the tests: the recordings within the days, oldest first, in the report's terms. One
 * with no sample to draw is left out: it would print a heading over an empty strip.
 */
internal fun ecgSection(recordings: List<OpenLinkEcgRecording>, start: LocalDate, end: LocalDate, zone: ZoneId): ReportEcgSection {
    val from = start.atStartOfDay(zone).toInstant()
    val until = end.plusDays(1).atStartOfDay(zone).toInstant()
    return ReportEcgSection(
        recordings
            .filter {
                val started = Instant.ofEpochMilli(it.startMillis)
                !started.isBefore(from) && started.isBefore(until) && it.sampleRateHz > 0 && it.microvolts.hasSample()
            }
            .sortedBy { it.startMillis }
            .map { ReportEcgRecording(Instant.ofEpochMilli(it.startMillis), it.sampleRateHz, flattenedEcg(it.microvolts, it.sampleRateHz), it.bpm, it.rhythm) },
    )
}

private fun ShortArray.hasSample(): Boolean = any { it != ReportEcgRecording.MISSING_SAMPLE }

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
                rhythmText(rhythm)?.let(context::getString),
            )
            parts.joinToString(" · ")
        },
    )
}

/** The watch's description in words. None given, or one this version does not know, says nothing. */
private fun rhythmText(rhythm: String?): Int? = when (rhythm) {
    OpenLinkEcgRecording.RHYTHM_SINUS_LIKE -> R.string.report_ecg_rhythm_sinus_like
    OpenLinkEcgRecording.RHYTHM_REGULAR -> R.string.report_ecg_rhythm_regular
    OpenLinkEcgRecording.RHYTHM_IRREGULAR -> R.string.report_ecg_rhythm_irregular
    OpenLinkEcgRecording.RHYTHM_UNCLEAR -> R.string.report_ecg_rhythm_unclear
    else -> null
}
