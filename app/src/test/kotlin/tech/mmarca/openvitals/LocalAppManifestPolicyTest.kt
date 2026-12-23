package tech.mmarca.openvitals

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase
import tech.mmarca.openvitals.features.activity.WorkoutAutoExportPreferencesName
import tech.mmarca.openvitals.features.manualentry.activity.recording.FinishedRecordingSamplesFileName
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecordingPreferencesName
import tech.mmarca.openvitals.features.manualentry.activity.recording.RecordingRoutePointsFileName
import tech.mmarca.openvitals.sharing.contract.DataSharingGroup

class LocalAppManifestPolicyTest {

    @Test
    fun `local app removes inherited network access`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val permissionTags = manifestTags(manifest, "uses-permission")
        val featureTags = manifestTags(manifest, "uses-feature")

        listOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE",
        ).forEach { permission ->
            assertTrue(
                "$permission must be removed from inherited manifests.",
                permissionTags.any { it.names(permission) && it.removesNode() },
            )
            assertFalse(
                "$permission must not be requested directly.",
                permissionTags.any { it.names(permission) && !it.removesNode() },
            )
        }

        assertTrue(
            "android.hardware.wifi must be removed from inherited manifests.",
            featureTags.any { it.names("android.hardware.wifi") && it.removesNode() },
        )
    }

    @Test
    fun `legacy Bluetooth permissions are declared for Android 11 and older`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val permissionTags = manifestTags(manifest, "uses-permission")

        listOf(
            "android.permission.BLUETOOTH",
            "android.permission.BLUETOOTH_ADMIN",
        ).forEach { permission ->
            assertTrue(
                "$permission must be declared with maxSdkVersion 30, or Bluetooth throws below API 31.",
                permissionTags.any { it.names(permission) && it.contains("""android:maxSdkVersion="30"""") },
            )
        }
    }

    @Test
    fun `no intent filter accepts a file link`() {
        // Another app chooses the link. A file:// one can name a file in our own private storage.
        val manifest = File("src/main/AndroidManifest.xml").readText()

        assertFalse(Regex("""android:scheme\s*=\s*"file"""").containsMatchIn(manifest))
    }

    @Test
    fun `text-to-speech engines are visible to the recording's voice`() {
        // From Android 11 an engine the manifest does not ask for is hidden, and TextToSpeech
        // starts nothing. The Kotlin app shipped without the query in 2.5.0, and every voice
        // announcement and cue was silent from then on.
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val queries = manifest.substringAfter("<queries>").substringBefore("</queries>")

        assertTrue(
            "<queries> must hold an intent with action android.intent.action.TTS_SERVICE.",
            manifestTags(queries, "action").any { it.names("android.intent.action.TTS_SERVICE") },
        )
    }

    @Test
    fun `the diagnostic files stay behind when the phone is transferred`() {
        // allowBackup="false" does not cover a device-to-device transfer from Android 12 on.
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val transfer = rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")

        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        listOf("crash_reports/", "import_reports/", "device_sync/").forEach { directory ->
            assertTrue(
                "$directory must be excluded from device transfer.",
                transfer.contains("""<exclude domain="file" path="$directory" />"""),
            )
        }
    }

    @Test
    fun `recording drafts and save checkpoints stay behind when the phone is transferred`() {
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val transfer = rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        assertTrue(transfer.contains("""<exclude domain="sharedpref" path="$RecordingPreferencesName.xml" />"""))
        for (file in listOf(RecordingRoutePointsFileName, FinishedRecordingSamplesFileName)) {
            assertTrue(transfer.contains("""<exclude domain="file" path="$file" />"""))
        }
    }

    @Test
    fun `the automatic workout export stays behind when the phone is transferred`() {
        // Its folder access is this phone's: on another one the switch would be on and every export fail.
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val transfer = rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        assertTrue(transfer.contains("""<exclude domain="sharedpref" path="$WorkoutAutoExportPreferencesName.xml" />"""))
    }

    @Test
    fun `the local copy of Health Connect stays behind when the phone is transferred`() {
        // Its ids and change tokens belong to this phone's Health Connect. SQLite keeps the
        // database in up to three files beside the main one, and each is a path of its own.
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val transfer = rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>")

        listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
            val file = HealthMirrorDatabase.FILE_NAME + suffix
            assertTrue(
                "$file must be excluded from device transfer.",
                transfer.contains("""<exclude domain="database" path="$file" />"""),
            )
        }
    }

    @Test
    fun `every data sharing group has a dangerous permission and a path-permission`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val permissions = manifestTags(manifest, "permission")
        val pathPermissions = manifestTags(manifest, "path-permission")

        DataSharingGroup.entries.forEach { group ->
            val name = "\${applicationId}.permission.READ_${group.name}"
            assertTrue(
                "$name must be declared with protectionLevel dangerous.",
                permissions.any { it.names(name) && it.contains("""android:protectionLevel="dangerous"""") },
            )
            assertTrue(
                "/${group.path} must need $name.",
                pathPermissions.any {
                    it.contains("""android:pathPrefix="/${group.path}"""") &&
                        it.contains("""android:readPermission="$name"""")
                },
            )
        }
        assertEquals(
            "Each group needs exactly one path-permission.",
            DataSharingGroup.entries.size,
            pathPermissions.size,
        )
    }

    @Test
    fun `the data sharing provider refuses other apps' writes`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val provider = manifestTags(manifest, "provider").single { it.contains(".sharing.DataSharingProvider") }
        val writePermission = "\${applicationId}.permission.WRITE_DATA"

        assertTrue(provider.contains("""android:writePermission="$writePermission""""))
        assertTrue(
            "$writePermission must be signature-level.",
            manifestTags(manifest, "permission").any {
                it.names(writePermission) && it.contains("""android:protectionLevel="signature"""")
            },
        )
        assertTrue(provider.contains("""android:grantUriPermissions="false""""))
    }

    private fun manifestTags(manifest: String, tagName: String): List<String> =
        Regex("""<$tagName\b[^>]*>""").findAll(manifest).map { it.value }.toList()

    private fun String.names(value: String): Boolean =
        contains("""android:name="$value"""")

    private fun String.removesNode(): Boolean =
        contains("""tools:node="remove"""")
}
