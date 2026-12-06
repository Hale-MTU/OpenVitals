package tech.mmarca.openvitals.data.mirror.db

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import java.io.File

/**
 * A database left at an older version by the app, opened by this one: built from the committed
 * schema of that version, migrated by Room, and checked by Room against this version's tables.
 */
class HealthMirrorDatabaseMigrationTest {

    private val folder = File.createTempFile("mirror_migration", "").apply { delete(); mkdirs() }
    private val file = File(folder, HealthMirrorDatabase.FILE_NAME)

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    /** The database as version [version] of the app created it, empty. */
    private fun createAt(version: Int) {
        val schema = Json.parseToJsonElement(
            File("schemas/${HealthMirrorDatabase::class.java.name}/$version.json").readText(),
        ).jsonObject.getValue("database").jsonObject
        val statements = buildList {
            for (entity in schema.getValue("entities") as JsonArray) {
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                add(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                (entity.jsonObject["indices"] as? JsonArray).orEmpty().forEach { index ->
                    add(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            (schema.getValue("setupQueries") as JsonArray).forEach { add(it.jsonPrimitive.content) }
            add("PRAGMA user_version = $version")
        }
        BundledSQLiteDriver().open(file.path).use { connection -> statements.forEach(connection::execSQL) }
    }

    private fun execute(vararg statements: String) {
        BundledSQLiteDriver().open(file.path).use { connection -> statements.forEach(connection::execSQL) }
    }

    private fun open(): HealthMirrorDatabase {
        val context = mockk<Context>(relaxed = true) {
            every { getDatabasePath(any()) } answers { File(folder, firstArg<String>()) }
        }
        return Room.databaseBuilder(context, HealthMirrorDatabase::class.java, HealthMirrorDatabase.FILE_NAME)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .addMigrations(*HealthMirrorDatabase.ALL_MIGRATIONS)
            .build()
    }

    @Test
    fun `version 1 gains heart rate by the minute, empty and waiting to be built for all of time`() = runBlocking {
        createAt(1)

        val database = open()
        try {
            val waiting = database.heartRateDao().latestDirty()
            assertThat(waiting?.fromMillis).isEqualTo(Long.MIN_VALUE)
            assertThat(waiting?.toMillis).isEqualTo(Long.MAX_VALUE)
            assertThat(database.heartRateDao().buckets(0, Long.MAX_VALUE / 2, 60_000)).isEmpty()
            assertThat(database.recordDao().count()).isEqualTo(0L)
        } finally {
            database.close()
        }
    }

    @Test
    fun `version 2 gains heart rate by the day, added up from the minutes already built`() = runBlocking {
        createAt(2)
        val day = 20_000L * 86_400_000L
        execute(
            "INSERT INTO mirror_heart_rate_minutes VALUES (${day + 60_000}, 'watch', 60, 4200, 60, 80)",
            "INSERT INTO mirror_heart_rate_minutes VALUES (${day + 86_340_000}, 'watch', 30, 3000, 90, 120)",
            "INSERT INTO mirror_heart_rate_minutes VALUES (${day + 120_000}, 'phone', 2, 150, 70, 80)",
            "INSERT INTO mirror_heart_rate_minutes VALUES (${day + 86_400_000}, 'watch', 10, 500, 45, 55)",
        )

        val database = open()
        try {
            val dao = database.heartRateDao()
            val first = dao.daySpan(day, day + 86_400_000).single()
            assertThat(listOf(first.count, first.sum, first.min, first.max)).containsExactly(92L, 7350L, 60L, 120L).inOrder()
            assertThat(first.origins.split(',').toSet()).containsExactly("watch", "phone")
            val both = dao.daySpan(day, day + 2 * 86_400_000).single()
            assertThat(both.count).isEqualTo(102L)
            assertThat(both.min).isEqualTo(45L)
        } finally {
            database.close()
        }
    }
}
