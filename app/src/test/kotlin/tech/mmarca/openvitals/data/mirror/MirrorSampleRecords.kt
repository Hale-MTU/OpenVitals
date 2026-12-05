package tech.mmarca.openvitals.data.mirror

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalBodyTemperatureRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureMeasurementLocation
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.CervicalMucusRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseCompletionGoal
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExercisePerformanceTarget
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.IntermenstrualBleedingRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OvulationTestRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PlannedExerciseBlock
import androidx.health.connect.client.records.PlannedExerciseStep
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SexualActivityRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.WheelchairPushesRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.BloodGlucose
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import androidx.health.connect.client.units.Velocity
import androidx.health.connect.client.units.Volume
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/**
 * One record of every type the local copy holds, with every field set to something that is not
 * its default. A field the copy drops shows up as a record that does not come back equal.
 */
object MirrorSampleRecords {

    val Start: Instant = Instant.parse("2026-11-02T07:00:00Z")
    val End: Instant = Start.plusSeconds(3_600)
    val StartOffset: ZoneOffset = ZoneOffset.ofHours(1)
    val EndOffset: ZoneOffset = ZoneOffset.ofHours(2)

    const val WatchPackage = "com.example.watch"

    /** What Health Connect puts on a record another app wrote. */
    fun metadata(
        id: String = "hc-1",
        origin: String = WatchPackage,
        clientRecordId: String? = "client-1",
        clientRecordVersion: Long = 4L,
        recordingMethod: Int = Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED,
        lastModified: Instant = End.plusSeconds(30),
        device: Device? = Device(type = Device.TYPE_WATCH, manufacturer = "Acme", model = "W1"),
    ): Metadata = HealthRecordInternals.metadata(
        recordingMethod,
        id,
        DataOrigin(origin),
        lastModified,
        clientRecordId,
        clientRecordVersion,
        device,
    )

    fun all(): List<Record> = totals() + series() + sessions() + readings() + cycle()

    fun steps(
        start: Instant = Start,
        end: Instant = End,
        count: Long = 4_321,
        metadata: Metadata = metadata(),
    ) = StepsRecord(
        startTime = start,
        startZoneOffset = StartOffset,
        endTime = end,
        endZoneOffset = EndOffset,
        count = count,
        metadata = metadata,
    )

    fun weight(time: Instant = Start, kilograms: Double = 78.4, metadata: Metadata = metadata()) = WeightRecord(
        time = time,
        zoneOffset = StartOffset,
        weight = Mass.kilograms(kilograms),
        metadata = metadata,
    )

    fun heartRate(
        start: Instant = Start,
        samples: Int = 5,
        stepMillis: Long = 1_000,
        metadata: Metadata = metadata(),
    ) = HeartRateRecord(
        startTime = start,
        startZoneOffset = StartOffset,
        endTime = start.plusMillis(stepMillis * samples),
        endZoneOffset = EndOffset,
        samples = List(samples) { index ->
            HeartRateRecord.Sample(time = start.plusMillis(stepMillis * index), beatsPerMinute = 60L + (index * 7) % 23)
        },
        metadata = metadata,
    )

    private fun totals(): List<Record> = listOf(
        steps(),
        DistanceRecord(Start, StartOffset, End, EndOffset, Length.meters(5_230.5), metadata()),
        ActiveCaloriesBurnedRecord(Start, StartOffset, End, EndOffset, Energy.kilocalories(312.25), metadata()),
        TotalCaloriesBurnedRecord(Start, StartOffset, End, EndOffset, Energy.kilocalories(402.5), metadata()),
        FloorsClimbedRecord(Start, StartOffset, End, EndOffset, 12.5, metadata()),
        ElevationGainedRecord(Start, StartOffset, End, EndOffset, Length.meters(84.3), metadata()),
        WheelchairPushesRecord(Start, StartOffset, End, EndOffset, 250, metadata()),
        HydrationRecord(Start, StartOffset, End, EndOffset, Volume.milliliters(330.0), metadata()),
        nutrition(),
    )

    private fun series(): List<Record> = listOf(
        heartRate(),
        SpeedRecord(
            Start, StartOffset, End, EndOffset,
            listOf(
                SpeedRecord.Sample(Start.plusSeconds(1), Velocity.metersPerSecond(2.75)),
                SpeedRecord.Sample(Start.plusSeconds(4), Velocity.kilometersPerHour(11.3)),
            ),
            metadata(),
        ),
        PowerRecord(
            Start, StartOffset, End, EndOffset,
            listOf(PowerRecord.Sample(Start.plusSeconds(2), Power.watts(184.5))),
            metadata(),
        ),
        StepsCadenceRecord(
            Start, StartOffset, End, EndOffset,
            listOf(StepsCadenceRecord.Sample(Start.plusSeconds(3), 164.0)),
            metadata(),
        ),
        CyclingPedalingCadenceRecord(
            Start, StartOffset, End, EndOffset,
            listOf(CyclingPedalingCadenceRecord.Sample(Start.plusSeconds(5), 88.5)),
            metadata(),
        ),
        SkinTemperatureRecord(
            startTime = Start,
            startZoneOffset = StartOffset,
            endTime = End,
            endZoneOffset = EndOffset,
            metadata = metadata(),
            deltas = listOf(
                SkinTemperatureRecord.Delta(Start.plusSeconds(60), TemperatureDelta.celsius(0.25)),
                SkinTemperatureRecord.Delta(Start.plusSeconds(120), TemperatureDelta.celsius(-0.4)),
            ),
            baseline = Temperature.celsius(34.1),
            measurementLocation = SkinTemperatureRecord.MEASUREMENT_LOCATION_WRIST,
        ),
    )

    private fun sessions(): List<Record> = listOf(
        SleepSessionRecord(
            startTime = Start,
            startZoneOffset = StartOffset,
            endTime = End,
            endZoneOffset = EndOffset,
            metadata = metadata(),
            title = "Nap",
            notes = "On the sofa",
            stages = listOf(
                SleepSessionRecord.Stage(Start, Start.plusSeconds(900), SleepSessionRecord.STAGE_TYPE_LIGHT),
                // A gap before this one: the stage starts later than the last ended.
                SleepSessionRecord.Stage(
                    Start.plusSeconds(1_200), Start.plusSeconds(2_400), SleepSessionRecord.STAGE_TYPE_DEEP,
                ),
            ),
        ),
        exerciseSession(),
        plannedExerciseSession(),
        MindfulnessSessionRecord(
            startTime = Start,
            startZoneOffset = StartOffset,
            endTime = End,
            endZoneOffset = EndOffset,
            metadata = metadata(),
            mindfulnessSessionType = MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING,
            title = "Breathing",
            notes = "Before work",
        ),
    )

    fun exerciseSession(
        route: ExerciseRouteResult = ExerciseRouteResult.Data(
            ExerciseRoute(
                listOf(
                    ExerciseRoute.Location(
                        time = Start.plusSeconds(1),
                        latitude = 41.3851,
                        longitude = 2.1734,
                        horizontalAccuracy = Length.meters(3.5),
                        verticalAccuracy = Length.meters(6.0),
                        altitude = Length.meters(12.25),
                    ),
                    // The second point leaves the optional fields out.
                    ExerciseRoute.Location(time = Start.plusSeconds(2), latitude = 41.3852, longitude = 2.1735),
                ),
            ),
        ),
        metadata: Metadata = metadata(),
    ): ExerciseSessionRecord = HealthRecordInternals.exerciseSession(
        Start,
        StartOffset,
        End,
        EndOffset,
        metadata,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        "Morning run",
        "Felt good",
        listOf(
            ExerciseSegment(
                startTime = Start,
                endTime = Start.plusSeconds(600),
                segmentType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING,
                repetitions = 3,
                weight = Mass.kilograms(20.0),
                setIndex = 2,
                rateOfPerceivedExertion = 7.5f,
            ),
            ExerciseSegment(
                startTime = Start.plusSeconds(600),
                endTime = Start.plusSeconds(1_200),
                segmentType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING,
            ),
        ),
        listOf(
            ExerciseLap(Start, Start.plusSeconds(300), Length.meters(1_000.0)),
            ExerciseLap(Start.plusSeconds(300), Start.plusSeconds(700)),
        ),
        route,
        "plan-1",
        6.5f,
    )

    fun plannedExerciseSession(): Record = HealthRecordInternals.plannedExerciseSession(
        Start,
        StartOffset,
        End,
        EndOffset,
        metadata(id = "hc-plan-1"),
        true,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        "hc-session-9",
        listOf(
            PlannedExerciseBlock(
                repetitions = 2,
                description = "Main set",
                steps = listOf(
                    step(ExerciseCompletionGoal.DistanceGoal(Length.meters(400.0)), allTargets()),
                    step(ExerciseCompletionGoal.DistanceAndDurationGoal(Length.meters(800.0), Duration.ofSeconds(240, 5))),
                    step(ExerciseCompletionGoal.StepsGoal(500)),
                    step(ExerciseCompletionGoal.DurationGoal(Duration.ofMinutes(5))),
                    step(ExerciseCompletionGoal.RepetitionsGoal(12)),
                    step(ExerciseCompletionGoal.TotalCaloriesBurnedGoal(Energy.kilocalories(150.0))),
                    step(ExerciseCompletionGoal.ActiveCaloriesBurnedGoal(Energy.kilocalories(120.0))),
                    step(ExerciseCompletionGoal.ManualCompletion),
                    step(ExerciseCompletionGoal.UnknownGoal),
                ),
            ),
            PlannedExerciseBlock(repetitions = 1, steps = emptyList(), description = null),
        ),
        "Intervals",
        "Track session",
    )

    private fun step(
        goal: ExerciseCompletionGoal,
        targets: List<ExercisePerformanceTarget> = emptyList(),
    ) = PlannedExerciseStep(
        exerciseType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING,
        exercisePhase = PlannedExerciseStep.EXERCISE_PHASE_ACTIVE,
        completionGoal = goal,
        performanceTargets = targets,
        description = "Hard",
    )

    private fun allTargets(): List<ExercisePerformanceTarget> = listOf(
        ExercisePerformanceTarget.PowerTarget(Power.watts(180.0), Power.watts(220.0)),
        ExercisePerformanceTarget.SpeedTarget(Velocity.metersPerSecond(3.0), Velocity.metersPerSecond(3.5)),
        ExercisePerformanceTarget.CadenceTarget(160.0, 175.0),
        ExercisePerformanceTarget.HeartRateTarget(140.0, 160.0),
        ExercisePerformanceTarget.WeightTarget(Mass.kilograms(40.0)),
        ExercisePerformanceTarget.RateOfPerceivedExertionTarget(8),
        ExercisePerformanceTarget.AmrapTarget,
        ExercisePerformanceTarget.UnknownTarget,
    )

    private fun readings(): List<Record> = listOf(
        RestingHeartRateRecord(Start, StartOffset, 52, metadata()),
        HeartRateVariabilityRmssdRecord(Start, StartOffset, 48.75, metadata()),
        weight(),
        HeightRecord(Start, StartOffset, Length.meters(1.78), metadata()),
        BodyFatRecord(Start, StartOffset, Percentage(18.4), metadata()),
        LeanBodyMassRecord(Start, StartOffset, Mass.kilograms(61.2), metadata()),
        BasalMetabolicRateRecord(Start, StartOffset, Power.kilocaloriesPerDay(1_650.0), metadata()),
        BoneMassRecord(Start, StartOffset, Mass.kilograms(3.1), metadata()),
        BodyWaterMassRecord(Start, StartOffset, Mass.kilograms(42.7), metadata()),
        BloodPressureRecord(
            time = Start,
            zoneOffset = StartOffset,
            metadata = metadata(),
            systolic = Pressure.millimetersOfMercury(121.0),
            diastolic = Pressure.millimetersOfMercury(79.0),
            bodyPosition = BloodPressureRecord.BODY_POSITION_SITTING_DOWN,
            measurementLocation = BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_UPPER_ARM,
        ),
        OxygenSaturationRecord(Start, StartOffset, Percentage(97.5), metadata()),
        RespiratoryRateRecord(Start, StartOffset, 14.5, metadata()),
        BodyTemperatureRecord(
            time = Start,
            zoneOffset = StartOffset,
            metadata = metadata(),
            temperature = Temperature.celsius(36.8),
            measurementLocation = BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_EAR,
        ),
        Vo2MaxRecord(
            time = Start,
            zoneOffset = StartOffset,
            metadata = metadata(),
            vo2MillilitersPerMinuteKilogram = 47.3,
            measurementMethod = Vo2MaxRecord.MEASUREMENT_METHOD_COOPER_TEST,
        ),
        BloodGlucoseRecord(
            time = Start,
            zoneOffset = StartOffset,
            metadata = metadata(),
            level = BloodGlucose.millimolesPerLiter(5.4),
            specimenSource = BloodGlucoseRecord.SPECIMEN_SOURCE_CAPILLARY_BLOOD,
            mealType = MealType.MEAL_TYPE_BREAKFAST,
            relationToMeal = BloodGlucoseRecord.RELATION_TO_MEAL_AFTER_MEAL,
        ),
    )

    private fun cycle(): List<Record> = listOf(
        BasalBodyTemperatureRecord(
            time = Start,
            zoneOffset = StartOffset,
            metadata = metadata(),
            temperature = Temperature.celsius(36.45),
            measurementLocation = BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_MOUTH,
        ),
        MenstruationFlowRecord(Start, StartOffset, metadata(), MenstruationFlowRecord.FLOW_MEDIUM),
        MenstruationPeriodRecord(Start, StartOffset, End, EndOffset, metadata()),
        OvulationTestRecord(Start, StartOffset, OvulationTestRecord.RESULT_POSITIVE, metadata()),
        CervicalMucusRecord(
            time = Start,
            zoneOffset = StartOffset,
            metadata = metadata(),
            appearance = CervicalMucusRecord.APPEARANCE_EGG_WHITE,
            sensation = CervicalMucusRecord.SENSATION_HEAVY,
        ),
        IntermenstrualBleedingRecord(Start, StartOffset, metadata()),
        SexualActivityRecord(Start, StartOffset, metadata(), SexualActivityRecord.PROTECTION_USED_PROTECTED),
    )

    /** Every nutrient set, each to a different amount, so two that swapped places would show. */
    fun nutrition(): NutritionRecord {
        fun mg(n: Int) = Mass.milligrams(100.0 + n)
        return NutritionRecord(
            startTime = Start,
            startZoneOffset = StartOffset,
            endTime = End,
            endZoneOffset = EndOffset,
            metadata = metadata(),
            biotin = mg(0),
            caffeine = mg(1),
            calcium = mg(2),
            energy = Energy.kilocalories(540.0),
            energyFromFat = Energy.kilocalories(180.0),
            chloride = mg(5),
            cholesterol = mg(6),
            chromium = mg(7),
            copper = mg(8),
            dietaryFiber = mg(9),
            folate = mg(10),
            folicAcid = mg(11),
            iodine = mg(12),
            iron = mg(13),
            magnesium = mg(14),
            manganese = mg(15),
            molybdenum = mg(16),
            monounsaturatedFat = mg(17),
            niacin = mg(18),
            pantothenicAcid = mg(19),
            phosphorus = mg(20),
            polyunsaturatedFat = mg(21),
            potassium = mg(22),
            protein = mg(23),
            riboflavin = mg(24),
            saturatedFat = mg(25),
            selenium = mg(26),
            sodium = mg(27),
            sugar = mg(28),
            thiamin = mg(29),
            totalCarbohydrate = mg(30),
            totalFat = mg(31),
            transFat = mg(32),
            unsaturatedFat = mg(33),
            vitaminA = mg(34),
            vitaminB12 = mg(35),
            vitaminB6 = mg(36),
            vitaminC = mg(37),
            vitaminD = mg(38),
            vitaminE = mg(39),
            vitaminK = mg(40),
            zinc = mg(41),
            name = "Lunch",
            mealType = MealType.MEAL_TYPE_LUNCH,
        )
    }
}
