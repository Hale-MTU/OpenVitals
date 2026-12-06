package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import tech.mmarca.openvitals.features.manualentry.activity.TestCalorieContext
import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.Clock
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openvitals.domain.model.ActivityRecordSource
import tech.mmarca.openvitals.domain.preferences.UnitSystem
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryUiState
import tech.mmarca.openvitals.features.manualentry.activity.ActivityEntryUnits
import tech.mmarca.openvitals.features.manualentry.activity.DefaultActivityEntryTypes
import tech.mmarca.openvitals.features.manualentry.activity.buildWriteRequest
import tech.mmarca.openvitals.features.manualentry.activity.withRouteImport

/** A file imported with nobody to review it must reach Health Connect as the file says, once. */
class RouteFileActivityRequestTest {

    private val cycling = DefaultActivityEntryTypes.first {
        it.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_BIKING
    }

    private fun ride(startSecond: Int = 17, endSecond: Int = 43): ByteArray = FitTestFiles.activity(
        sport = 2,
        points = listOf(
            FitTestPoint(Instant.parse("2026-05-26T08:30:%02dZ".format(startSecond)), 59.5000, 24.5000, 10.0),
            FitTestPoint(Instant.parse("2026-05-26T09:12:%02dZ".format(endSecond)), 59.5100, 24.5200, 22.0),
        ),
        totalAscentMeters = 12,
    )

    @Test
    fun `the start keeps its seconds and the end is not rounded up to a minute`() {
        val request = RouteFileParser.parseFile(ride()).toImportWriteRequest(cycling, ActivityRecordSource.WATCH, TestCalorieContext)!!

        // Through the entry form this became 08:30:00 to 09:13:00.
        assertEquals(Instant.parse("2026-05-26T08:30:17Z"), request.startTime)
        assertEquals(Instant.parse("2026-05-26T09:12:44Z"), request.endTime)
        assertEquals(request.routePoints.first().time, request.startTime)
    }

    @Test
    fun `the same file gives the same key whatever it is called`() {
        val first = RouteFileParser.parseFile(ride(), fileName = "activity_7.fit")
            .toImportWriteRequest(cycling, ActivityRecordSource.WATCH, TestCalorieContext)!!
        val again = RouteFileParser.parseFile(ride(), fileName = "2026-05-26 ride.fit")
            .toImportWriteRequest(cycling, ActivityRecordSource.FILE, TestCalorieContext)!!
        val other = RouteFileParser.parseFile(ride(endSecond = 44))
            .toImportWriteRequest(cycling, ActivityRecordSource.WATCH, TestCalorieContext)!!

        assertNotNull(first.importKey)
        assertEquals(first.importKey, again.importKey)
        assertNotEquals(first.importKey, other.importKey)
    }

    @Test
    fun `a power meter's watts reach the write, with the form and without it`() {
        val parsed = RouteFileParser.parseFile(
            FitTestFiles.activity(
                sport = 2,
                points = listOf(
                    FitTestPoint(Instant.parse("2026-05-26T08:30:17Z"), 59.5000, 24.5000, 10.0, powerWatts = 210),
                    FitTestPoint(Instant.parse("2026-05-26T08:50:00Z"), 59.5050, 24.5100, 16.0, powerWatts = 0),
                    FitTestPoint(Instant.parse("2026-05-26T09:12:43Z"), 59.5100, 24.5200, 22.0, powerWatts = 260),
                ),
            ),
        )
        val units = ActivityEntryUnits.uniform(UnitSystem.METRIC)
        val form = ActivityEntryUiState().withRouteImport(parsed, units, Clock.systemDefaultZone(), TestCalorieContext)

        val imported = parsed.toImportWriteRequest(cycling, ActivityRecordSource.FILE, TestCalorieContext)!!
        val entered = buildWriteRequest(form, units)!!

        assertEquals(listOf(210.0, 0.0, 260.0), imported.bleSamples.powerSamples.map { it.watts })
        assertEquals(listOf(210.0, 0.0, 260.0), entered.bleSamples.powerSamples.map { it.watts })
    }

    @Test
    fun `the request says where the file came from`() {
        val parsed = RouteFileParser.parseFile(ride())

        assertEquals(ActivityRecordSource.WATCH, parsed.toImportWriteRequest(cycling, ActivityRecordSource.WATCH, TestCalorieContext)!!.source)
        assertEquals(ActivityRecordSource.FILE, parsed.toImportWriteRequest(cycling, ActivityRecordSource.FILE, TestCalorieContext)!!.source)
    }

    @Test
    fun `a route with no time of its own is left to the entry form`() {
        val untimed = RouteFileParser.parseFile(ride()).copy(hasImportedTimeRange = false)

        assertNull(untimed.toImportWriteRequest(cycling, ActivityRecordSource.FILE, TestCalorieContext))
    }

    @Test
    fun `a file that was not parsed from bytes has no key and is refused`() {
        val keyless = RouteFileParser.parseFile(ride()).copy(contentKey = null)

        // A random id here would bring the duplicates back.
        assertNull(keyless.toImportWriteRequest(cycling, ActivityRecordSource.FILE, TestCalorieContext))
    }
}
