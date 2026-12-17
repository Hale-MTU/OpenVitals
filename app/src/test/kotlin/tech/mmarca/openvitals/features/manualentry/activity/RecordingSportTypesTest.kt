package tech.mmarca.openvitals.features.manualentry.activity

import androidx.health.connect.client.records.ExerciseSessionRecord
import java.time.LocalDate
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.CompendiumMet
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openvitals.domain.preferences.RecordingSportColor
import tech.mmarca.openvitals.domain.preferences.RecordingSportIcon
import tech.mmarca.openvitals.domain.preferences.RecordingSportSnapshot

class RecordingSportTypesTest {
    private val sport = RecordingSportSnapshot(
        "a".repeat(32), "Synthetic sport", OtherSportBaseType.id, RecordingSportIcon.RUN, RecordingSportColor.PRIMARY, 8.0,
    )

    @Test fun `unmapped sports use Other Workout and let the user choose GPS`() {
        val timed = requireNotNull(sport.toActivityEntryType())
        val outdoor = requireNotNull(sport.copy(gpsForOther = true).toActivityEntryType())
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, outdoor.exerciseType)
        assertEquals(ActivityRecordingSensor.BLE, timed.recordingSensor)
        assertFalse(timed.supportsGpsRoute)
        assertTrue(outdoor.supportsGpsRoute)
        assertEquals(sport.id, outdoor.id)
    }

    @Test fun `custom MET uses total energy and subtracts one MET of rest`() {
        val type = requireNotNull(sport.toActivityEntryType())
        val context = CalorieEstimateContext(BodyProfile(weightKg = 70.0), LocalDate.of(2026, 1, 1))
        val estimate = requireNotNull(activityCalorieEstimate(type, null, "60", emptyList(), context))
        val gross = CompendiumMet.grossKcal(8.0, 70.0, 60.0)
        val rest = CompendiumMet.grossKcal(1.0, 70.0, 60.0)
        assertEquals(gross.roundToInt(), estimate.totalCaloriesText.toInt())
        assertEquals((gross - rest).roundToInt(), estimate.activeCaloriesText.toInt())
        assertNull(activityCalorieEstimate(type, null, "60", emptyList(), context.copy(profile = BodyProfile())))
    }
}
