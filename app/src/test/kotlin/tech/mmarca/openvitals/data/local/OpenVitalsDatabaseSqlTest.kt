package tech.mmarca.openvitals.data.local

import androidx.room.useReaderConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import tech.mmarca.openvitals.data.local.beverage.BeverageEntity

class OpenVitalsDatabaseSqlTest {

    @Test
    fun `the database opens on a real SQLite and a DAO round-trips`() = runTest {
        val db = openOpenVitalsTestDatabase()
        try {
            val dao = db.beverageDao()
            dao.insertAll(
                listOf(
                    BeverageEntity(
                        id = "tea", name = "Tea", category = null, volumeMilliliters = 250.0, hydrationMultiplier = 1.0,
                        isPreloaded = false, isDeleted = false, sortOrder = 0, updatedAtMillis = 5,
                    ),
                ),
            )

            assertThat(dao.beverageById("tea")?.volumeMilliliters).isEqualTo(250.0)
        } finally {
            db.close()
        }
    }

    @Test
    fun `migration 22 to 23 turns a drink's nutrient columns into rows and leaves the table as Room builds it`() = runTest {
        val connection = BundledSQLiteDriver().open(":memory:")
        try {
            val legacy = mockk<SupportSQLiteDatabase> {
                every { execSQL(any<String>()) } answers { connection.execSQL(firstArg()) }
            }
            // The table as version 22 has it, nutrient columns included.
            OpenVitalsDatabase.MIGRATION_1_3.migrate(legacy)
            connection.execSQL(
                "INSERT INTO `beverages` (`id`, `name`, `category`, `volume_milliliters`, `hydration_multiplier`, " +
                    "`is_preloaded`, `is_deleted`, `sort_order`, `energy_kcal`, `sugar_grams`, `calcium_grams`, " +
                    "`caffeine_grams`, `updated_at_millis`) " +
                    "VALUES ('latte', 'Latte', 'COFFEE', 300.0, 0.9, 0, 1, 4, 120.0, 0.0, NULL, 0.08, 77)",
            )
            connection.execSQL(
                "INSERT INTO `beverages` (`id`, `name`, `category`, `volume_milliliters`, `hydration_multiplier`, " +
                    "`is_preloaded`, `is_deleted`, `sort_order`) " +
                    "VALUES ('openvitals-still-water', 'Still water', 'WATER', 100.0, 1.0, 1, 0, 0)",
            )

            OpenVitalsDatabase.MIGRATION_22_23.migrate(legacy)

            // A zero and a null were never a value; the rest each get a row.
            assertThat(connection.rows("SELECT * FROM `beverage_nutrients` ORDER BY `nutrient`"))
                .containsExactly("latte|CAFFEINE|0.08", "latte|ENERGY|120.0")
                .inOrder()
            assertThat(connection.rows("SELECT * FROM `beverages` ORDER BY `id`"))
                .containsExactly(
                    "latte|Latte|COFFEE|300.0|0.9|0|1|4|77",
                    "openvitals-still-water|Still water|WATER|100.0|1.0|1|0|0|0",
                )
                .inOrder()
            val room = openOpenVitalsTestDatabase()
            try {
                for (table in listOf("beverages", "beverage_nutrients")) {
                    val built = room.useReaderConnection { transactor ->
                        transactor.usePrepared("PRAGMA table_info(`$table`)") { it.rows().sorted() }
                    }
                    assertThat(connection.rows("PRAGMA table_info(`$table`)").sorted()).isEqualTo(built)
                }
            } finally {
                room.close()
            }
        } finally {
            connection.close()
        }
    }

    private fun SQLiteConnection.rows(sql: String): List<String> = prepare(sql).use { it.rows() }

    private fun SQLiteStatement.rows(): List<String> = buildList {
        while (step()) {
            add((0 until getColumnCount()).joinToString("|") { if (isNull(it)) "null" else getText(it) })
        }
    }
}
