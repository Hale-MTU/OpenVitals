package tech.mmarca.openvitals.data.mirror.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.immediateTransaction
import androidx.room.migration.Migration
import androidx.room.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.execSQL

/**
 * The local copy of Health Connect: one row for every record the app may read.
 *
 * It is a database of its own, apart from `OpenVitalsDatabase`, for three reasons. It can be
 * rebuilt from Health Connect, so it stays out of a transfer to a new phone, where the ids and
 * change tokens in it would mean nothing. It is large, and nothing opens it until something reads
 * a record. And its schema follows Health Connect's types, not the app's features.
 *
 * It is migrated, never dropped: a row may be a record written in the app that Health Connect has
 * not been given yet.
 */
@Database(
    entities = [
        MirrorRecordEntity::class,
        MirrorTypeStateEntity::class,
        MirrorChangeTokenEntity::class,
        MirrorMetaEntity::class,
        MirrorAggregateBucketEntity::class,
        MirrorMedicalSourceEntity::class,
        MirrorMedicalResourceEntity::class,
        MirrorTombstoneEntity::class,
        MirrorHeartRateMinuteEntity::class,
        MirrorHeartRateDirtyEntity::class,
    ],
    version = HealthMirrorDatabase.VERSION,
    exportSchema = true,
)
abstract class HealthMirrorDatabase : RoomDatabase() {

    abstract fun recordDao(): MirrorRecordDao

    abstract fun stateDao(): MirrorStateDao

    abstract fun aggregateDao(): MirrorAggregateDao

    abstract fun medicalDao(): MirrorMedicalDao

    abstract fun outboxDao(): MirrorOutboxDao

    abstract fun heartRateDao(): MirrorHeartRateDao

    companion object {
        const val VERSION = 3

        /** The file name. `data_extraction_rules.xml` keeps it out of a phone transfer by this name. */
        const val FILE_NAME = "health_mirror.db"

        /**
         * Heart rate by the minute. The table starts empty and the whole of time is marked to be
         * built, which happens in steps after the next pulls; until a span is built, its
         * statistics are asked as before.
         */
        val MIGRATION_1_2: Migration = StatementsMigration(
            1,
            2,
            "CREATE TABLE IF NOT EXISTS `mirror_heart_rate_minutes` (`minute_millis` INTEGER NOT NULL, " +
                "`origin_package` TEXT NOT NULL, `count` INTEGER NOT NULL, `sum` INTEGER NOT NULL, " +
                "`min` INTEGER NOT NULL, `max` INTEGER NOT NULL, PRIMARY KEY(`minute_millis`, `origin_package`))",
            "CREATE TABLE IF NOT EXISTS `mirror_heart_rate_dirty` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`from_millis` INTEGER NOT NULL, `to_millis` INTEGER NOT NULL)",
            "INSERT INTO `mirror_heart_rate_dirty` (`from_millis`, `to_millis`) " +
                "VALUES (${Long.MIN_VALUE}, ${Long.MAX_VALUE})",
        )

        /**
         * The same tables. Version 2 left the days of the first copy step out of the heart rate
         * minutes, with nothing waiting there to be built, so all of them are built again.
         */
        val MIGRATION_2_3: Migration = StatementsMigration(
            2,
            3,
            "DELETE FROM `mirror_heart_rate_dirty`",
            "INSERT INTO `mirror_heart_rate_dirty` (`from_millis`, `to_millis`) " +
                "VALUES (${Long.MIN_VALUE}, ${Long.MAX_VALUE})",
        )

        /** Every migration, in order; the database builder takes them all. */
        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
    }
}

/**
 * A migration that runs [statements], on the framework's SQLite (the app's) and on a driver's
 * (the JVM tests'). Room calls one or the other depending on how the database was opened.
 */
private class StatementsMigration(
    from: Int,
    to: Int,
    private vararg val statements: String,
) : Migration(from, to) {
    override fun migrate(db: SupportSQLiteDatabase) {
        statements.forEach(db::execSQL)
    }

    override fun migrate(connection: SQLiteConnection) {
        statements.forEach(connection::execSQL)
    }
}

/**
 * Runs [block] in one write transaction. Every DAO call inside it uses the transaction's
 * connection. This is Room's connection API, not `withTransaction`, which hops through the main
 * thread's looper to set itself up.
 */
internal suspend fun <R> HealthMirrorDatabase.inTransaction(block: suspend () -> R): R =
    useWriterConnection { transactor -> transactor.immediateTransaction { block() } }
