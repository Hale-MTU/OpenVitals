package tech.mmarca.openvitals.data.mirror.sync

import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.healthconnect.HealthConnectAccess
import tech.mmarca.openvitals.healthconnect.HealthConnectMedicalRecordsClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one pull engine of the process. Everything that wants the copy brought level with Health
 * Connect asks here; two asks at once share one pull.
 */
@Singleton
class MirrorSync @Inject internal constructor(
    database: HealthMirrorDatabase,
    access: HealthConnectAccess,
    mirrorAccess: HealthConnectMirrorAccess,
) {
    private val engine = MirrorPullEngine(
        database = database,
        support = access.readerSupport,
        access = mirrorAccess,
        aggregates = access.mirrorAggregates,
        medical = MirrorMedicalPull(
            database = database,
            support = access.readerSupport,
            source = HealthConnectMedicalRecordsClient(access::source),
            access = mirrorAccess,
        ),
    )

    internal suspend fun pull(): MirrorPullResult = engine.pull()

    /** When the last pull ended, in epoch millis, or null before the first. */
    suspend fun lastPullMillis(): Long? = engine.lastPullMillis()
}
