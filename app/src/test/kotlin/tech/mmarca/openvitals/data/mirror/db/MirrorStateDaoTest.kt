package tech.mmarca.openvitals.data.mirror.db

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase

class MirrorStateDaoTest {

    private val database = openMirrorTestDatabase()
    private val dao = database.stateDao()

    @After
    fun tearDown() = database.close()

    @Test
    fun `a type has no coverage until one is stored, and the newest replaces it`() = runTest {
        assertThat(dao.typeState(1)).isNull()

        dao.putTypeState(MirrorTypeStateEntity(type = 1, coveredFromMillis = 5_000, complete = false))
        dao.putTypeState(MirrorTypeStateEntity(type = 1, coveredFromMillis = 1_000, complete = true))

        val state = dao.typeState(1)!!
        assertThat(state.coveredFromMillis).isEqualTo(1_000)
        assertThat(state.complete).isTrue()
        assertThat(dao.typeStates()).hasSize(1)
    }

    @Test
    fun `a change token is kept per group and can be dropped`() = runTest {
        dao.putChangeToken(MirrorChangeTokenEntity("activity", "t1", "1,2", issuedMillis = 10))
        dao.putChangeToken(MirrorChangeTokenEntity("activity", "t2", "1,2", issuedMillis = 20))
        dao.putChangeToken(MirrorChangeTokenEntity("heart", "h1", "12", issuedMillis = 20))

        assertThat(dao.changeTokens().associate { it.groupKey to it.token })
            .containsExactly("activity", "t2", "heart", "h1")

        dao.deleteChangeToken("activity")

        assertThat(dao.changeTokens().map { it.groupKey }).containsExactly("heart")
    }

    @Test
    fun `a fact is read back, replaced and removed`() = runTest {
        assertThat(dao.meta("fingerprint")).isNull()

        dao.putMeta(MirrorMetaEntity("fingerprint", "a"))
        dao.putMeta(MirrorMetaEntity("fingerprint", "b"))
        assertThat(dao.meta("fingerprint")).isEqualTo("b")

        dao.deleteMeta("fingerprint")
        assertThat(dao.meta("fingerprint")).isNull()
    }
}
