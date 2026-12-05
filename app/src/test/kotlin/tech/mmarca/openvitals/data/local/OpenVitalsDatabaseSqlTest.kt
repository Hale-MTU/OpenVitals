package tech.mmarca.openvitals.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import tech.mmarca.openvitals.data.local.beverage.BeverageEntity

class OpenVitalsDatabaseSqlTest {

    @Test
    fun `the database opens on a real SQLite and a DAO round-trips`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(mockk<Context>(relaxed = true), OpenVitalsDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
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
}
