package tech.mmarca.openvitals.data.mirror.sync

import tech.mmarca.openvitals.data.mirror.codec.MirrorRecordType

/**
 * The record types that share one Health Connect changes token.
 *
 * One token for every type would be one read of the change log, but a token covers a fixed set of
 * types, and when the user takes back one of them the token stops working for all. Grouped by the
 * permissions the app asks for together, a change of one grant re-issues one group's token.
 *
 * [key] is stored with the token; it never changes.
 */
internal enum class MirrorTypeGroup(val key: String, val types: Set<MirrorRecordType>) {
    Activity(
        "activity",
        setOf(
            MirrorRecordType.Steps,
            MirrorRecordType.Distance,
            MirrorRecordType.ActiveCaloriesBurned,
            MirrorRecordType.TotalCaloriesBurned,
            MirrorRecordType.FloorsClimbed,
            MirrorRecordType.ElevationGained,
            MirrorRecordType.WheelchairPushes,
        ),
    ),
    Workouts(
        "workouts",
        setOf(
            MirrorRecordType.ExerciseSession,
            MirrorRecordType.PlannedExerciseSession,
            MirrorRecordType.Speed,
            MirrorRecordType.StepsCadence,
            MirrorRecordType.CyclingPedalingCadence,
            MirrorRecordType.Power,
        ),
    ),
    Heart(
        "heart",
        setOf(MirrorRecordType.HeartRate, MirrorRecordType.RestingHeartRate, MirrorRecordType.HeartRateVariabilityRmssd),
    ),
    Sleep("sleep", setOf(MirrorRecordType.SleepSession)),
    Body(
        "body",
        setOf(
            MirrorRecordType.Weight,
            MirrorRecordType.Height,
            MirrorRecordType.BodyFat,
            MirrorRecordType.LeanBodyMass,
            MirrorRecordType.BasalMetabolicRate,
            MirrorRecordType.BoneMass,
            MirrorRecordType.BodyWaterMass,
        ),
    ),
    Vitals(
        "vitals",
        setOf(
            MirrorRecordType.BloodPressure,
            MirrorRecordType.OxygenSaturation,
            MirrorRecordType.RespiratoryRate,
            MirrorRecordType.BodyTemperature,
            MirrorRecordType.Vo2Max,
            MirrorRecordType.BloodGlucose,
            MirrorRecordType.SkinTemperature,
        ),
    ),
    Nutrition("nutrition", setOf(MirrorRecordType.Hydration, MirrorRecordType.Nutrition)),
    Mindfulness("mindfulness", setOf(MirrorRecordType.MindfulnessSession)),
    Cycle(
        "cycle",
        setOf(
            MirrorRecordType.MenstruationFlow,
            MirrorRecordType.MenstruationPeriod,
            MirrorRecordType.OvulationTest,
            MirrorRecordType.CervicalMucus,
            MirrorRecordType.BasalBodyTemperature,
            MirrorRecordType.IntermenstrualBleeding,
            MirrorRecordType.SexualActivity,
        ),
    ),
    ;

    companion object {
        fun of(type: MirrorRecordType): MirrorTypeGroup = entries.first { type in it.types }
    }
}

/**
 * How many days one backfill step reads of [this] type. A step is saved when it ends, so a dense
 * type takes short steps: a watch writes heart rate every second and steps every minute.
 */
internal val MirrorRecordType.backfillWindowDays: Long
    get() = when (this) {
        MirrorRecordType.HeartRate -> 2
        MirrorRecordType.Speed,
        MirrorRecordType.Power,
        MirrorRecordType.StepsCadence,
        MirrorRecordType.CyclingPedalingCadence,
        MirrorRecordType.SkinTemperature,
        MirrorRecordType.Steps,
        MirrorRecordType.Distance,
        MirrorRecordType.ActiveCaloriesBurned,
        MirrorRecordType.TotalCaloriesBurned,
        MirrorRecordType.FloorsClimbed,
        MirrorRecordType.ElevationGained,
        MirrorRecordType.WheelchairPushes,
        -> 14
        else -> 180
    }
