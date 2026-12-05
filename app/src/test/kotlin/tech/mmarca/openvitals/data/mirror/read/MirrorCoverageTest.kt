package tech.mmarca.openvitals.data.mirror.read

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.db.MirrorStateDao
import tech.mmarca.openvitals.data.mirror.db.MirrorTypeStateEntity
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase

/** Real time, not test time: Room tells its observers from its own coroutines. */
class MirrorCoverageTest {

    private val database = openMirrorTestDatabase()
    private var loads = 0
    private val states = object : MirrorStateDao by database.stateDao() {
        override suspend fun typeStates(): List<MirrorTypeStateEntity> {
            loads++
            return database.stateDao().typeStates()
        }
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `the coverage is read once, and again after the table changes`() = runBlocking {
        database.stateDao().putTypeState(MirrorTypeStateEntity(type = 1, coveredFromMillis = 500L, complete = false))
        val coverage = MirrorCoverage(states, database)

        assertThat(coverage.typeState(1)?.coveredFromMillis).isEqualTo(500L)
        assertThat(coverage.typeState(1)?.coveredFromMillis).isEqualTo(500L)
        assertThat(coverage.typeState(2)).isNull()
        assertThat(loads).isEqualTo(1)

        database.stateDao().putTypeState(MirrorTypeStateEntity(type = 1, coveredFromMillis = 100L, complete = true))

        assertThat(eventually { coverage.typeState(1)?.complete == true }).isTrue()
        assertThat(coverage.typeState(1)?.coveredFromMillis).isEqualTo(100L)
    }

    @Test
    fun `without a database to watch, every call asks SQL`() = runBlocking {
        database.stateDao().putTypeState(MirrorTypeStateEntity(type = 1, coveredFromMillis = 500L, complete = false))
        val coverage = MirrorCoverage(database.stateDao(), database = null)
        coverage.typeState(1)

        database.stateDao().putTypeState(MirrorTypeStateEntity(type = 1, coveredFromMillis = 100L, complete = true))

        assertThat(coverage.typeState(1)?.complete).isTrue()
    }

    private suspend fun eventually(check: suspend () -> Boolean): Boolean {
        repeat(200) {
            if (check()) return true
            delay(10)
        }
        return check()
    }
}
