package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.MedicationPlan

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

    /** Writes [dose] over whatever stood for its slot. */
    suspend fun log(dose: DoseLog)

    /** Writes [dose] only where nothing stands for its slot, as a tap on a reminder does. True when it wrote. */
    suspend fun logIfUnlogged(dose: DoseLog): Boolean
}
