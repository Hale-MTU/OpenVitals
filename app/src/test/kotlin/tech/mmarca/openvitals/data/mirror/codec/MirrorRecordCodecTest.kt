package tech.mmarca.openvitals.data.mirror.codec

import androidx.health.connect.client.records.ExerciseCompletionGoal
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExercisePerformanceTarget
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.PlannedExerciseBlock
import androidx.health.connect.client.records.PlannedExerciseStep
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Assert.assertThrows
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.MirrorSampleRecords
import tech.mmarca.openvitals.healthconnect.HcFixture
import java.time.Instant

class MirrorRecordCodecTest {

    private fun roundTrip(record: Record): Record {
        val encoded = MirrorRecordCodec.encode(record)
        return MirrorRecordCodec.decode(encoded.type, encoded.frame, encoded.body, MirrorRecordCodec.PayloadVersion)
    }

    @Test
    fun `a record of every type comes back equal with every field set`() {
        val samples = MirrorSampleRecords.all()

        assertWithMessage("types with a sample record")
            .that(samples.map { MirrorRecordCodec.encode(it).type }.toSet())
            .containsExactlyElementsIn(MirrorRecordType.entries)
        for (record in samples) {
            assertWithMessage(record::class.java.simpleName).that(roundTrip(record)).isEqualTo(record)
        }
    }

    @Test
    fun `every record of the real export comes back equal`() {
        val records = HcFixture.allRecords()

        assertThat(records).isNotEmpty()
        for (record in records) {
            assertWithMessage(record::class.java.simpleName).that(roundTrip(record)).isEqualTo(record)
        }
    }

    @Test
    fun `a record keeps the provenance Health Connect put on it`() {
        val metadata = MirrorSampleRecords.metadata(id = "hc-77", origin = "com.example.scale", clientRecordId = null)

        val back = roundTrip(MirrorSampleRecords.weight(metadata = metadata)).metadata

        assertThat(back.id).isEqualTo("hc-77")
        assertThat(back.dataOrigin.packageName).isEqualTo("com.example.scale")
        assertThat(back.lastModifiedTime).isEqualTo(metadata.lastModifiedTime)
        assertThat(back.clientRecordId).isNull()
        assertThat(back.recordingMethod).isEqualTo(Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED)
    }

    @Test
    fun `a route that needs consent is not turned into no route`() {
        val consent = roundTrip(MirrorSampleRecords.exerciseSession(route = ExerciseRouteResult.ConsentRequired()))
        val none = roundTrip(MirrorSampleRecords.exerciseSession(route = ExerciseRouteResult.NoData()))

        assertThat((consent as androidx.health.connect.client.records.ExerciseSessionRecord).exerciseRouteResult)
            .isInstanceOf(ExerciseRouteResult.ConsentRequired::class.java)
        assertThat((none as androidx.health.connect.client.records.ExerciseSessionRecord).exerciseRouteResult)
            .isInstanceOf(ExerciseRouteResult.NoData::class.java)
    }

    @Test
    fun `a time finer than a millisecond is cut to the millisecond`() {
        val time = Instant.parse("2026-11-02T07:00:00.123456789Z")

        val encoded = MirrorRecordCodec.encode(MirrorSampleRecords.weight(time = time))

        assertThat(encoded.frame.start).isEqualTo(Instant.parse("2026-11-02T07:00:00.123Z"))
        assertThat(encoded.frame.end).isEqualTo(encoded.frame.start)
    }

    @Test
    fun `an hour of heart rate at one sample a second is under three bytes a sample`() {
        val record = MirrorSampleRecords.heartRate(samples = 3_600)

        val encoded = MirrorRecordCodec.encode(record)

        assertThat(encoded.body.size).isLessThan(3 * 3_600 + 8)
        assertThat(roundTrip(record)).isEqualTo(record)
    }

    @Test
    fun `a body cut short is refused, not read as fewer samples`() {
        val encoded = MirrorRecordCodec.encode(MirrorSampleRecords.heartRate(samples = 20))
        val cut = encoded.body.copyOf(encoded.body.size - 3)

        assertThrows(MirrorPayloadException::class.java) {
            MirrorRecordCodec.decode(encoded.type, encoded.frame, cut, MirrorRecordCodec.PayloadVersion)
        }
    }

    @Test
    fun `a body written by a newer format is refused`() {
        val encoded = MirrorRecordCodec.encode(MirrorSampleRecords.steps())

        assertThrows(MirrorPayloadException::class.java) {
            MirrorRecordCodec.decode(encoded.type, encoded.frame, encoded.body, MirrorRecordCodec.PayloadVersion + 1)
        }
    }

    /** The numbers are in the database. A type that changed its number would read as another type. */
    @Test
    fun `the stored number of every type is the one it has always had`() {
        assertThat(MirrorRecordType.entries.associate { it.name to it.code }).containsExactlyEntriesIn(
            mapOf(
                "Steps" to 1, "Distance" to 2, "ActiveCaloriesBurned" to 3, "TotalCaloriesBurned" to 4,
                "FloorsClimbed" to 5, "ElevationGained" to 6, "WheelchairPushes" to 7, "Speed" to 8,
                "StepsCadence" to 9, "CyclingPedalingCadence" to 10, "Power" to 11, "HeartRate" to 12,
                "RestingHeartRate" to 13, "HeartRateVariabilityRmssd" to 14, "Weight" to 15, "Height" to 16,
                "BodyFat" to 17, "LeanBodyMass" to 18, "BasalMetabolicRate" to 19, "BoneMass" to 20,
                "BodyWaterMass" to 21, "Hydration" to 22, "Nutrition" to 23, "BloodPressure" to 24,
                "OxygenSaturation" to 25, "RespiratoryRate" to 26, "BodyTemperature" to 27, "Vo2Max" to 28,
                "BloodGlucose" to 29, "BasalBodyTemperature" to 30, "SkinTemperature" to 31,
                "SleepSession" to 32, "ExerciseSession" to 33, "PlannedExerciseSession" to 34,
                "MindfulnessSession" to 35, "MenstruationFlow" to 36, "MenstruationPeriod" to 37,
                "OvulationTest" to 38, "CervicalMucus" to 39, "IntermenstrualBleeding" to 40,
                "SexualActivity" to 41,
            ),
        )
    }

    /**
     * The codec names every field of every type. When a Health Connect upgrade adds one, the
     * widest constructor grows, this fails, and the field is added to the codec before the copy
     * can drop it without a word.
     */
    @Test
    fun `no record type has a field the codec does not know`() {
        val expected = mapOf(
            "StepsRecord" to 6, "DistanceRecord" to 6, "ActiveCaloriesBurnedRecord" to 6,
            "TotalCaloriesBurnedRecord" to 6, "FloorsClimbedRecord" to 6, "ElevationGainedRecord" to 6,
            "WheelchairPushesRecord" to 6, "SpeedRecord" to 6, "StepsCadenceRecord" to 6,
            "CyclingPedalingCadenceRecord" to 6, "PowerRecord" to 6, "HeartRateRecord" to 6,
            "RestingHeartRateRecord" to 4, "HeartRateVariabilityRmssdRecord" to 4, "WeightRecord" to 4,
            "HeightRecord" to 4, "BodyFatRecord" to 4, "LeanBodyMassRecord" to 4,
            "BasalMetabolicRateRecord" to 4, "BoneMassRecord" to 4, "BodyWaterMassRecord" to 4,
            "HydrationRecord" to 6, "NutritionRecord" to 49, "BloodPressureRecord" to 7,
            "OxygenSaturationRecord" to 4, "RespiratoryRateRecord" to 4, "BodyTemperatureRecord" to 5,
            "Vo2MaxRecord" to 5, "BloodGlucoseRecord" to 7, "BasalBodyTemperatureRecord" to 5,
            "SkinTemperatureRecord" to 8, "SleepSessionRecord" to 8, "ExerciseSessionRecord" to 13,
            "PlannedExerciseSessionRecord" to 11, "MindfulnessSessionRecord" to 8,
            "MenstruationFlowRecord" to 4, "MenstruationPeriodRecord" to 5, "OvulationTestRecord" to 4,
            "CervicalMucusRecord" to 5, "IntermenstrualBleedingRecord" to 3, "SexualActivityRecord" to 4,
        )
        val parts = mapOf(
            Metadata::class.java to 7,
            Device::class.java to 3,
            HeartRateRecord.Sample::class.java to 2,
            SleepSessionRecord.Stage::class.java to 3,
            SkinTemperatureRecord.Delta::class.java to 2,
            ExerciseSegment::class.java to 7,
            ExerciseLap::class.java to 3,
            ExerciseRoute.Location::class.java to 6,
            PlannedExerciseBlock::class.java to 3,
            PlannedExerciseStep::class.java to 5,
        )

        assertThat(MirrorRecordType.entries.associate { it.recordClass.java.simpleName to widestConstructor(it.recordClass.java) })
            .containsExactlyEntriesIn(expected)
        for ((type, fields) in parts) {
            assertWithMessage(type.name).that(widestConstructor(type)).isEqualTo(fields)
        }
        assertThat(NutritionRecord::class.java.let(::widestConstructor) - 7).isEqualTo(NutrientCount)
    }

    @Test
    fun `no step goal or target exists that the codec would store as unknown`() {
        assertThat(nestedNames(ExerciseCompletionGoal::class.java)).containsExactly(
            "ActiveCaloriesBurnedGoal", "DistanceAndDurationGoal", "DistanceGoal", "DurationGoal",
            "ManualCompletion", "RepetitionsGoal", "StepsGoal", "TotalCaloriesBurnedGoal", "UnknownGoal",
        )
        assertThat(nestedNames(ExercisePerformanceTarget::class.java)).containsExactly(
            "AmrapTarget", "CadenceTarget", "HeartRateTarget", "PowerTarget",
            "RateOfPerceivedExertionTarget", "SpeedTarget", "UnknownTarget", "WeightTarget",
        )
    }

    /** Parameters of the longest constructor, leaving out the ones the compiler adds for defaults. */
    private fun widestConstructor(type: Class<*>): Int =
        type.declaredConstructors
            .filter { constructor -> constructor.parameterTypes.none { it.simpleName == "DefaultConstructorMarker" } }
            .maxOf { it.parameterCount }

    private fun nestedNames(type: Class<*>): List<String> =
        type.declaredClasses.filter { type.isAssignableFrom(it) }.map { it.simpleName }
}
