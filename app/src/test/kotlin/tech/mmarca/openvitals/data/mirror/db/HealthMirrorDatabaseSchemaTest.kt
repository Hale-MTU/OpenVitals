package tech.mmarca.openvitals.data.mirror.db

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The copy is migrated, never dropped, and a migration can only be tested against a version whose
 * schema was kept. So the schema of every version is committed, starting with this one.
 */
class HealthMirrorDatabaseSchemaTest {

    @Test
    fun `the schema of the current version is committed`() {
        val file = File("schemas/${HealthMirrorDatabase::class.java.name}/${HealthMirrorDatabase.VERSION}.json")

        assertTrue("Build once and commit ${file.path}", file.isFile)
        val version = Json.parseToJsonElement(file.readText()).jsonObject
            .getValue("database").jsonObject
            .getValue("version").jsonPrimitive.int
        assertEquals(HealthMirrorDatabase.VERSION, version)
    }
}
