package tech.mmarca.openvitals.data.local

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRouteData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.WorkoutRouteGapChoice

class WorkoutRouteGapStoreTest {
    private val clientId = "openvitals_activity_test"
    private val gap = RouteGap(Instant.EPOCH, Instant.EPOCH.plusSeconds(10))
    private val otherGap = RouteGap(Instant.EPOCH, Instant.EPOCH.plusSeconds(20))
    private val values = mutableMapOf<String, Any>()
    private val editor = mockk<SharedPreferences.Editor>()
    private var commits = 0
    private var succeeds = true
    private val context = mockk<Context>().also { context ->
        val preferences = mockk<SharedPreferences>()
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns preferences
        every { preferences.getString(any(), null) } answers { values[firstArg<String>()] as String? }
        every { preferences.contains(any()) } answers { firstArg<String>() in values }
        every { preferences.edit() } returns editor
        every { editor.putString(any(), any()) } answers { values[firstArg()] = secondArg(); editor }
        every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
        every { editor.commit() } answers { commits++; succeeds }
    }
    private val store = WorkoutRouteGapStore(context)

    @Test fun `an in-flight route update guards only that workout across store instances`() = runTest {
        val otherStore = WorkoutRouteGapStore(context)
        store.store(mapOf(clientId to listOf(gap)))
        store.replaceAfterRouteUpdate(clientId, listOf(otherGap), isRejected = { false }) {
            assertThrows(IllegalStateException::class.java) { otherStore.archivedGaps(clientId) }
            assertThrows(IllegalStateException::class.java) { otherStore.store(mapOf(clientId to emptyList())) }
            val concurrentEdit = runCatching {
                otherStore.replaceAfterRouteUpdate(clientId, emptyList(), isRejected = { false }) {
                    error("A competing update reached Health Connect")
                }
            }.exceptionOrNull()
            assertEquals("Workout route update is already in progress.", concurrentEdit?.message)
            otherStore.store(mapOf("different-workout" to listOf(gap)))
        }
        assertEquals(listOf(otherGap), otherStore.archivedGaps(clientId))
        assertEquals(listOf(gap), otherStore.archivedGaps("different-workout"))
    }

    @Test fun `legacy Boolean guard offers only matching previous breaks and never clears automatically`() = runTest {
        store.store(mapOf(clientId to listOf(gap)))
        values["pending_route_update/$clientId"] = true
        val current = workout(gap.before, gap.after)
        val options = checkNotNull(store.recoveryOptions(current))
        assertEquals(listOf(WorkoutRouteGapChoice.PREVIOUS), options.choices)
        assertNull(store.gapsForOrNull(current))
        assertThrows(IllegalStateException::class.java) { store.archivedGaps(clientId) }

        val moved = current.copy(route = current.route.copy(points = current.route.points.map { it.copy(latitude = 41.0) }))
        val stale = runCatching { store.confirmRecovery(options, WorkoutRouteGapChoice.PREVIOUS) { moved } }
        assertTrue(stale.isFailure)
        assertNull(store.gapsForOrNull(moved))

        val fresh = checkNotNull(store.recoveryOptions(moved))
        store.confirmRecovery(fresh, WorkoutRouteGapChoice.PREVIOUS) { moved }
        assertEquals(listOf(gap), store.gapsFor(moved))
    }

    @Test fun `legacy guard without matching evidence requires explicit no-break choice`() = runTest {
        store.store(mapOf(clientId to listOf(gap)))
        values["pending_route_update/$clientId"] = true
        val current = workout(otherGap.before, otherGap.after)
        assertNull(store.gapsForOrNull(current))
        val options = checkNotNull(store.recoveryOptions(current))
        assertEquals(listOf(WorkoutRouteGapChoice.WITHOUT_SAVED_BREAKS), options.choices)

        store.confirmRecovery(options, WorkoutRouteGapChoice.WITHOUT_SAVED_BREAKS) { current }

        assertEquals(emptyList<RouteGap>(), store.archivedGaps(clientId))
    }

    private fun workout(vararg times: Instant) = ExerciseData(
        id = "workout-id", clientRecordId = clientId, title = "Synthetic route", exerciseType = 0,
        startTime = Instant.EPOCH, endTime = Instant.EPOCH.plusSeconds(60), durationMs = 60_000, source = "test",
        isOwnEntry = true, route = ExerciseRouteData(ExerciseRouteStatus.DATA, times.map {
            ExerciseRoutePoint(it, 40.0, -3.0, null, null, null)
        }),
    )

    @Test fun `archive reads reject an entire payload when one row is corrupt`() {
        values[clientId] = "${gap.before}/${gap.after}\ninvalid"
        assertThrows(IllegalArgumentException::class.java) { store.archivedGaps(clientId) }
        assertEquals(0, commits)
    }
}
