package tech.mmarca.openvitals.data.repository

import android.util.Log
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import tech.mmarca.openvitals.core.period.PeriodLoadQuery
import tech.mmarca.openvitals.data.repository.contract.SleepRepository
import tech.mmarca.healthcalculations.model.DailySleepDuration
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability
import tech.mmarca.openvitals.domain.model.SleepWriteRequest
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.healthcalculations.model.mergeSleepSessions
import tech.mmarca.healthcalculations.preferences.SleepWindow
import tech.mmarca.openvitals.domain.query.SleepPeriodData
import tech.mmarca.openvitals.healthconnect.HealthConnectManager
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

@Singleton
class SleepRepositoryImpl @Inject constructor(
    private val hc: HealthConnectManager,
) : SleepRepository {

    companion object {
        private const val TAG = "SleepRepositoryImpl"
    }

    private val readSleepPermission = HealthPermission.getReadPermission(SleepSessionRecord::class)

    private suspend fun grantedPermissionsIfAvailable(): Set<String> =
        if (hc.availability() == HealthConnectAvailability.AVAILABLE) hc.grantedPermissions() else emptySet()

    override suspend fun loadSleepPeriod(
        query: PeriodLoadQuery,
        sleepWindow: SleepWindow,
    ): SleepPeriodData {
        val windows = query.windows
        val granted = grantedPermissionsIfAvailable()
        if (readSleepPermission !in granted) {
            Log.w(TAG, "Skipping loadSleepPeriod missingCount=1")
            return SleepPeriodData()
        }
        return coroutineScope {
            val current = async {
                hc.readSleepData(windows.current.start, windows.current.end, sleepWindow)
            }
            val previous = async {
                hc.readSleepData(windows.previous.start, windows.previous.end, sleepWindow)
            }
            val baseline = async {
                hc.readSleepData(windows.baseline.start, windows.baseline.end, sleepWindow)
            }
            val currentData = current.await()
            val previousData = previous.await()
            val baselineData = baseline.await()
            SleepPeriodData(
                sessions = currentData.sessions,
                previousSessions = previousData.sessions,
                baselineSessions = baselineData.sessions,
                dailyDurations = currentData.dailyAggregateDurations,
                previousDailyDurations = previousData.dailyAggregateDurations,
                baselineDailyDurations = baselineData.dailyAggregateDurations,
            )
        }
    }

    override suspend fun loadDailySleepDurations(
        start: LocalDate,
        end: LocalDate,
        sleepWindow: SleepWindow,
    ): List<DailySleepDuration> {
        if (readSleepPermission !in grantedPermissionsIfAvailable()) {
            Log.w(TAG, "Skipping loadDailySleepDurations missingCount=1")
            return emptyList()
        }
        return hc.readDailySleepDurations(start, end, sleepWindow)
    }

    override suspend fun loadSleepSessions(start: LocalDate, end: LocalDate): List<SleepData> {
        val granted = grantedPermissionsIfAvailable()
        return loadSleepSessions(start, end, granted)
    }

    private suspend fun loadSleepSessions(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
    ): List<SleepData> {
        if (readSleepPermission !in granted) {
            Log.w(TAG, "Skipping loadSleepSessions missingCount=1")
            return emptyList()
        }
        val zone = ZoneId.systemDefault()
        val queryStart = start.minusDays(1).atStartOfDay(zone).toInstant()
        val queryEnd = end.plusDays(1).atStartOfDay(zone).toInstant()
        return mergeSleepSessions(hc.readSleepSessions(queryStart, queryEnd))
            .filter { session ->
                val sessionDate = session.endTime.atZone(zone).toLocalDate()
                !sessionDate.isBefore(start) && !sessionDate.isAfter(end)
            }
    }

    override suspend fun loadSleepSession(id: String): SleepData? {
        val granted = grantedPermissionsIfAvailable()
        if (readSleepPermission !in granted) {
            Log.w(TAG, "Skipping loadSleepSession missingCount=1")
            return null
        }
        return hc.readSleepSession(id)
    }

    override val sleepWritePermissions: Set<String> get() = hc.sleepWritePermissions

    override suspend fun hasSleepWritePermission(): Boolean =
        grantedPermissionsIfAvailable().containsAll(sleepWritePermissions)

    override suspend fun loadEditableSleepEntries(session: SleepData): List<SleepData> =
        if (readSleepPermission in grantedPermissionsIfAvailable()) hc.readEditableSleepEntries(session) else emptyList()

    override suspend fun loadEditableSleepEntry(id: String): SleepData? =
        if (readSleepPermission in grantedPermissionsIfAvailable()) hc.readEditableSleepEntry(id) else null

    override suspend fun writeSleepEntry(request: SleepWriteRequest): String {
        requireSleepWritePermission()
        return hc.writeSleepEntry(request)
    }

    override suspend fun updateSleepEntry(id: String, request: SleepWriteRequest) {
        requireSleepWritePermission()
        hc.updateSleepEntry(id, request)
    }

    override suspend fun deleteSleepEntry(id: String) {
        requireSleepWritePermission()
        hc.deleteSleepEntry(id)
    }

    private suspend fun requireSleepWritePermission() {
        if (!hasSleepWritePermission()) {
            Log.w(TAG, "Skipping a sleep entry write missingCount=1")
            throw SecurityException("Missing Health Connect write permission for sleep.")
        }
    }
}
