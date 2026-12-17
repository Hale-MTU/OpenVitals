package tech.mmarca.openvitals.features.medications

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.presentation.ScreenError
import tech.mmarca.openvitals.core.presentation.toScreenError
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseSlot
import tech.mmarca.openvitals.domain.medication.DoseStanding
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.takenMoment

/**
 * What a tap on a dose writes, wherever the dose is shown: the day's screen and a medication's
 * page say the same of it. A screen reads again when the repository announces the change. What
 * a taken dose holds goes to nutrition after it, and still does when the screen closes in between.
 */
internal class MedicationDoseActions(
    private val repository: MedicationRepository,
    private val scope: CoroutineScope,
    private val clock: () -> ZonedDateTime,
    private val newId: () -> String,
    private val doseNutrition: MedicationDoseNutrition,
    private val onError: (ScreenError) -> Unit,
) {
    fun take(dose: MedicationDoseRow) = say(dose, DoseStatus.TAKEN)

    fun skip(dose: MedicationDoseRow) = say(dose, DoseStatus.SKIPPED)

    /** Takes back what was said of [dose]. The row stays, marked cleared, so another phone learns of it. */
    fun undo(dose: MedicationDoseRow) = say(dose, DoseStatus.CLEARED)

    /** Every dose nothing has been said of yet, as taken. One already taken or skipped is left alone. */
    fun takeAll(doses: List<MedicationDoseRow>) = doses.filter { it.isOpen }.forEach(::take)

    fun isToday(date: LocalDate): Boolean = date == clock().toLocalDate()

    /** The time it is now, to the minute: what a dose logged with a time of the user's choosing starts on. */
    fun timeNow(): LocalTime = clock().toLocalTime().truncatedTo(ChronoUnit.MINUTES)

    /**
     * When [dose] would stand as taken if it was at [time] on the clock, or null while that moment
     * is still ahead. A dose with a time it was due is placed by [takenMoment]; any other on its day.
     */
    fun takenAt(dose: MedicationDoseRow, time: LocalTime): ZonedDateTime? {
        val now = clock()
        val due = dose.time?.takeIf { dose.scheduled }?.let(dose.date::atTime)
        return (due?.let { takenMoment(it, time) } ?: dose.date.atTime(time)).atZone(now.zone).takeUnless { it.isAfter(now) }
    }

    /** [dose] as taken at [time] with [quantity], whatever was said of it before. Nothing is written for a moment still ahead. */
    fun takeAt(dose: MedicationDoseRow, time: LocalTime, quantity: Double) {
        val at = takenAt(dose, time) ?: return
        write(
            DoseLog(
                medicationId = dose.medicationId,
                slot = dose.slotKey,
                date = dose.date,
                status = DoseStatus.TAKEN,
                updatedAt = clock().toInstant(),
                quantity = quantity,
                takenAt = at.toInstant(),
                zoneOffsetSeconds = at.offset.totalSeconds,
            ),
        )
    }

    /** When a dose taken as needed at [time] on [date] would be, or null while that is still ahead. */
    fun asNeededAt(date: LocalDate, time: LocalTime): ZonedDateTime? {
        val now = clock()
        return date.atTime(time).atZone(now.zone).takeUnless { it.isAfter(now) }
    }

    /** A dose of a medication taken when needed, taken now. Only today's: on a day before, the time is the user's to give. */
    fun logAsNeeded(row: AsNeededRow, date: LocalDate) {
        if (!isToday(date)) return
        logAsNeeded(row, date, clock(), row.offeredQuantity)
    }

    /** A dose taken as needed at [time] on [date], with [quantity]. */
    fun logAsNeededAt(row: AsNeededRow, date: LocalDate, time: LocalTime, quantity: Double) {
        logAsNeeded(row, date, asNeededAt(date, time) ?: return, quantity)
    }

    private fun logAsNeeded(row: AsNeededRow, date: LocalDate, takenAt: ZonedDateTime, quantity: Double) {
        write(
            DoseLog(
                medicationId = row.medicationId,
                slot = DoseSlot.unscheduledKey(newId()),
                date = date,
                status = DoseStatus.TAKEN,
                updatedAt = clock().toInstant(),
                quantity = quantity,
                takenAt = takenAt.toInstant(),
                zoneOffsetSeconds = takenAt.offset.totalSeconds,
            ),
        )
    }

    private fun say(dose: MedicationDoseRow, status: DoseStatus) {
        val now = clock()
        val takenAt = if (status == DoseStatus.TAKEN) takenOnTap(dose, now) else null
        write(
            DoseLog(
                medicationId = dose.medicationId,
                slot = dose.slotKey,
                date = dose.date,
                status = status,
                updatedAt = now.toInstant(),
                quantity = dose.quantity.takeIf { takenAt != null },
                takenAt = takenAt?.toInstant(),
                zoneOffsetSeconds = takenAt?.offset?.totalSeconds,
            ),
        )
    }

    /**
     * When a dose marked taken with one tap was taken. Today's was taken now. One of an earlier
     * day, or one due before its medication was added, was taken when it was due: the tap only
     * says so later, and a supply counted since must not lose it.
     */
    private fun takenOnTap(dose: MedicationDoseRow, now: ZonedDateTime): ZonedDateTime {
        val due = dose.time?.takeIf { dose.scheduled }?.let(dose.date::atTime) ?: return now
        val afterTheFact = dose.standing == DoseStanding.EARLY || dose.date.isBefore(now.toLocalDate())
        return if (afterTheFact) due.atZone(now.zone) else now
    }

    private fun write(log: DoseLog) {
        scope.launch {
            runCatching { repository.log(log) }
                .onSuccess { withContext(NonCancellable) { doseNutrition.logged(log) } }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    onError(failure.toScreenError(logTag = TAG))
                }
        }
    }

    private companion object {
        const val TAG = "Medications"
    }
}
