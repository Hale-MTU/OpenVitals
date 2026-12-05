package tech.mmarca.openvitals.data.mirror.read

import androidx.room.InvalidationTracker
import androidx.room.RoomDatabase
import tech.mmarca.openvitals.data.mirror.db.MirrorStateDao
import tech.mmarca.openvitals.data.mirror.db.MirrorTypeStateEntity
import java.util.concurrent.atomic.AtomicLong

/**
 * How far back each record type is copied (`mirror_type_state`, a row per type), held in memory.
 * Every read of the copy asks it before its first page; as a query of its own it doubled the
 * queries of a read that finds nothing, and a dashboard makes dozens of those at once.
 *
 * Room's invalidation tracker drops the snapshot after any write to the table, whoever makes it.
 * A load that a write overtook is not kept. Without a [database] to watch, every call asks SQL.
 */
internal class MirrorCoverage(
    private val states: MirrorStateDao,
    database: RoomDatabase?,
) {
    private val watched = database != null
    private val version = AtomicLong()

    @Volatile
    private var snapshot: Map<Int, MirrorTypeStateEntity>? = null

    init {
        database?.invalidationTracker?.addObserver(
            object : InvalidationTracker.Observer(Table) {
                override fun onInvalidated(tables: Set<String>) {
                    version.incrementAndGet()
                    snapshot = null
                }
            },
        )
    }

    suspend fun typeState(type: Int): MirrorTypeStateEntity? {
        if (!watched) return states.typeState(type)
        snapshot?.let { return it[type] }
        val seen = version.get()
        val loaded = states.typeStates().associateBy { it.type }
        if (version.get() == seen) snapshot = loaded
        return loaded[type]
    }

    private companion object {
        const val Table = "mirror_type_state"
    }
}
