package tech.mmarca.openvitals.healthconnect

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import java.time.Instant
import kotlin.reflect.KClass
import dagger.hilt.android.qualifiers.ApplicationContext
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.AppForegroundGate
import tech.mmarca.openvitals.core.performance.HealthDataChangeTime
import tech.mmarca.openvitals.core.performance.HealthDataWriteEpoch
import tech.mmarca.openvitals.data.mirror.aggregate.MirrorAggregates
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.data.mirror.aggregate.MirrorHeartRateMinutes
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorRecordDao
import tech.mmarca.openvitals.data.mirror.read.MirrorHealthConnectClient
import tech.mmarca.openvitals.data.mirror.read.MirrorMedicalRecordsClient
import tech.mmarca.openvitals.data.mirror.sync.MirrorMedicalPull
import tech.mmarca.openvitals.data.mirror.sync.MirrorOutbox
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one holder of the Health Connect client and of what stands in front of it: the reader
 * support (permits, pacer, backoff, tally), the permission service and the availability service.
 *
 * [HealthConnectManager] builds its readers on [readerSupport], whose client is the local copy of
 * Health Connect. Anything that must reach Health Connect itself takes [source]: the permission
 * service, the pull that fills the copy, the phone-to-phone read.
 */
@Singleton
class HealthConnectAccess @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val syncGate: HealthConnectSyncGate,
    mindfulnessGate: MindfulnessIntegrationGate,
    private val foregroundGate: AppForegroundGate,
    private val writeEpoch: HealthDataWriteEpoch,
    private val changeTime: HealthDataChangeTime,
    mirrorDatabase: HealthMirrorDatabase,
) {
    private val diagnostics = HealthConnectDiagnostics(context)

    internal val availabilityService = HealthConnectAvailabilityService(
        context = context,
        diagnostics = diagnostics,
        foregroundEpoch = { foregroundGate.foregroundEpoch },
    )

    internal val permissionService = HealthConnectPermissionService(
        context = context,
        clientProvider = ::source,
        availabilityService = availabilityService,
        diagnostics = diagnostics,
        mindfulnessIntegrationEnabled = { mindfulnessGate.isEnabled },
        foregroundEpoch = { foregroundGate.foregroundEpoch },
    )

    private val mirrorStates = mirrorDatabase.stateDao()
    private val mirrorRecords = mirrorDatabase.recordDao()

    /** A pending workout can change IDs after the recorder saved its markers. */
    internal suspend fun workoutIds(id: String, clientId: String?): List<String> {
        val type = MirrorRecordType.ExerciseSession.code
        val row = mirrorRecords.keyByAnyId(id) ?: clientId?.let { client ->
            // A rebuild can drop the old local alias before a failed save is retried.
            mirrorRecords.keysByClientRecordIds(type, listOf(client)).firstOrNull { it.originPackage == context.packageName }
        }
        if (row == null) {
            // A partial copy cannot establish that a workout was deleted.
            return if (mirrorStates.typeState(type)?.complete == true) emptyList() else listOf(id)
        }
        if (row.type != type || row.originPackage != context.packageName) return listOf(id)
        return listOfNotNull(row.mirrorId, row.localId, row.clientRecordId).distinct()
    }

    internal suspend fun coversImports(recordType: KClass<out Record>, start: Instant): Boolean {
        val type = MirrorRecordType.of(recordType) ?: return false
        val state = mirrorStates.typeState(type.code) ?: return false
        return state.complete || state.coveredFromMillis?.let { start.toEpochMilli() >= it } == true
    }

    /** Include unsent imports, but a refused insert must be eligible for another attempt. */
    internal suspend fun knownImportedClientRecordIds(
        recordType: KClass<out Record>, start: Instant, end: Instant, wantedIds: Set<String>,
    ): Set<String> {
        val type = MirrorRecordType.of(recordType) ?: return emptySet()
        return buildSet {
            for (ids in wantedIds.chunked(MirrorRecordDao.MaxBoundIds)) {
                addAll(mirrorRecords.importedIds(type.code, context.packageName, ids, start.toEpochMilli(), end.toEpochMilli()))
            }
        }
    }

    /** Health Connect's totals, kept bucket by bucket in the local copy. */
    internal val mirrorAggregates = MirrorAggregates(
        source = HealthConnectAggregates(::source),
        dao = mirrorDatabase.aggregateDao(),
        heartRate = MirrorHeartRateMinutes(mirrorDatabase, coveredFrom = ::heartRateCoveredFrom),
    )

    /** True when the copy holds every heart rate record from [moment] on, or Health Connect cannot be asked. */
    private suspend fun heartRateCoveredFrom(moment: Long): Boolean {
        if (partialCopyAllowed()) return true
        val state = mirrorStates.typeState(MirrorRecordType.HeartRate.code) ?: return false
        if (state.complete) return true
        val coveredFrom = state.coveredFromMillis ?: return false
        return moment >= coveredFrom
    }

    /** Health Connect as the readers see it: the local copy, and Health Connect where the copy is not filled. */
    private val mirrorClient: HealthConnectClient by lazy {
        MirrorHealthConnectClient(
            source = source(),
            records = mirrorDatabase.recordDao(),
            states = mirrorDatabase.stateDao(),
            ownPackage = context.packageName,
            aggregates = mirrorAggregates,
            database = mirrorDatabase,
            outbox = outbox,
            onLocalWrite = {
                writeEpoch.bump()
                changeTime.mark()
            },
            trace = { android.util.Log.d("OpenVitalsPerf", it) },
        )
    }

    /** The medical records as the reader and writer see them, from the copy once a pull has filled it. */
    internal val medicalClient: MedicalRecordsClient = MirrorMedicalRecordsClient(
        source = HealthConnectMedicalRecordsClient(::source),
        database = mirrorDatabase,
        isCovered = { MirrorMedicalPull.isCovered(mirrorDatabase.stateDao()) },
    )

    internal val readerSupport = HealthConnectReaderSupport(
        clientProvider = { mirrorClient },
        sourceProvider = ::source,
        aggregates = mirrorAggregates,
        localFirst = true,
        diagnostics = diagnostics,
        rateLimitMessage = { retryAfterMillis ->
            context.getString(
                R.string.message_health_connect_rate_limited,
                retryAfterMinutes(retryAfterMillis),
            )
        },
        syncEnabled = { syncGate.isEnabled },
    )

    /** What the app wrote to the copy and Health Connect has not taken yet. */
    internal val outbox: MirrorOutbox by lazy { MirrorOutbox(mirrorDatabase, readerSupport, mirrorAggregates) }

    /** Built once: below Android 14 `getOrCreate` makes a new service-backed client on every call. */
    @Volatile
    private var cachedSource: HealthConnectClient? = null

    /** Health Connect itself. The app's record writes are counted where they all pass, in the copy. */
    internal fun source(): HealthConnectClient =
        cachedSource ?: HealthConnectClient.getOrCreate(context).also { cachedSource = it }
}
