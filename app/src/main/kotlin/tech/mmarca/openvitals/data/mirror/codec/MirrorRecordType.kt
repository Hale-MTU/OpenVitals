package tech.mmarca.openvitals.data.mirror.codec

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalBodyTemperatureRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.CervicalMucusRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.IntermenstrualBleedingRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OvulationTestRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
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
import kotlin.reflect.KClass

/**
 * Every Health Connect record type the app reads, with the number it is stored under.
 *
 * [code] is written to the database, so it never changes and is never reused: a new type takes
 * the next free number. It is a number, not the class name, because a release build may rename
 * classes and the table holds one row per record.
 */
internal enum class MirrorRecordType(val code: Int, val recordClass: KClass<out Record>) {
    Steps(1, StepsRecord::class),
    Distance(2, DistanceRecord::class),
    ActiveCaloriesBurned(3, ActiveCaloriesBurnedRecord::class),
    TotalCaloriesBurned(4, TotalCaloriesBurnedRecord::class),
    FloorsClimbed(5, FloorsClimbedRecord::class),
    ElevationGained(6, ElevationGainedRecord::class),
    WheelchairPushes(7, WheelchairPushesRecord::class),
    Speed(8, SpeedRecord::class),
    StepsCadence(9, StepsCadenceRecord::class),
    CyclingPedalingCadence(10, CyclingPedalingCadenceRecord::class),
    Power(11, PowerRecord::class),
    HeartRate(12, HeartRateRecord::class),
    RestingHeartRate(13, RestingHeartRateRecord::class),
    HeartRateVariabilityRmssd(14, HeartRateVariabilityRmssdRecord::class),
    Weight(15, WeightRecord::class),
    Height(16, HeightRecord::class),
    BodyFat(17, BodyFatRecord::class),
    LeanBodyMass(18, LeanBodyMassRecord::class),
    BasalMetabolicRate(19, BasalMetabolicRateRecord::class),
    BoneMass(20, BoneMassRecord::class),
    BodyWaterMass(21, BodyWaterMassRecord::class),
    Hydration(22, HydrationRecord::class),
    Nutrition(23, NutritionRecord::class),
    BloodPressure(24, BloodPressureRecord::class),
    OxygenSaturation(25, OxygenSaturationRecord::class),
    RespiratoryRate(26, RespiratoryRateRecord::class),
    BodyTemperature(27, BodyTemperatureRecord::class),
    Vo2Max(28, Vo2MaxRecord::class),
    BloodGlucose(29, BloodGlucoseRecord::class),
    BasalBodyTemperature(30, BasalBodyTemperatureRecord::class),
    SkinTemperature(31, SkinTemperatureRecord::class),
    SleepSession(32, SleepSessionRecord::class),
    ExerciseSession(33, ExerciseSessionRecord::class),
    PlannedExerciseSession(34, PlannedExerciseSessionRecord::class),
    MindfulnessSession(35, MindfulnessSessionRecord::class),
    MenstruationFlow(36, MenstruationFlowRecord::class),
    MenstruationPeriod(37, MenstruationPeriodRecord::class),
    OvulationTest(38, OvulationTestRecord::class),
    CervicalMucus(39, CervicalMucusRecord::class),
    IntermenstrualBleeding(40, IntermenstrualBleedingRecord::class),
    SexualActivity(41, SexualActivityRecord::class),
    ;

    companion object {
        private val byCode = entries.associateBy { it.code }
        private val byClass = entries.associateBy { it.recordClass }

        fun ofCode(code: Int): MirrorRecordType? = byCode[code]

        fun of(recordClass: KClass<out Record>): MirrorRecordType? = byClass[recordClass]
    }
}
