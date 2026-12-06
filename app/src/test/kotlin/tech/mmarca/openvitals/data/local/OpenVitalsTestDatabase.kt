package tech.mmarca.openvitals.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers

/**
 * The app's database on a real SQLite, in memory, for a JVM test. The schema and every query are
 * the ones the app runs; only the SQLite build differs (the desktop one, newer than a phone's).
 * Room's upsert needs Android's SQLite exception to fall back to an update, so a test writes
 * through the DAOs' replace inserts.
 */
fun openOpenVitalsTestDatabase(): OpenVitalsDatabase =
    Room.inMemoryDatabaseBuilder(mockk<Context>(relaxed = true), OpenVitalsDatabase::class.java)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .build()
