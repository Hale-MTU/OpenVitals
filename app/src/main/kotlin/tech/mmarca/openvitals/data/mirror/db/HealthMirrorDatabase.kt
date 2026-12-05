package tech.mmarca.openvitals.data.mirror.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection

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

    companion object {
        const val VERSION = 1

        /** The file name. `data_extraction_rules.xml` keeps it out of a phone transfer by this name. */
        const val FILE_NAME = "health_mirror.db"
    }
}

/**
 * Runs [block] in one write transaction. Every DAO call inside it uses the transaction's
 * connection. This is Room's connection API, not `withTransaction`, which hops through the main
 * thread's looper to set itself up.
 */
internal suspend fun <R> HealthMirrorDatabase.inTransaction(block: suspend () -> R): R =
    useWriterConnection { transactor -> transactor.immediateTransaction { block() } }
