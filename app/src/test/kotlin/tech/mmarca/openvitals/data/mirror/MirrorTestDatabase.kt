package tech.mmarca.openvitals.data.mirror

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import tech.mmarca.openvitals.data.mirror.db.HealthMirrorDatabase

/**
 * The local copy on a real SQLite, in memory, for a JVM test. The schema and every query are the
 * ones the app runs; only the SQLite build differs (the desktop one, newer than a phone's).
 */
fun openMirrorTestDatabase(): HealthMirrorDatabase =
    Room.inMemoryDatabaseBuilder(mockk<Context>(relaxed = true), HealthMirrorDatabase::class.java)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .build()
