package tech.mmarca.openvitals.domain.usecase

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import tech.mmarca.openvitals.data.repository.contract.VisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitRepeats

/**
 * Plans the next visit of each repeating one whose day is over: the same visit, planned
 * [VisitReminder.repeatMonths] on, with the same reminder before it. The repeat moves to the new
 * visit, so the one before plans nothing more.
 *
 * The new visit's id comes from the one it repeats, so two phones that both plan it write one
 * record. A next visit that is already there, perhaps edited since, is left as it is, and so is
 * what the app keeps for it. It reads and writes medical records, so it runs only with the app in front.
 */
class PlanRepeatingVisitsUseCase @Inject constructor(
    private val reminders: VisitReminderRepository,
    private val saveRecord: SaveManualMedicalRecordUseCase,
) {
    /**
     * The ids of the visits it planned. A visit that is gone, or has no day, plans nothing. One
     * whose reminder is still ahead is not read: its visit comes after the reminder, so its day is
     * not over either.
     */
    suspend operator fun invoke(today: LocalDate, now: Instant, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val rows = reminders.all()
        val kept = rows.mapTo(mutableSetOf()) { it.visitId }
        return rows
            .filter { it.repeatMonths != null && it.remindOn?.isBefore(today) != false }
            .mapNotNull { planNext(it, kept, today, now, zone) }
    }

    private suspend fun planNext(series: VisitReminder, kept: Set<String>, today: LocalDate, now: Instant, zone: ZoneId): String? {
        val months = series.repeatMonths ?: return null
        val stored = saveRecord.stored(ManualRecordKind.VISIT, series.visitId) ?: return null
        val visit = ManualFhirWriter.draftOf(ManualRecordKind.VISIT, stored, zone)
        val nextDate = visit.date?.let { VisitRepeats.nextDate(it, months, today) } ?: return null
        val nextId = VisitRepeats.nextId(series.visitId)
        if (saveRecord.stored(ManualRecordKind.VISIT, nextId) == null) {
            // The manual source holds the visit, so the name for a new source is never used.
            val saved = saveRecord(VisitRepeats.next(visit, nextDate), today, sourceName = "", editId = nextId, now = now)
            if (saved !is ManualSaveResult.Saved) return null
        }
        // The next visit's row first: if the process dies in between, the next look finishes the move.
        if (nextId !in kept) reminders.save(VisitReminder.of(nextId, nextDate, series.lead, now, repeatMonths = months))
        reminders.remove(series.visitId, now)
        return nextId
    }
}
