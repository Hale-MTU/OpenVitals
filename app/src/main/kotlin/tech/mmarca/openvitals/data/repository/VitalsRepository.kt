package tech.mmarca.openvitals.data.repository
import tech.mmarca.openvitals.data.repository.contract.VitalsRepository

import android.util.Log
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import tech.mmarca.openvitals.core.period.PeriodLoadQuery
import tech.mmarca.openvitals.core.period.PeriodWindows
import tech.mmarca.openvitals.core.period.TimeRange
import tech.mmarca.healthcalculations.model.DailyBloodPressurePoint
import tech.mmarca.healthcalculations.model.DailyVitalPoint
import tech.mmarca.healthcalculations.model.BloodGlucoseEntry
import tech.mmarca.healthcalculations.model.BloodPressureEntry
import tech.mmarca.healthcalculations.model.BodyTempEntry
import tech.mmarca.openvitals.domain.model.HealthConnectAvailability
import tech.mmarca.openvitals.domain.model.PhoneSensorMeasurement
import tech.mmarca.healthcalculations.model.RespiratoryRateEntry
import tech.mmarca.healthcalculations.model.SkinTemperatureEntry
import tech.mmarca.healthcalculations.model.SpO2Entry
import tech.mmarca.healthcalculations.model.VitalsMeasurementType
import tech.mmarca.healthcalculations.model.VitalsMeasurementEntry
import tech.mmarca.healthcalculations.model.VitalsMeasurementWriteRequest
import tech.mmarca.healthcalculations.model.Vo2MaxEntry
import tech.mmarca.openvitals.domain.query.VitalsPeriodData
import tech.mmarca.openvitals.healthconnect.HealthConnectManager
import tech.mmarca.openvitals.healthconnect.recordType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class VitalsRepositoryImpl @Inject constructor(
    private val hc: HealthConnectManager,
) : VitalsRepository {

    companion object {
        private const val TAG = "VitalsRepository"

        /** Per-metric budget for the overview's daily reads. */
        private const val VitalsMetricBudgetMillis = 6_000L
    }

    override val phase3Permissions: Set<String> get() = hc.phase3Permissions

    private val readBloodPressurePermission = HealthPermission.getReadPermission(BloodPressureRecord::class)
    private val readSpO2Permission = HealthPermission.getReadPermission(OxygenSaturationRecord::class)
    private val readRespiratoryRatePermission = HealthPermission.getReadPermission(RespiratoryRateRecord::class)
    private val readBodyTemperaturePermission = HealthPermission.getReadPermission(BodyTemperatureRecord::class)
    private val readVo2MaxPermission = HealthPermission.getReadPermission(Vo2MaxRecord::class)
    private val readBloodGlucosePermission = HealthPermission.getReadPermission(BloodGlucoseRecord::class)
    private val readSkinTemperaturePermission = HealthPermission.getReadPermission(SkinTemperatureRecord::class)
    private val readHrvPermission = HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)
    private val writeHeartRatePermission = HealthPermission.getWritePermission(HeartRateRecord::class)

    override fun vitalsWritePermissions(type: VitalsMeasurementType): Set<String> =
        setOf(HealthPermission.getWritePermission(type.recordType))

    override val bpPulseWritePermissions: Set<String> get() = setOf(writeHeartRatePermission)

    override val phoneSensorWritePermissions: Set<String>
        get() = setOf(writeHeartRatePermission) +
            vitalsWritePermissions(VitalsMeasurementType.SPO2) +
            vitalsWritePermissions(VitalsMeasurementType.HRV)

    /** The type's write permissions, plus heart rate when the request carries a pulse. */
    private fun writePermissionsFor(request: VitalsMeasurementWriteRequest): Set<String> =
        vitalsWritePermissions(request.type) +
            (if (request.bpPulseBpm != null) bpPulseWritePermissions else emptySet())

    private suspend fun grantedPermissionsIfAvailable(): Set<String> =
        if (hc.availability() == HealthConnectAvailability.AVAILABLE) hc.grantedPermissions() else emptySet()

    override suspend fun missingPermissions(): Set<String> {
        val granted = grantedPermissionsIfAvailable()
        return phase3Permissions.filterNot { it in granted }.toSet()
    }

    override suspend fun loadVitalsPeriod(
        query: PeriodLoadQuery,
        metric: VitalsPeriodMetric,
    ): VitalsPeriodData {
        val windows = query.windows
        val granted = grantedPermissionsIfAvailable()
        val missingPermissions = phase3Permissions.filterNot { it in granted }.toSet()
        return coroutineScope {
            when (metric) {
                VitalsPeriodMetric.ALL -> {
                    val current = windows.current
                    if (query.range == TimeRange.DAY) {
                        val bloodPressure = async { loadBloodPressure(current.start, current.end, granted) }
                        val spO2 = async { loadSpO2(current.start, current.end, granted) }
                        val vo2Max = async { loadVo2Max(current.start, current.end, granted) }
                        val respiratoryRate = async { loadRespiratoryRate(current.start, current.end, granted) }
                        val bodyTemperature = async { loadBodyTemperature(current.start, current.end, granted) }
                        val bloodGlucose = async { loadBloodGlucose(current.start, current.end, granted) }
                        val skinTemperature = async { loadSkinTemperature(current.start, current.end, granted) }
                        VitalsPeriodData(
                            missingVitalsPermissions = missingPermissions,
                            bloodPressure = bloodPressure.await(),
                            spO2 = spO2.await(),
                            respiratoryRate = respiratoryRate.await(),
                            bodyTemperature = bodyTemperature.await(),
                            vo2Max = vo2Max.await(),
                            bloodGlucose = bloodGlucose.await(),
                            skinTemperature = skinTemperature.await(),
                        )
                    } else {
                        loadOverviewDailyVitals(
                            current.start,
                            current.end,
                            granted,
                            missingPermissions,
                        )
                    }
                }
                VitalsPeriodMetric.BLOOD_PRESSURE -> {
                    val entries = loadPeriodTriplet(windows) { start, end -> loadBloodPressure(start, end, granted) }
                    VitalsPeriodData(
                        missingVitalsPermissions = missingPermissions,
                        bloodPressure = entries.current,
                        previousBloodPressure = entries.previous,
                        baselineBloodPressure = entries.baseline,
                    )
                }
                VitalsPeriodMetric.SPO2 -> {
                    val entries = loadPeriodTriplet(windows) { start, end -> loadSpO2(start, end, granted) }
                    VitalsPeriodData(
                        missingVitalsPermissions = missingPermissions,
                        spO2 = entries.current,
                        previousSpO2 = entries.previous,
                        baselineSpO2 = entries.baseline,
                    )
                }
                VitalsPeriodMetric.VO2_MAX -> {
                    val entries = loadPeriodTriplet(windows) { start, end -> loadVo2Max(start, end, granted) }
                    VitalsPeriodData(
                        missingVitalsPermissions = missingPermissions,
                        vo2Max = entries.current,
                        previousVo2Max = entries.previous,
                        baselineVo2Max = entries.baseline,
                    )
                }
                VitalsPeriodMetric.RESPIRATORY_RATE -> {
                    val entries = loadPeriodTriplet(windows) { start, end -> loadRespiratoryRate(start, end, granted) }
                    VitalsPeriodData(
                        missingVitalsPermissions = missingPermissions,
                        respiratoryRate = entries.current,
                        previousRespiratoryRate = entries.previous,
                        baselineRespiratoryRate = entries.baseline,
                    )
                }
                VitalsPeriodMetric.BODY_TEMPERATURE -> {
                    val entries = loadPeriodTriplet(windows) { start, end -> loadBodyTemperature(start, end, granted) }
                    VitalsPeriodData(
                        missingVitalsPermissions = missingPermissions,
                        bodyTemperature = entries.current,
                        previousBodyTemperature = entries.previous,
                        baselineBodyTemperature = entries.baseline,
                    )
                }
                VitalsPeriodMetric.BLOOD_GLUCOSE -> {
                    val entries = loadPeriodTriplet(windows) { start, end -> loadBloodGlucose(start, end, granted) }
                    VitalsPeriodData(
                        missingVitalsPermissions = missingPermissions,
                        bloodGlucose = entries.current,
                        previousBloodGlucose = entries.previous,
                        baselineBloodGlucose = entries.baseline,
                    )
                }
                VitalsPeriodMetric.SKIN_TEMPERATURE -> {
                    val entries = loadPeriodTriplet(windows) { start, end -> loadSkinTemperature(start, end, granted) }
                    // Only the day view draws the per-minute samples. A 90-day baseline window
                    // would otherwise hold a sample a minute for every day of it in the UI state.
                    val keepSamples = query.range == TimeRange.DAY
                    VitalsPeriodData(
                        missingVitalsPermissions = missingPermissions,
                        skinTemperature = if (keepSamples) entries.current else entries.current.withoutSkinTemperatureSamples(),
                        previousSkinTemperature = entries.previous.withoutSkinTemperatureSamples(),
                        baselineSkinTemperature = entries.baseline.withoutSkinTemperatureSamples(),
                    )
                }
            }
        }
    }

    /**
     * The overview load: one point per local day per metric, plus each
     * metric's latest reading. Every daily read has its own budget, so a
     * dense metric costs its own card, not the screen.
     */
    private suspend fun loadOverviewDailyVitals(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
        missingPermissions: Set<String>,
    ): VitalsPeriodData = coroutineScope {
        val startInstant = start.toInstant()
        val endInstant = end.plusDays(1).toInstant()
        val timedOut = ConcurrentHashMap.newKeySet<VitalsPeriodMetric>()

        suspend fun <T> budgeted(
            metric: VitalsPeriodMetric,
            permission: String,
            available: Boolean = true,
            read: suspend (Instant, Instant) -> List<T>,
        ): List<T> {
            if (!available || permission !in granted) return emptyList()
            return withTimeoutOrNull(VitalsMetricBudgetMillis) { read(startInstant, endInstant) }
                ?: run {
                    Log.w(TAG, "Vitals daily read for $metric blew its ${VitalsMetricBudgetMillis}ms budget")
                    timedOut.add(metric)
                    emptyList()
                }
        }

        suspend fun <T> latest(permission: String, available: Boolean = true, read: suspend (Instant, Instant) -> T?): T? =
            if (available && permission in granted) read(startInstant, endInstant) else null

        val skinTemperatureAvailable = hc.isSkinTemperatureAvailable()
        val bloodPressureDaily = async {
            budgeted(VitalsPeriodMetric.BLOOD_PRESSURE, readBloodPressurePermission) { _, _ ->
                dailyBloodPressureCore(start, end)
            }
        }
        val spO2Daily = async {
            budgeted(VitalsPeriodMetric.SPO2, readSpO2Permission) { _, _ ->
                dailyVitalsCore(VitalsPeriodMetric.SPO2, start, end)
            }
        }
        val respiratoryRateDaily = async {
            budgeted(VitalsPeriodMetric.RESPIRATORY_RATE, readRespiratoryRatePermission) { _, _ ->
                dailyVitalsCore(VitalsPeriodMetric.RESPIRATORY_RATE, start, end)
            }
        }
        val bodyTemperatureDaily = async {
            budgeted(VitalsPeriodMetric.BODY_TEMPERATURE, readBodyTemperaturePermission) { _, _ ->
                dailyVitalsCore(VitalsPeriodMetric.BODY_TEMPERATURE, start, end)
            }
        }
        val vo2MaxDaily = async {
            budgeted(VitalsPeriodMetric.VO2_MAX, readVo2MaxPermission) { _, _ ->
                dailyVitalsCore(VitalsPeriodMetric.VO2_MAX, start, end)
            }
        }
        val bloodGlucoseDaily = async {
            budgeted(VitalsPeriodMetric.BLOOD_GLUCOSE, readBloodGlucosePermission) { _, _ ->
                dailyVitalsCore(VitalsPeriodMetric.BLOOD_GLUCOSE, start, end)
            }
        }
        val skinTemperatureDaily = async {
            budgeted(VitalsPeriodMetric.SKIN_TEMPERATURE, readSkinTemperaturePermission, skinTemperatureAvailable) { _, _ ->
                dailyVitalsCore(VitalsPeriodMetric.SKIN_TEMPERATURE, start, end)
            }
        }
        val latestBloodPressure = async { latest(readBloodPressurePermission, read = hc::readLatestBloodPressureInWindow) }
        val latestSpO2 = async { latest(readSpO2Permission, read = hc::readLatestSpO2InWindow) }
        val latestRespiratoryRate = async { latest(readRespiratoryRatePermission, read = hc::readLatestRespiratoryRateInWindow) }
        val latestBodyTemperature = async { latest(readBodyTemperaturePermission, read = hc::readLatestBodyTemperatureInWindow) }
        val latestVo2Max = async { latest(readVo2MaxPermission, read = hc::readLatestVo2MaxInWindow) }
        val latestBloodGlucose = async { latest(readBloodGlucosePermission, read = hc::readLatestBloodGlucoseInWindow) }
        val latestSkinTemperature = async {
            latest(readSkinTemperaturePermission, skinTemperatureAvailable, hc::readLatestSkinTemperatureInWindow)
        }

        VitalsPeriodData(
            missingVitalsPermissions = missingPermissions,
            bloodPressureDaily = bloodPressureDaily.await(),
            spO2Daily = spO2Daily.await(),
            respiratoryRateDaily = respiratoryRateDaily.await(),
            bodyTemperatureDaily = bodyTemperatureDaily.await(),
            vo2MaxDaily = vo2MaxDaily.await(),
            bloodGlucoseDaily = bloodGlucoseDaily.await(),
            skinTemperatureDaily = skinTemperatureDaily.await(),
            latestBloodPressure = latestBloodPressure.await(),
            latestSpO2 = latestSpO2.await(),
            latestRespiratoryRate = latestRespiratoryRate.await(),
            latestBodyTemperature = latestBodyTemperature.await(),
            latestVo2Max = latestVo2Max.await(),
            latestBloodGlucose = latestBloodGlucose.await(),
            latestSkinTemperature = latestSkinTemperature.await(),
            timedOutMetrics = timedOut.toSet(),
        )
    }

    /** The daily read for one metric, behind the overview and [loadDailyVitals]. */
    private suspend fun dailyVitalsCore(
        metric: VitalsPeriodMetric,
        start: LocalDate,
        end: LocalDate,
    ): List<DailyVitalPoint> {
        val startInstant = start.toInstant()
        val endInstant = end.plusDays(1).toInstant()
        return when (metric) {
            VitalsPeriodMetric.SPO2 -> hc.readDailySpO2(startInstant, endInstant)
            VitalsPeriodMetric.RESPIRATORY_RATE -> hc.readDailyRespiratoryRate(startInstant, endInstant)
            VitalsPeriodMetric.BODY_TEMPERATURE -> hc.readDailyBodyTemperature(startInstant, endInstant)
            VitalsPeriodMetric.VO2_MAX -> hc.readDailyVo2Max(startInstant, endInstant)
            VitalsPeriodMetric.BLOOD_GLUCOSE -> hc.readDailyBloodGlucose(startInstant, endInstant)
            VitalsPeriodMetric.SKIN_TEMPERATURE -> hc.readDailySkinTemperature(startInstant, endInstant)
            VitalsPeriodMetric.ALL,
            VitalsPeriodMetric.BLOOD_PRESSURE,
            -> throw IllegalArgumentException("dailyVitalsCore cannot serve $metric")
        }
    }

    private suspend fun dailyBloodPressureCore(start: LocalDate, end: LocalDate): List<DailyBloodPressurePoint> =
        hc.readDailyBloodPressure(start.toInstant(), end.plusDays(1).toInstant())

    override suspend fun loadDailyVitals(
        metric: VitalsPeriodMetric,
        start: LocalDate,
        end: LocalDate,
    ): List<DailyVitalPoint> {
        require(metric != VitalsPeriodMetric.ALL && metric != VitalsPeriodMetric.BLOOD_PRESSURE) {
            "loadDailyVitals cannot serve $metric"
        }
        val permission = when (metric) {
            VitalsPeriodMetric.SPO2 -> readSpO2Permission
            VitalsPeriodMetric.RESPIRATORY_RATE -> readRespiratoryRatePermission
            VitalsPeriodMetric.BODY_TEMPERATURE -> readBodyTemperaturePermission
            VitalsPeriodMetric.VO2_MAX -> readVo2MaxPermission
            VitalsPeriodMetric.BLOOD_GLUCOSE -> readBloodGlucosePermission
            VitalsPeriodMetric.SKIN_TEMPERATURE -> readSkinTemperaturePermission
            VitalsPeriodMetric.ALL, VitalsPeriodMetric.BLOOD_PRESSURE -> error("unreachable")
        }
        if (permission !in grantedPermissionsIfAvailable()) {
            Log.w(TAG, "Skipping loadDailyVitals metric=$metric missingCount=1")
            return emptyList()
        }
        if (metric == VitalsPeriodMetric.SKIN_TEMPERATURE && !hc.isSkinTemperatureAvailable()) {
            Log.w(TAG, "Skipping loadDailyVitals metric=$metric: provider lacks skin temperature")
            return emptyList()
        }
        return dailyVitalsCore(metric, start, end)
    }

    override suspend fun loadDailyBloodPressure(start: LocalDate, end: LocalDate): List<DailyBloodPressurePoint> {
        if (readBloodPressurePermission !in grantedPermissionsIfAvailable()) {
            Log.w(TAG, "Skipping loadDailyBloodPressure missingCount=1")
            return emptyList()
        }
        return dailyBloodPressureCore(start, end)
    }

    private fun List<SkinTemperatureEntry>.withoutSkinTemperatureSamples(): List<SkinTemperatureEntry> =
        map { entry -> if (entry.deltas.isEmpty()) entry else entry.copy(deltas = emptyList()) }

    private suspend fun <T> loadPeriodTriplet(
        windows: PeriodWindows,
        loader: suspend (LocalDate, LocalDate) -> List<T>,
    ): VitalsPeriodTriplet<T> = coroutineScope {
        val current = async { loader(windows.current.start, windows.current.end) }
        val previous = async { loader(windows.previous.start, windows.previous.end) }
        val baseline = async { loader(windows.baseline.start, windows.baseline.end) }
        VitalsPeriodTriplet(
            current = current.await(),
            previous = previous.await(),
            baseline = baseline.await(),
        )
    }

    override suspend fun loadBloodPressure(start: LocalDate, end: LocalDate): List<BloodPressureEntry> {
        val granted = grantedPermissionsIfAvailable()
        return loadBloodPressure(start, end, granted)
    }

    private suspend fun loadBloodPressure(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
    ): List<BloodPressureEntry> {
        if (readBloodPressurePermission !in granted) {
            Log.w(TAG, "Skipping loadBloodPressure missingCount=1")
            return emptyList()
        }
        return hc.readBloodPressureEntries(start.toInstant(), end.plusDays(1).toInstant())
    }

    override suspend fun loadSpO2(start: LocalDate, end: LocalDate): List<SpO2Entry> {
        val granted = grantedPermissionsIfAvailable()
        return loadSpO2(start, end, granted)
    }

    private suspend fun loadSpO2(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
    ): List<SpO2Entry> {
        if (readSpO2Permission !in granted) {
            Log.w(TAG, "Skipping loadSpO2 missingCount=1")
            return emptyList()
        }
        return hc.readSpO2Entries(start.toInstant(), end.plusDays(1).toInstant())
    }

    override suspend fun loadRespiratoryRate(start: LocalDate, end: LocalDate): List<RespiratoryRateEntry> {
        val granted = grantedPermissionsIfAvailable()
        return loadRespiratoryRate(start, end, granted)
    }

    private suspend fun loadRespiratoryRate(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
    ): List<RespiratoryRateEntry> {
        if (readRespiratoryRatePermission !in granted) {
            Log.w(TAG, "Skipping loadRespiratoryRate missingCount=1")
            return emptyList()
        }
        return hc.readRespiratoryRateEntries(start.toInstant(), end.plusDays(1).toInstant())
    }

    override suspend fun loadBodyTemperature(start: LocalDate, end: LocalDate): List<BodyTempEntry> {
        val granted = grantedPermissionsIfAvailable()
        return loadBodyTemperature(start, end, granted)
    }

    private suspend fun loadBodyTemperature(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
    ): List<BodyTempEntry> {
        if (readBodyTemperaturePermission !in granted) {
            Log.w(TAG, "Skipping loadBodyTemperature missingCount=1")
            return emptyList()
        }
        return hc.readBodyTemperatureEntries(start.toInstant(), end.plusDays(1).toInstant())
    }

    override suspend fun loadVo2Max(start: LocalDate, end: LocalDate): List<Vo2MaxEntry> {
        val granted = grantedPermissionsIfAvailable()
        return loadVo2Max(start, end, granted)
    }

    private suspend fun loadVo2Max(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
    ): List<Vo2MaxEntry> {
        if (readVo2MaxPermission !in granted) {
            Log.w(TAG, "Skipping loadVo2Max missingCount=1")
            return emptyList()
        }
        return hc.readVo2MaxEntries(start.toInstant(), end.plusDays(1).toInstant())
    }

    override suspend fun loadBloodGlucose(start: LocalDate, end: LocalDate): List<BloodGlucoseEntry> {
        val granted = grantedPermissionsIfAvailable()
        return loadBloodGlucose(start, end, granted)
    }

    private suspend fun loadBloodGlucose(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
    ): List<BloodGlucoseEntry> {
        if (readBloodGlucosePermission !in granted) {
            Log.w(TAG, "Skipping loadBloodGlucose missingCount=1")
            return emptyList()
        }
        return hc.readBloodGlucoseEntries(start.toInstant(), end.plusDays(1).toInstant())
    }

    override suspend fun loadSkinTemperature(start: LocalDate, end: LocalDate): List<SkinTemperatureEntry> {
        val granted = grantedPermissionsIfAvailable()
        return loadSkinTemperature(start, end, granted)
    }

    private suspend fun loadSkinTemperature(
        start: LocalDate,
        end: LocalDate,
        granted: Set<String>,
    ): List<SkinTemperatureEntry> {
        if (!hc.isSkinTemperatureAvailable() || readSkinTemperaturePermission !in granted) {
            Log.w(TAG, "Skipping loadSkinTemperature missingCount=1")
            return emptyList()
        }
        return hc.readSkinTemperatureEntries(start.toInstant(), end.plusDays(1).toInstant())
    }

    override suspend fun hasVitalsWritePermission(type: VitalsMeasurementType): Boolean =
        vitalsWritePermissions(type).all { permission -> permission in grantedPermissionsIfAvailable() }

    override suspend fun hasBpPulseWritePermission(): Boolean {
        val granted = grantedPermissionsIfAvailable()
        return bpPulseWritePermissions.all { permission -> permission in granted }
    }

    override suspend fun writeVitalsMeasurementEntry(request: VitalsMeasurementWriteRequest): String {
        val missingPermissions = writePermissionsFor(request) - grantedPermissionsIfAvailable()
        if (missingPermissions.isNotEmpty()) {
            Log.w(TAG, "Skipping writeVitalsMeasurementEntry type=${request.type} missingCount=${missingPermissions.size}")
            throw SecurityException("Missing Health Connect write permission for ${request.type}")
        }
        return hc.writeVitalsMeasurementEntry(request)
    }

    override suspend fun hasPhoneSensorWritePermission(): Boolean {
        val granted = grantedPermissionsIfAvailable()
        return phoneSensorWritePermissions.all { permission -> permission in granted }
    }

    override suspend fun writePhoneSensorMeasurement(measurement: PhoneSensorMeasurement) {
        // HRV write access is only needed when the phone gave an HRV.
        val needed = if (measurement.hrvMillis == null) {
            phoneSensorWritePermissions - vitalsWritePermissions(VitalsMeasurementType.HRV)
        } else {
            phoneSensorWritePermissions
        }
        val missingPermissions = needed - grantedPermissionsIfAvailable()
        if (missingPermissions.isNotEmpty()) {
            Log.w(TAG, "Skipping writePhoneSensorMeasurement missingCount=${missingPermissions.size}")
            throw SecurityException("Missing Health Connect write permission for a phone sensor measurement")
        }
        hc.writePhoneSensorMeasurement(measurement)
    }

    override suspend fun loadVitalsMeasurementEntry(type: VitalsMeasurementType, id: String): VitalsMeasurementEntry? {
        val readPermission = HealthPermission.getReadPermission(type.recordType)
        val granted = grantedPermissionsIfAvailable()
        if (readPermission !in granted) {
            Log.w(TAG, "Skipping loadVitalsMeasurementEntry type=$type missingCount=1")
            return null
        }
        return hc.readVitalsMeasurementEntry(type, id)
    }

    override suspend fun updateVitalsMeasurementEntry(id: String, request: VitalsMeasurementWriteRequest) {
        val missingPermissions = writePermissionsFor(request) - grantedPermissionsIfAvailable()
        if (missingPermissions.isNotEmpty()) {
            Log.w(TAG, "Skipping updateVitalsMeasurementEntry type=${request.type} missingCount=${missingPermissions.size}")
            throw SecurityException("Missing Health Connect write permission for ${request.type}")
        }
        hc.updateVitalsMeasurementEntry(id, request)
    }

    override suspend fun deleteVitalsMeasurementEntry(type: VitalsMeasurementType, id: String) {
        val missingPermissions = vitalsWritePermissions(type) - grantedPermissionsIfAvailable()
        if (missingPermissions.isNotEmpty()) {
            Log.w(TAG, "Skipping deleteVitalsMeasurementEntry type=$type missingCount=${missingPermissions.size}")
            throw SecurityException("Missing Health Connect write permission for $type")
        }
        hc.deleteVitalsMeasurementEntry(type, id)
    }

    private fun LocalDate.toInstant() = atStartOfDay(ZoneId.systemDefault()).toInstant()
}

private data class VitalsPeriodTriplet<T>(
    val current: List<T>,
    val previous: List<T>,
    val baseline: List<T>,
)

enum class VitalsPeriodMetric {
    ALL,
    BLOOD_PRESSURE,
    SPO2,
    VO2_MAX,
    RESPIRATORY_RATE,
    BODY_TEMPERATURE,
    BLOOD_GLUCOSE,
    SKIN_TEMPERATURE,
}
