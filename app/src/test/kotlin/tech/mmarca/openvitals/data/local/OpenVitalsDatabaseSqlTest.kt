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
import tech.mmarca.openvitals.data.local.heartratecache.HeartRateDayEntity

class OpenVitalsDatabaseSqlTest {

    @Test
    fun `the database opens on a real SQLite and a DAO round-trips`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(mockk<Context>(relaxed = true), OpenVitalsDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .build()
        try {
            val dao = db.heartRateDayCacheDao()
            dao.upsert(listOf(HeartRateDayEntity(epochDay = 20_000, signature = "s", averageBpm = 61.5)))

            assertThat(dao.daysBetween(19_999, 20_001).single().averageBpm).isEqualTo(61.5)
        } finally {
            db.close()
        }
    }
}
