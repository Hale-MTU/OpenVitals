package tech.mmarca.openvitals.data.repository

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import tech.mmarca.openvitals.core.performance.DefaultDispatcherProvider
import tech.mmarca.openvitals.core.performance.DispatcherProvider
import tech.mmarca.openvitals.data.local.sleep.SleepNoteDao
import tech.mmarca.openvitals.data.local.sleep.SleepNoteEntity
import tech.mmarca.openvitals.data.repository.contract.SleepNoteRepository
import tech.mmarca.openvitals.domain.model.SleepNote
import tech.mmarca.openvitals.domain.model.sleepNoteMove
import tech.mmarca.openvitals.domain.model.sleepNoteSave

@Singleton
class SleepNoteRepositoryImpl @Inject constructor(
    private val dao: SleepNoteDao,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
) : SleepNoteRepository {

    override fun changes(): Flow<Unit> = dao.observeEdits().drop(1).map { }

    override suspend fun notesBetween(start: Instant, end: Instant): List<SleepNote> =
        allBetween(start, end).filterNot { it.isRemoved }

    override suspend fun allBetween(start: Instant, end: Instant): List<SleepNote> = withContext(dispatchers.io) {
        dao.between(start.toEpochMilli(), end.toEpochMilli()).map { it.toNote() }
    }

    override suspend fun save(start: Instant, end: Instant, text: String, now: Instant) = withContext(dispatchers.io) {
        // A session with no length still covers its start.
        val stored = dao.between(start.toEpochMilli(), maxOf(end.toEpochMilli(), start.toEpochMilli() + 1))
        val rows = sleepNoteSave(stored.map { it.toNote() }, start, end, text, now)
        if (rows.isNotEmpty()) dao.replace(rows.map { it.toEntity() })
    }

    override suspend fun move(
        start: Instant,
        end: Instant,
        newStart: Instant,
        newEnd: Instant,
        now: Instant,
    ) = withContext(dispatchers.io) {
        val stored = dao.between(
            minOf(start, newStart).toEpochMilli(),
            maxOf(end, newEnd).toEpochMilli(),
        )
        val rows = sleepNoteMove(stored.map { it.toNote() }, start, end, newStart, newEnd, now)
        if (rows.isNotEmpty()) dao.replace(rows.map { it.toEntity() })
    }

    override suspend fun merge(note: SleepNote): Boolean = withContext(dispatchers.io) {
        val stored = dao.byAnchor(note.anchor.toEpochMilli())
        if (stored != null && note.updatedAt.toEpochMilli() <= stored.updatedAtMillis) return@withContext false
        dao.replace(listOf(note.toEntity()))
        true
    }
}

internal fun SleepNoteEntity.toNote(): SleepNote =
    SleepNote(anchor = Instant.ofEpochMilli(anchorMillis), text = text, updatedAt = Instant.ofEpochMilli(updatedAtMillis))

internal fun SleepNote.toEntity(): SleepNoteEntity =
    SleepNoteEntity(anchorMillis = anchor.toEpochMilli(), text = text, updatedAtMillis = updatedAt.toEpochMilli())
