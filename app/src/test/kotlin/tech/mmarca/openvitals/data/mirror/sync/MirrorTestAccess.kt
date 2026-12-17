package tech.mmarca.openvitals.data.mirror.sync

import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType
import tech.mmarca.openvitals.domain.model.MedicalCategory

/** Everything granted and visible unless a test says otherwise. */
internal class MirrorTestAccess : MirrorAccess {
    var enabled = true
    var otherApps = true
    var routes = true
    var readable: Set<MirrorRecordType> = MirrorRecordType.entries.toSet()
    var history = true
    var medical = true
    var medicalReadable: Set<MedicalCategory> = MedicalCategory.entries.toSet()
    var medicalWrite = true

    override val ownPackage = "tech.mmarca.openvitals"
    override fun enabled() = enabled
    override suspend fun readsOtherAppsDataNow() = otherApps
    override suspend fun readsOtherAppsRoutesNow() = routes
    override suspend fun readableTypes() = readable
    override suspend fun historyReadGranted() = history
    override fun medicalAvailable() = medical
    override suspend fun readableMedicalCategories() = medicalReadable
    override suspend fun medicalWriteGranted() = medicalWrite
}
