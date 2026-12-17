package tech.mmarca.openvitals.data.mirror.sync

import android.content.Context
import androidx.health.connect.client.permission.HealthPermission
import dagger.hilt.android.qualifiers.ApplicationContext
import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.healthconnect.HealthConnectManager
import tech.mmarca.openvitals.healthconnect.MedicalCategoryMapping
import tech.mmarca.openvitals.healthconnect.HealthConnectSyncGate
import javax.inject.Inject

/** What the pull engine needs to know before it reads: what it may read, and whether to read now. */
internal interface MirrorAccess {
    /** This app's package: its own records stay when a read grant is taken back. */
    val ownPackage: String

    /** False while the user has paused Health Connect in the app. */
    fun enabled(): Boolean

    /**
     * False when a read now would see this app's records only: in the background without the
     * background-read grant. A pull then would delete every other app's records from the copy.
     */
    suspend fun readsOtherAppsDataNow(): Boolean

    /**
     * True when a read now would carry the routes other apps wrote: on screen, with the route grant.
     * The background-read grant does not cover routes.
     */
    suspend fun readsOtherAppsRoutesNow(): Boolean

    /** The record types the app holds the read grant for. */
    suspend fun readableTypes(): Set<MirrorRecordType>

    /** Whether the app may read further back than Health Connect's first thirty days. */
    suspend fun historyReadGranted(): Boolean

    /** Whether this Health Connect holds medical records at all. */
    fun medicalAvailable(): Boolean

    /** The medical categories the app holds the read grant for. */
    suspend fun readableMedicalCategories(): Set<MedicalCategory>

    /** The medical write grant, which also lets the app read its own medical records. */
    suspend fun medicalWriteGranted(): Boolean
}

internal class HealthConnectMirrorAccess @Inject constructor(
    @param:ApplicationContext context: Context,
    private val manager: HealthConnectManager,
    private val syncGate: HealthConnectSyncGate,
) : MirrorAccess {

    override val ownPackage: String = context.packageName

    override fun enabled(): Boolean = syncGate.isEnabled

    override suspend fun readsOtherAppsDataNow(): Boolean = manager.readsOtherAppsDataNow()

    override suspend fun readsOtherAppsRoutesNow(): Boolean = manager.readsOtherAppsRoutesNow()

    override suspend fun readableTypes(): Set<MirrorRecordType> {
        val granted = manager.grantedPermissions()
        return MirrorRecordType.entries
            .filter { HealthPermission.getReadPermission(it.recordClass) in granted }
            .toSet()
    }

    override suspend fun historyReadGranted(): Boolean =
        HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in manager.grantedPermissions()

    override fun medicalAvailable(): Boolean = manager.isMedicalRecordsAvailable()

    override suspend fun readableMedicalCategories(): Set<MedicalCategory> {
        val granted = manager.grantedPermissions()
        return MedicalCategory.entries.filterTo(mutableSetOf()) { MedicalCategoryMapping.readPermission(it) in granted }
    }

    override suspend fun medicalWriteGranted(): Boolean =
        MedicalCategoryMapping.WRITE_PERMISSION in manager.grantedPermissions()
}
