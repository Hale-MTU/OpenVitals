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
import androidx.health.connect.client.records.metadata.Metadata
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Instant
import java.time.ZoneOffset

/**
 * The part of a record every type has: when it is, and who wrote it. The local copy keeps these
 * in columns so it can search and sort on them. A reading at one moment has [end] equal to
 * [start] and one offset in both places.
 *
 * Times are whole milliseconds, which is what Health Connect itself keeps.
 */
internal class RecordFrame(
    val start: Instant,
    val startOffset: ZoneOffset?,
    val end: Instant,
    val endOffset: ZoneOffset?,
    val metadata: Metadata,
) {
    val startMillis: Long get() = start.toEpochMilli()
}

/** A record split for storage: its type, its [frame], and its values as bytes. */
internal class EncodedRecord(
    val type: MirrorRecordType,
    val frame: RecordFrame,
    val body: ByteArray,
)

/** A record of a type the local copy has no number for. */
internal class UnsupportedMirrorRecord(recordClass: String) :
    IllegalArgumentException("no local copy format for $recordClass")

/**
 * Turns a Health Connect record into what the local copy stores, and back, losing nothing: a
 * record read from the copy equals the record Health Connect returned.
 *
 * The body holds the values in the units Health Connect keeps them in (grams, meters, calories,
 * liters, watts), so a number is stored as it arrived and not converted twice. This is not the
 * phone-to-phone format: that one is JSON other phones must read, and it leaves fields out.
 */
internal object MirrorRecordCodec {

    /** Written beside every body. Raise it when a body's layout changes, and keep reading the old. */
    const val PayloadVersion = 1

    fun encode(record: Record): EncodedRecord =
        encodeInterval(record)
            ?: encodeInstant(record)
            ?: throw UnsupportedMirrorRecord(record::class.java.name)

    fun decode(type: MirrorRecordType, frame: RecordFrame, body: ByteArray, payloadVersion: Int): Record {
        if (payloadVersion != PayloadVersion) {
            throw MirrorPayloadException("record body version $payloadVersion, this build reads $PayloadVersion")
        }
        val reader = BinaryReader(body)
        return decodeInterval(type, frame, reader) ?: decodeInstant(type, frame, reader)
    }

    private fun encodeInterval(record: Record): EncodedRecord? = when (record) {
        is StepsRecord -> record.encoded(MirrorRecordType.Steps) { long(record.count) }
        is DistanceRecord -> record.encoded(MirrorRecordType.Distance) { double(record.distance.inMeters) }
        is ActiveCaloriesBurnedRecord ->
            record.encoded(MirrorRecordType.ActiveCaloriesBurned) { double(record.energy.inCalories) }
        is TotalCaloriesBurnedRecord ->
            record.encoded(MirrorRecordType.TotalCaloriesBurned) { double(record.energy.inCalories) }
        is FloorsClimbedRecord -> record.encoded(MirrorRecordType.FloorsClimbed) { double(record.floors) }
        is ElevationGainedRecord ->
            record.encoded(MirrorRecordType.ElevationGained) { double(record.elevation.inMeters) }
        is WheelchairPushesRecord -> record.encoded(MirrorRecordType.WheelchairPushes) { long(record.count) }
        is HydrationRecord -> record.encoded(MirrorRecordType.Hydration) { double(record.volume.inLiters) }
        is MenstruationPeriodRecord -> record.encoded(MirrorRecordType.MenstruationPeriod) {}
        is MindfulnessSessionRecord -> record.encoded(MirrorRecordType.MindfulnessSession) { mindfulness(record) }
        is HeartRateRecord -> record.encoded(MirrorRecordType.HeartRate) { heartRate(record) }
        is SpeedRecord -> record.encoded(MirrorRecordType.Speed) { speed(record) }
        is PowerRecord -> record.encoded(MirrorRecordType.Power) { power(record) }
        is StepsCadenceRecord -> record.encoded(MirrorRecordType.StepsCadence) { stepsCadence(record) }
        is CyclingPedalingCadenceRecord ->
            record.encoded(MirrorRecordType.CyclingPedalingCadence) { cyclingCadence(record) }
        is SleepSessionRecord -> record.encoded(MirrorRecordType.SleepSession) { sleepSession(record) }
        is SkinTemperatureRecord -> record.encoded(MirrorRecordType.SkinTemperature) { skinTemperature(record) }
        is NutritionRecord -> record.encoded(MirrorRecordType.Nutrition) { nutrition(record) }
        is ExerciseSessionRecord -> record.encoded(MirrorRecordType.ExerciseSession) { exerciseSession(record) }
        is PlannedExerciseSessionRecord ->
            record.encoded(MirrorRecordType.PlannedExerciseSession) { plannedExerciseSession(record) }
        else -> null
    }

    private fun encodeInstant(record: Record): EncodedRecord? = when (record) {
        is RestingHeartRateRecord -> record.encoded(MirrorRecordType.RestingHeartRate) { long(record.beatsPerMinute) }
        is HeartRateVariabilityRmssdRecord ->
            record.encoded(MirrorRecordType.HeartRateVariabilityRmssd) { double(record.heartRateVariabilityMillis) }
        is WeightRecord -> record.encoded(MirrorRecordType.Weight) { double(record.weight.inGrams) }
        is HeightRecord -> record.encoded(MirrorRecordType.Height) { double(record.height.inMeters) }
        is BodyFatRecord -> record.encoded(MirrorRecordType.BodyFat) { double(record.percentage.value) }
        is LeanBodyMassRecord -> record.encoded(MirrorRecordType.LeanBodyMass) { double(record.mass.inGrams) }
        is BasalMetabolicRateRecord ->
            record.encoded(MirrorRecordType.BasalMetabolicRate) { double(record.basalMetabolicRate.inWatts) }
        is BoneMassRecord -> record.encoded(MirrorRecordType.BoneMass) { double(record.mass.inGrams) }
        is BodyWaterMassRecord -> record.encoded(MirrorRecordType.BodyWaterMass) { double(record.mass.inGrams) }
        is BloodPressureRecord -> record.encoded(MirrorRecordType.BloodPressure) { bloodPressure(record) }
        is OxygenSaturationRecord ->
            record.encoded(MirrorRecordType.OxygenSaturation) { double(record.percentage.value) }
        is RespiratoryRateRecord -> record.encoded(MirrorRecordType.RespiratoryRate) { double(record.rate) }
        is BodyTemperatureRecord -> record.encoded(MirrorRecordType.BodyTemperature) {
            double(record.temperature.inCelsius)
            int(record.measurementLocation)
        }
        is Vo2MaxRecord -> record.encoded(MirrorRecordType.Vo2Max) {
            double(record.vo2MillilitersPerMinuteKilogram)
            int(record.measurementMethod)
        }
        is BloodGlucoseRecord -> record.encoded(MirrorRecordType.BloodGlucose) { bloodGlucose(record) }
        is BasalBodyTemperatureRecord -> record.encoded(MirrorRecordType.BasalBodyTemperature) {
            double(record.temperature.inCelsius)
            int(record.measurementLocation)
        }
        is MenstruationFlowRecord -> record.encoded(MirrorRecordType.MenstruationFlow) { int(record.flow) }
        is OvulationTestRecord -> record.encoded(MirrorRecordType.OvulationTest) { int(record.result) }
        is CervicalMucusRecord -> record.encoded(MirrorRecordType.CervicalMucus) {
            int(record.appearance)
            int(record.sensation)
        }
        is IntermenstrualBleedingRecord -> record.encoded(MirrorRecordType.IntermenstrualBleeding) {}
        is SexualActivityRecord -> record.encoded(MirrorRecordType.SexualActivity) { int(record.protectionUsed) }
        else -> null
    }

    private fun decodeInterval(type: MirrorRecordType, frame: RecordFrame, reader: BinaryReader): Record? =
        when (type) {
            MirrorRecordType.Steps -> reader.stepsRecord(frame)
            MirrorRecordType.Distance -> reader.distanceRecord(frame)
            MirrorRecordType.ActiveCaloriesBurned -> reader.activeCaloriesRecord(frame)
            MirrorRecordType.TotalCaloriesBurned -> reader.totalCaloriesRecord(frame)
            MirrorRecordType.FloorsClimbed -> reader.floorsClimbedRecord(frame)
            MirrorRecordType.ElevationGained -> reader.elevationGainedRecord(frame)
            MirrorRecordType.WheelchairPushes -> reader.wheelchairPushesRecord(frame)
            MirrorRecordType.Hydration -> reader.hydrationRecord(frame)
            MirrorRecordType.MenstruationPeriod -> menstruationPeriodRecord(frame)
            MirrorRecordType.MindfulnessSession -> reader.mindfulnessRecord(frame)
            MirrorRecordType.HeartRate -> reader.heartRateRecord(frame)
            MirrorRecordType.Speed -> reader.speedRecord(frame)
            MirrorRecordType.Power -> reader.powerRecord(frame)
            MirrorRecordType.StepsCadence -> reader.stepsCadenceRecord(frame)
            MirrorRecordType.CyclingPedalingCadence -> reader.cyclingCadenceRecord(frame)
            MirrorRecordType.SleepSession -> reader.sleepSessionRecord(frame)
            MirrorRecordType.SkinTemperature -> reader.skinTemperatureRecord(frame)
            MirrorRecordType.Nutrition -> reader.nutritionRecord(frame)
            MirrorRecordType.ExerciseSession -> reader.exerciseSessionRecord(frame)
            MirrorRecordType.PlannedExerciseSession -> reader.plannedExerciseSessionRecord(frame)
            else -> null
        }

    private fun decodeInstant(type: MirrorRecordType, frame: RecordFrame, reader: BinaryReader): Record =
        when (type) {
            MirrorRecordType.RestingHeartRate -> reader.restingHeartRateRecord(frame)
            MirrorRecordType.HeartRateVariabilityRmssd -> reader.hrvRecord(frame)
            MirrorRecordType.Weight -> reader.weightRecord(frame)
            MirrorRecordType.Height -> reader.heightRecord(frame)
            MirrorRecordType.BodyFat -> reader.bodyFatRecord(frame)
            MirrorRecordType.LeanBodyMass -> reader.leanBodyMassRecord(frame)
            MirrorRecordType.BasalMetabolicRate -> reader.basalMetabolicRateRecord(frame)
            MirrorRecordType.BoneMass -> reader.boneMassRecord(frame)
            MirrorRecordType.BodyWaterMass -> reader.bodyWaterMassRecord(frame)
            MirrorRecordType.BloodPressure -> reader.bloodPressureRecord(frame)
            MirrorRecordType.OxygenSaturation -> reader.oxygenSaturationRecord(frame)
            MirrorRecordType.RespiratoryRate -> reader.respiratoryRateRecord(frame)
            MirrorRecordType.BodyTemperature -> reader.bodyTemperatureRecord(frame)
            MirrorRecordType.Vo2Max -> reader.vo2MaxRecord(frame)
            MirrorRecordType.BloodGlucose -> reader.bloodGlucoseRecord(frame)
            MirrorRecordType.BasalBodyTemperature -> reader.basalBodyTemperatureRecord(frame)
            MirrorRecordType.MenstruationFlow -> reader.menstruationFlowRecord(frame)
            MirrorRecordType.OvulationTest -> reader.ovulationTestRecord(frame)
            MirrorRecordType.CervicalMucus -> reader.cervicalMucusRecord(frame)
            MirrorRecordType.IntermenstrualBleeding -> intermenstrualBleedingRecord(frame)
            MirrorRecordType.SexualActivity -> reader.sexualActivityRecord(frame)
            else -> throw MirrorPayloadException("no reader for record type ${type.code}")
        }
}

/**
 * A record's frame and body. The library reads a record's times one type at a time;
 * [HealthRecordInternals] reads them for any type.
 */
private inline fun Record.encoded(type: MirrorRecordType, body: BinaryWriter.() -> Unit): EncodedRecord {
    val frame = RecordFrame(
        start = HealthRecordInternals.startTime(this).truncatedToMillis(),
        startOffset = HealthRecordInternals.startZoneOffset(this),
        end = HealthRecordInternals.endTime(this).truncatedToMillis(),
        endOffset = HealthRecordInternals.endZoneOffset(this),
        metadata = metadata,
    )
    return EncodedRecord(type, frame, BinaryWriter().apply(body).toByteArray())
}

internal fun Instant.truncatedToMillis(): Instant = Instant.ofEpochMilli(toEpochMilli())
