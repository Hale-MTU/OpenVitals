package tech.mmarca.openvitals.data.repository.contract

import java.time.LocalDate
import tech.mmarca.openvitals.core.period.PeriodLoadQuery
import tech.mmarca.openvitals.domain.model.SleepWriteRequest
import tech.mmarca.openvitals.domain.query.SleepPeriodData
import tech.mmarca.healthcalculations.model.DailySleepDuration
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.healthcalculations.preferences.SleepWindow

interface SleepRepository {
    suspend fun loadSleepPeriod(
        query: PeriodLoadQuery,
        sleepWindow: SleepWindow,
    ): SleepPeriodData

    /** One duration per day without fetching sessions. Days with no sleep read `durationMs == 0`. */
    suspend fun loadDailySleepDurations(
        start: LocalDate,
        end: LocalDate,
        sleepWindow: SleepWindow,
    ): List<DailySleepDuration>

    suspend fun loadSleepSessions(start: LocalDate, end: LocalDate): List<SleepData>

    suspend fun loadSleepSession(id: String): SleepData?

    val sleepWritePermissions: Set<String>

    suspend fun hasSleepWritePermission(): Boolean

    /**
     * The sessions behind [session] the user can edit and delete, oldest first: the ones OpenVitals
     * wrote without stages. Empty for another app's sleep.
     */
    suspend fun loadEditableSleepEntries(session: SleepData): List<SleepData>

    /** The session with [id] when the user can edit it, else null. */
    suspend fun loadEditableSleepEntry(id: String): SleepData?

    suspend fun writeSleepEntry(request: SleepWriteRequest): String

    suspend fun updateSleepEntry(id: String, request: SleepWriteRequest)

    suspend fun deleteSleepEntry(id: String)
}
