package tech.mmarca.openvitals.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Four of these tables hold the only copy of user data, and no test ran the migrations
 * against the schema Room checks at start-up. This replays every migration's statements and
 * compares the tables they leave with the schema Room exported. That works because the
 * migrations only create, drop and rename tables; what a migration does to the rows is
 * tested on a real SQLite in [OpenVitalsDatabaseSqlTest].
 */
class OpenVitalsDatabaseSchemaTest {

    private val schemaDir = File("schemas/${OpenVitalsDatabase::class.java.name}")

    @Test
    fun `the schema of the current version is committed`() {
        val file = File(schemaDir, "${OpenVitalsDatabase.VERSION}.json")

        assertTrue("Build once and commit ${file.path}", file.isFile)
        assertEquals(OpenVitalsDatabase.VERSION, exportedDatabase(file).getValue("version").jsonPrimitive.int)
    }

    @Test
    fun `every shipped version can reach the current one, one way only`() {
        val migrations = OpenVitalsDatabase.ALL_MIGRATIONS
        val starts = migrations.map { it.startVersion }

        assertEquals("two migrations start at the same version", starts.distinct(), starts)
        for (start in starts) {
            var version = start
            while (version != OpenVitalsDatabase.VERSION) {
                val next = migrations.firstOrNull { it.startVersion == version }
                assertTrue("no migration leaves version $version", next != null)
                assertTrue("migration $version goes backwards", next!!.endVersion > version)
                version = next.endVersion
            }
        }
    }

    @Test
    fun `migrating from the first version leaves the tables Room expects`() {
        for (start in listOf(1, 2)) {
            val tables = replayMigrationsFrom(start).tables
            val expected = exportedDatabase(File(schemaDir, "${OpenVitalsDatabase.VERSION}.json"))
                .getValue("entities").jsonArray
                .associate { entity ->
                    val name = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                    val sql = entity.jsonObject.getValue("createSql").jsonPrimitive.content
                    name to sql.replace("\${TABLE_NAME}", name).normalized()
                }

            assertEquals("tables after migrating from version $start", expected.keys, tables.keys)
            for ((name, sql) in expected) {
                assertEquals("table $name after migrating from version $start", sql, tables.getValue(name))
            }
        }
    }

    /**
     * Room checks a table's indices when it opens the database, and a fresh install gets them from
     * Room itself. Only a device that came through the migrations can lack one, and it would fail
     * at start-up, so the two are compared here.
     */
    @Test
    fun `migrating from the first version leaves the indices Room expects`() {
        val expected = exportedDatabase(File(schemaDir, "${OpenVitalsDatabase.VERSION}.json"))
            .getValue("entities").jsonArray
            .flatMap { entity ->
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                entity.jsonObject["indices"]?.jsonArray.orEmpty().map { index ->
                    index.jsonObject.getValue("name").jsonPrimitive.content to
                        index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table).normalized()
                }
            }
            .toMap()

        for (start in listOf(1, 2)) {
            assertEquals("indices after migrating from version $start", expected, replayMigrationsFrom(start).indices)
        }
    }

    @Test
    fun `migration 16 to 17 adds the journal columns a device lacks and leaves present ones alone`() {
        fun columnsAddedWhenTableHas(vararg present: String): List<String> {
            val statements = mutableListOf<String>()
            val db = mockk<SupportSQLiteDatabase>(relaxed = true)
            every { db.execSQL(any()) } answers { statements += firstArg<String>() }
            every { db.query(any<String>()) } answers {
                val cursor = mockk<android.database.Cursor>(relaxed = true)
                var row = -1
                every { cursor.getColumnIndex("name") } returns 0
                every { cursor.moveToNext() } answers { ++row < present.size }
                every { cursor.getString(0) } answers { present[row] }
                cursor
            }
            OpenVitalsDatabase.MIGRATION_16_17.migrate(db)
            return statements.filter { it.startsWith("ALTER TABLE") }
        }

        assertEquals(4, columnsAddedWhenTableHas("date", "cervical_sensation").size)
        assertEquals(
            listOf("ALTER TABLE `cycle_journal_entries` ADD COLUMN `desire` INTEGER"),
            columnsAddedWhenTableHas("cervix_opening", "cervix_firmness", "cervix_position"),
        )
        assertTrue(columnsAddedWhenTableHas("cervix_opening", "cervix_firmness", "cervix_position", "desire").isEmpty())
    }

    /** What a chain of migrations leaves: each table's CREATE statement, and each index's, by name. */
    private class Replayed(val tables: Map<String, String>, val indices: Map<String, String>)

    /**
     * Runs the chain from [start] on a database that only records. An index goes with its table
     * when that is dropped, and follows it when it is renamed.
     */
    private fun replayMigrationsFrom(start: Int): Replayed {
        val tables = linkedMapOf<String, String>()
        val indices = linkedMapOf<String, String>()
        val indexTables = mutableMapOf<String, String>()
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        every { db.execSQL(any()) } answers {
            val sql = firstArg<String>().normalized()
            CreateTable.find(sql)?.let { tables[it.groupValues[1]] = sql }
            CreateIndex.find(sql)?.let {
                indices[it.groupValues[1]] = sql
                indexTables[it.groupValues[1]] = it.groupValues[2]
            }
            DropIndex.find(sql)?.let { indices.remove(it.groupValues[1]) }
            DropTable.find(sql)?.let { dropped ->
                tables.remove(dropped.groupValues[1])
                indexTables.filterValues { it == dropped.groupValues[1] }.keys.forEach(indices::remove)
            }
            RenameTable.find(sql)?.let { renamed ->
                val (from, to) = renamed.destructured
                tables.remove(from)?.let { tables[to] = it.replaceFirst("`$from`", "`$to`") }
                indexTables.filterValues { it == from }.keys.forEach { index ->
                    indexTables[index] = to
                    indices[index] = indices.getValue(index).replaceFirst(" ON `$from`", " ON `$to`")
                }
            }
            Unit
        }
        var version = start
        while (version != OpenVitalsDatabase.VERSION) {
            val migration = OpenVitalsDatabase.ALL_MIGRATIONS.first { it.startVersion == version }
            migration.migrate(db)
            version = migration.endVersion
        }
        return Replayed(tables, indices)
    }

    private fun exportedDatabase(file: File) =
        Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject

    /** One spacing for hand-written and generated SQL. */
    private fun String.normalized(): String =
        trim().replace(Regex("\\s+"), " ").replace("( ", "(").replace(" )", ")").replace(" ,", ",")

    private companion object {
        val CreateTable = Regex("^CREATE TABLE IF NOT EXISTS `([^`]+)`")
        val DropTable = Regex("^DROP TABLE IF EXISTS `([^`]+)`")
        val CreateIndex = Regex("^CREATE (?:UNIQUE )?INDEX IF NOT EXISTS `([^`]+)` ON `([^`]+)`")
        val DropIndex = Regex("^DROP INDEX IF EXISTS `([^`]+)`")
        val RenameTable = Regex("^ALTER TABLE `([^`]+)` RENAME TO `([^`]+)`")
    }
}
