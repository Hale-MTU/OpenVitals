package tech.mmarca.openvitals.features.devicesync

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import tech.mmarca.openvitals.data.local.beverage.BeverageStore
import tech.mmarca.openvitals.data.local.food.FoodDao
import tech.mmarca.openvitals.data.local.medical.MedicalDocumentDao
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.data.repository.ActivityMarkerRepository
import tech.mmarca.openvitals.data.repository.AppleHealthImportRepository
import tech.mmarca.openvitals.data.repository.CoMapsNavigationRepositoryImpl
import tech.mmarca.openvitals.data.repository.MedicalDocumentsDirectory
import tech.mmarca.openvitals.data.repository.SyncedRecordOriginRepository
import tech.mmarca.openvitals.data.repository.contract.CycleJournalRepository
import tech.mmarca.openvitals.data.repository.contract.CyclePreferences
import tech.mmarca.openvitals.data.repository.contract.MedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.MedicationRepository
import tech.mmarca.openvitals.data.repository.contract.VisitReminderRepository
import tech.mmarca.openvitals.data.repository.contract.PillIntakeRepository
import tech.mmarca.openvitals.data.repository.contract.SleepNoteRepository
import tech.mmarca.openvitals.features.activity.elevation.ElevationTileRepository
import tech.mmarca.openvitals.features.activity.maps.OfflineMapRepository
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRecordStore
import tech.mmarca.openvitals.features.devicesync.store.ActivityExtrasSyncStore
import tech.mmarca.openvitals.features.devicesync.store.ActivityExtrasSyncTypes
import tech.mmarca.openvitals.features.devicesync.store.CatalogSyncStore
import tech.mmarca.openvitals.features.devicesync.store.CatalogSyncTypes
import tech.mmarca.openvitals.features.devicesync.store.CompositeSyncStore
import tech.mmarca.openvitals.features.devicesync.store.CycleJournalSyncStore
import tech.mmarca.openvitals.features.devicesync.store.CycleJournalSyncTypes
import tech.mmarca.openvitals.features.devicesync.store.ElevationTileFileKind
import tech.mmarca.openvitals.features.devicesync.store.FileSyncStore
import tech.mmarca.openvitals.features.devicesync.store.FileSyncTypes
import tech.mmarca.openvitals.features.devicesync.store.HealthConnectSyncStore
import tech.mmarca.openvitals.features.devicesync.store.MedicalDocumentFileKind
import tech.mmarca.openvitals.features.devicesync.store.MedicalRecordsSyncStore
import tech.mmarca.openvitals.features.devicesync.store.MedicalRecordsSyncTypes
import tech.mmarca.openvitals.features.devicesync.store.MedicationSyncStore
import tech.mmarca.openvitals.features.devicesync.store.MedicationSyncTypes
import tech.mmarca.openvitals.features.devicesync.store.OfflineMapFileKind
import tech.mmarca.openvitals.features.devicesync.store.SleepNoteSyncStore
import tech.mmarca.openvitals.features.devicesync.store.SleepNoteSyncTypes
import tech.mmarca.openvitals.features.devicesync.store.SyncFileKind
import tech.mmarca.openvitals.features.devicesync.store.VisitReminderSyncStore
import tech.mmarca.openvitals.features.devicesync.store.VisitReminderSyncTypes
import tech.mmarca.openvitals.healthconnect.HealthConnectManager

/** The stores of one session: the one records go through, and the two a report asks afterwards. */
class DeviceSyncStoreSet(
    val all: SyncRecordStore,
    val medical: MedicalRecordsSyncStore,
    val files: FileSyncStore,
)

/**
 * What this phone's grants allow. Sending needs a read; taking what arrives needs a write
 * too, and a read to know what is already here.
 */
class DeviceSyncTypeAccess(
    /** Types that can be read out: what a backup can hold. */
    val readable: Set<String>,
    /** Types that can be read and written: what a sync exchanges and a restore takes. */
    val readWrite: Set<String>,
)

/**
 * Everything the app can hand to another copy of itself, as one [SyncRecordStore] per data home.
 * Phone sync sends it over Bluetooth and a backup writes it to a file, so both carry the same
 * things and a new kind of data is added once, here.
 */
class DeviceSyncStores @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val healthConnectManager: HealthConnectManager,
    private val importRepository: AppleHealthImportRepository,
    private val originRepository: SyncedRecordOriginRepository,
    private val cycleJournalRepository: CycleJournalRepository,
    private val cyclePreferences: CyclePreferences,
    private val pillIntakeRepository: PillIntakeRepository,
    private val medicalRecords: MedicalRecordsRepository,
    private val medications: MedicationRepository,
    private val visitReminders: VisitReminderRepository,
    private val sleepNotes: SleepNoteRepository,
    private val beverageStore: BeverageStore,
    private val foodDao: FoodDao,
    private val mirrorDatabase: HealthMirrorDatabase,
    private val medicalDocuments: MedicalDocumentDao,
    private val offlineMaps: OfflineMapRepository,
    private val elevationTiles: ElevationTileRepository,
) {
    private val fileKinds: List<SyncFileKind> by lazy {
        listOf(
            MedicalDocumentFileKind(medicalDocuments, { File(context.filesDir, MedicalDocumentsDirectory) }, mirrorDatabase.medicalDao()),
            OfflineMapFileKind(offlineMaps),
            ElevationTileFileKind(elevationTiles),
        )
    }

    /**
     * The Health Connect permissions to ask for: read and write for every syncable type.
     * The receiving side must be able to write what arrives.
     */
    fun healthPermissionsToRequest(): Set<String> = buildSet {
        for ((type, suffix) in syncableTypePermissionSuffix) {
            when (type) {
                "MindfulnessSessionRecord" ->
                    if (!healthConnectManager.isMindfulnessSessionAvailable()) continue
                "PlannedExerciseSessionRecord" ->
                    if (!healthConnectManager.isPlannedExerciseAvailable()) continue
                "SkinTemperatureRecord" ->
                    if (!healthConnectManager.isSkinTemperatureAvailable()) continue
            }
            add(healthReadPermission(suffix))
            add(healthWritePermission(suffix))
        }
    }

    /**
     * What this phone may read, and what it may also write, or null when Health Connect could
     * not say. The journal, the sleep notes, the medications, the catalogs and the files are the
     * app's own and need no grant. A visit's reminder is the app's own too, but goes only where its visit can.
     */
    suspend fun typeAccess(): DeviceSyncTypeAccess? {
        val granted = runCatching { healthConnectManager.grantedPermissions() }.getOrNull() ?: return null
        val own = CycleJournalSyncTypes.all + SleepNoteSyncTypes.all + MedicationSyncTypes.all + CatalogSyncTypes.all +
            ActivityExtrasSyncTypes.all + FileSyncTypes.all
        val readable = syncableTypePermissionSuffix.filterValues { healthReadPermission(it) in granted }.keys
        val writable = syncableTypePermissionSuffix.filterValues { healthWritePermission(it) in granted }.keys
        val medical = medicalAccess()
        val medicalTypes = MedicalRecordsSyncTypes.all + VisitReminderSyncTypes.all
        return DeviceSyncTypeAccess(
            readable = readable + own + if (medical.readable) medicalTypes else emptyList(),
            readWrite = (readable intersect writable) + own + if (medical.readable && medical.writable) medicalTypes else emptyList(),
        )
    }

    /** The types this phone can both read and write: what a sync exchanges and a restore takes. */
    suspend fun availableTypes(): Set<String>? = typeAccess()?.readWrite

    /** Bytes of the files this phone holds. */
    suspend fun heldFileBytes(): Long =
        runCatching { fileKinds.sumOf { kind -> kind.held().sumOf { it.file.length() } } }.getOrDefault(0L)

    private class MedicalAccess(val readable: Boolean, val writable: Boolean)

    /**
     * Medical records are read with one readable category and written with write access.
     * Nothing here asks for them: the medical area does, the first time it opens.
     */
    private suspend fun medicalAccess(): MedicalAccess = try {
        val readable = medicalRecords.isAvailable() && medicalRecords.readableCategories().isNotEmpty()
        MedicalAccess(readable = readable, writable = readable && medicalRecords.canWrite())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MedicalAccess(readable = false, writable = false)
    }

    /** The stores for one session over `[windowStart, windowEnd]`. Not reusable: a file store waits once. */
    fun create(windowStart: Instant, windowEnd: Instant, rewriteExisting: Boolean): DeviceSyncStoreSet {
        val healthConnectStore = HealthConnectSyncStore(
            healthConnectManager = healthConnectManager,
            importRepository = importRepository,
            originRepository = originRepository,
            localPackageName = context.packageName,
            windowStart = windowStart,
            windowEnd = windowEnd,
            // Now in millis: above the version of any record an earlier sync wrote.
            rewriteVersion = if (rewriteExisting) System.currentTimeMillis() else null,
        )
        val journalStore = CycleJournalSyncStore(
            journal = cycleJournalRepository,
            preferences = cyclePreferences,
            pillIntakes = pillIntakeRepository,
            windowStart = windowStart,
            windowEnd = windowEnd,
        )
        val medicalStore = MedicalRecordsSyncStore(medicalRecords)
        val catalogStore = CatalogSyncStore(beverageStore, foodDao)
        val extrasStore = ActivityExtrasSyncStore(
            markers = context.getSharedPreferences(ActivityMarkerRepository.PreferencesName, Context.MODE_PRIVATE),
            markersPrefix = ActivityMarkerRepository.KeyPrefix,
            coMaps = context.getSharedPreferences(CoMapsNavigationRepositoryImpl.PreferencesName, Context.MODE_PRIVATE),
            coMapsPrefix = CoMapsNavigationRepositoryImpl.KeyPrefix,
            records = mirrorDatabase.recordDao(),
        )
        // Under device_sync/, which a phone transfer leaves behind.
        val fileStore = FileSyncStore(fileKinds, { File(context.filesDir, "device_sync/incoming") })
        // Files first, so the two inventories cross before anything else and neither phone waits
        // for the other's behind its records. Workouts before what is kept beside them: a marker is
        // filed under a workout that has arrived.
        val store = CompositeSyncStore(
            listOf(
                FileSyncTypes.all.toSet() to fileStore,
                syncableRecordTypes.toSet() to healthConnectStore,
                CycleJournalSyncTypes.all.toSet() to journalStore,
                SleepNoteSyncTypes.all.toSet() to SleepNoteSyncStore(sleepNotes, windowStart, windowEnd),
                MedicationSyncTypes.all.toSet() to MedicationSyncStore(medications, windowStart, windowEnd),
                MedicalRecordsSyncTypes.all.toSet() to medicalStore,
                // After the visits they are for, though a reminder waits for its visit either way.
                VisitReminderSyncTypes.all.toSet() to VisitReminderSyncStore(visitReminders),
                CatalogSyncTypes.all.toSet() to catalogStore,
                ActivityExtrasSyncTypes.all.toSet() to extrasStore,
            ),
        )
        return DeviceSyncStoreSet(all = store, medical = medicalStore, files = fileStore)
    }
}
