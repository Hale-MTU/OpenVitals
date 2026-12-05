package tech.mmarca.openvitals.features.reports

import android.content.Context
import java.time.LocalDate
import java.time.ZonedDateTime
import javax.inject.Inject
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.presentation.DateTimeFormatterProvider
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.domain.model.ReportMedicationSection
import tech.mmarca.openvitals.domain.report.medicationReportSection
import tech.mmarca.openvitals.features.medications.ResourceScheduleWords
import tech.mmarca.openvitals.features.medications.strengthText
import tech.mmarca.openvitals.features.reports.pdf.ReportPdfMedicationLabels

/**
 * Reads the report's medications section. The medications are the app's own, in Room, so it asks
 * Health Connect for nothing and needs no grant.
 */
class ReportMedicationLoader @Inject constructor(
    private val repository: MedicationRepository,
) {
    /** Whether any medication is tracked, archived ones included: with none, the builder does not offer the section. */
    suspend fun isAvailable(): Boolean = repository.plans().isNotEmpty()

    suspend fun load(start: LocalDate, end: LocalDate, now: ZonedDateTime): ReportMedicationSection =
        medicationReportSection(repository.plans(), repository.doses(start, end), start, end, now.toLocalDateTime(), now.zone)
}

internal fun medicationLabels(context: Context): ReportPdfMedicationLabels {
    val formatters = DateTimeFormatterProvider()
    val dates = formatters.mediumDate()
    val words = ResourceScheduleWords(context, formatters)
    val locale = context.resources.configuration.locales[0]
    return ReportPdfMedicationLabels(
        title = context.getString(R.string.medications_title),
        scope = context.getString(R.string.report_medications_scope),
        none = context.getString(R.string.report_medications_none),
        inUse = context.getString(R.string.medications_your_list),
        ended = context.getString(R.string.medications_archived),
        schedule = context.getString(R.string.medications_schedule),
        until = context.getString(R.string.medical_entry_date_ended),
        taken = context.getString(R.string.medications_taken),
        skipped = context.getString(R.string.medications_skipped),
        notLogged = context.getString(R.string.medications_not_logged),
        name = { plan -> listOfNotNull(plan.medication.displayName, plan.medication.strength?.let { strengthText(it, locale) }).joinToString(" · ") },
        scheduleWords = words::schedule,
        date = dates::format,
    )
}
