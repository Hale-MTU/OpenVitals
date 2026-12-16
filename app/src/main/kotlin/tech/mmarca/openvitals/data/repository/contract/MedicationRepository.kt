package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.ReminderSlotState
import tech.mmarca.openvitals.domain.medication.SupplyLeft
import tech.mmarca.openvitals.domain.medication.suppliesLeft

/** The medications the user tracks, their schedules, and what was said of each dose. */
interface MedicationRepository {
    /** Emits after every change to a medication, a schedule or a dose, whoever made it. Never a value. */
    fun changes(): Flow<Unit>

    /** Every medication that is not deleted, archived ones included, each with all its schedule versions. */
    suspend fun plans(): List<MedicationPlan>

    /** Null for an id that is unknown or deleted. */
    suspend fun plan(id: String): MedicationPlan?

    /** The medication and every version of its schedule, together. */
    suspend fun save(plan: MedicationPlan)

    /** Leaves a mark in place of the medication and removes its schedules and doses. An unknown id does nothing. */
    suspend fun delete(id: String, at: Instant)

    /** What was logged for the days from [from] to [to], both included. */
    suspend fun doses(from: LocalDate, to: LocalDate): List<DoseLog>

    /** Every dose taken after [since], of any medication: what comes off a supply counted then. */
    suspend fun dosesTakenSince(since: Instant): List<DoseLog>

    /** Writes [dose] over whatever stood for its slot. */
    suspend fun log(dose: DoseLog)

    /** Writes [dose] only where nothing stands for its slot, as a tap on a reminder does. True when it wrote. */
    suspend fun logIfUnlogged(dose: DoseLog): Boolean

    /** Every medication with its schedule versions, and among them the marks of the deleted ones: what a sync sends. */
    suspend fun plansWithDeleted(): List<MedicationPlan>

    /**
     * Takes [plan] from another phone if its edit is newer than what is here. A plan whose
     * medication is deleted is its mark, and deletes the medication here. True when it wrote.
     */
    suspend fun mergeFromSync(plan: MedicationPlan): Boolean

    /** Takes [dose] from another phone if it is newer than what is here and its medication is here and not deleted. True when it wrote. */
    suspend fun mergeFromSync(dose: DoseLog): Boolean

    /**
     * What this phone did about the reminders of the doses due since [since]. It is this phone's
     * own: it travels in no sync, and writing it is not a change [changes] announces.
     */
    suspend fun reminderStates(since: Instant): List<ReminderSlotState>

    suspend fun saveReminderStates(states: List<ReminderSlotState>)

    /** Forgets the states of the doses that came due before [before]. */
    suspend fun pruneReminderStates(before: Instant)
}

/** What is left of each of [plans] whose supply is counted, by medication. With none counted, nothing is read. */
suspend fun MedicationRepository.suppliesLeft(plans: List<MedicationPlan>): Map<String, SupplyLeft> {
    val since = plans.mapNotNull { it.medication.supply?.countedAt }.minOrNull() ?: return emptyMap()
    return suppliesLeft(plans, dosesTakenSince(since))
}
