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
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.IntermenstrualBleedingRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.OvulationTestRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SexualActivityRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.WheelchairPushesRecord
import androidx.health.connect.client.units.BloodGlucose
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.Volume

// The records that are one value, or a few, with no list inside. Totals over a span first, then
// readings at one moment.

internal fun BinaryReader.stepsRecord(frame: RecordFrame) = StepsRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    count = long(),
    metadata = frame.metadata,
)

internal fun BinaryReader.distanceRecord(frame: RecordFrame) = DistanceRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    distance = Length.meters(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.activeCaloriesRecord(frame: RecordFrame) = ActiveCaloriesBurnedRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    energy = Energy.calories(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.totalCaloriesRecord(frame: RecordFrame) = TotalCaloriesBurnedRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    energy = Energy.calories(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.floorsClimbedRecord(frame: RecordFrame) = FloorsClimbedRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    floors = double(),
    metadata = frame.metadata,
)

internal fun BinaryReader.elevationGainedRecord(frame: RecordFrame) = ElevationGainedRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    elevation = Length.meters(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.wheelchairPushesRecord(frame: RecordFrame) = WheelchairPushesRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    count = long(),
    metadata = frame.metadata,
)

internal fun BinaryReader.hydrationRecord(frame: RecordFrame) = HydrationRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    volume = Volume.liters(double()),
    metadata = frame.metadata,
)

internal fun menstruationPeriodRecord(frame: RecordFrame) = MenstruationPeriodRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    metadata = frame.metadata,
)

internal fun BinaryWriter.mindfulness(record: MindfulnessSessionRecord) {
    int(record.mindfulnessSessionType)
    nullableString(record.title)
    nullableString(record.notes)
}

internal fun BinaryReader.mindfulnessRecord(frame: RecordFrame): MindfulnessSessionRecord {
    val type = int()
    val title = nullableString()
    val notes = nullableString()
    return MindfulnessSessionRecord(
        startTime = frame.start,
        startZoneOffset = frame.startOffset,
        endTime = frame.end,
        endZoneOffset = frame.endOffset,
        metadata = frame.metadata,
        mindfulnessSessionType = type,
        title = title,
        notes = notes,
    )
}

internal fun BinaryReader.restingHeartRateRecord(frame: RecordFrame) = RestingHeartRateRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    beatsPerMinute = long(),
    metadata = frame.metadata,
)

internal fun BinaryReader.hrvRecord(frame: RecordFrame) = HeartRateVariabilityRmssdRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    heartRateVariabilityMillis = double(),
    metadata = frame.metadata,
)

internal fun BinaryReader.weightRecord(frame: RecordFrame) = WeightRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    weight = Mass.grams(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.heightRecord(frame: RecordFrame) = HeightRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    height = Length.meters(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.bodyFatRecord(frame: RecordFrame) = BodyFatRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    percentage = Percentage(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.leanBodyMassRecord(frame: RecordFrame) = LeanBodyMassRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    mass = Mass.grams(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.basalMetabolicRateRecord(frame: RecordFrame) = BasalMetabolicRateRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    basalMetabolicRate = Power.watts(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.boneMassRecord(frame: RecordFrame) = BoneMassRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    mass = Mass.grams(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.bodyWaterMassRecord(frame: RecordFrame) = BodyWaterMassRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    mass = Mass.grams(double()),
    metadata = frame.metadata,
)

internal fun BinaryWriter.bloodPressure(record: BloodPressureRecord) {
    double(record.systolic.inMillimetersOfMercury)
    double(record.diastolic.inMillimetersOfMercury)
    int(record.bodyPosition)
    int(record.measurementLocation)
}

internal fun BinaryReader.bloodPressureRecord(frame: RecordFrame): BloodPressureRecord {
    val systolic = Pressure.millimetersOfMercury(double())
    val diastolic = Pressure.millimetersOfMercury(double())
    val bodyPosition = int()
    val measurementLocation = int()
    return BloodPressureRecord(
        time = frame.start,
        zoneOffset = frame.startOffset,
        metadata = frame.metadata,
        systolic = systolic,
        diastolic = diastolic,
        bodyPosition = bodyPosition,
        measurementLocation = measurementLocation,
    )
}

internal fun BinaryReader.oxygenSaturationRecord(frame: RecordFrame) = OxygenSaturationRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    percentage = Percentage(double()),
    metadata = frame.metadata,
)

internal fun BinaryReader.respiratoryRateRecord(frame: RecordFrame) = RespiratoryRateRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    rate = double(),
    metadata = frame.metadata,
)

internal fun BinaryReader.bodyTemperatureRecord(frame: RecordFrame): BodyTemperatureRecord {
    val temperature = Temperature.celsius(double())
    val measurementLocation = int()
    return BodyTemperatureRecord(
        time = frame.start,
        zoneOffset = frame.startOffset,
        metadata = frame.metadata,
        temperature = temperature,
        measurementLocation = measurementLocation,
    )
}

internal fun BinaryReader.vo2MaxRecord(frame: RecordFrame): Vo2MaxRecord {
    val vo2 = double()
    val measurementMethod = int()
    return Vo2MaxRecord(
        time = frame.start,
        zoneOffset = frame.startOffset,
        metadata = frame.metadata,
        vo2MillilitersPerMinuteKilogram = vo2,
        measurementMethod = measurementMethod,
    )
}

internal fun BinaryWriter.bloodGlucose(record: BloodGlucoseRecord) {
    double(record.level.inMillimolesPerLiter)
    int(record.specimenSource)
    int(record.mealType)
    int(record.relationToMeal)
}

internal fun BinaryReader.bloodGlucoseRecord(frame: RecordFrame): BloodGlucoseRecord {
    val level = BloodGlucose.millimolesPerLiter(double())
    val specimenSource = int()
    val mealType = int()
    val relationToMeal = int()
    return BloodGlucoseRecord(
        time = frame.start,
        zoneOffset = frame.startOffset,
        metadata = frame.metadata,
        level = level,
        specimenSource = specimenSource,
        mealType = mealType,
        relationToMeal = relationToMeal,
    )
}

internal fun BinaryReader.basalBodyTemperatureRecord(frame: RecordFrame): BasalBodyTemperatureRecord {
    val temperature = Temperature.celsius(double())
    val measurementLocation = int()
    return BasalBodyTemperatureRecord(
        time = frame.start,
        zoneOffset = frame.startOffset,
        metadata = frame.metadata,
        temperature = temperature,
        measurementLocation = measurementLocation,
    )
}

internal fun BinaryReader.menstruationFlowRecord(frame: RecordFrame) = MenstruationFlowRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    metadata = frame.metadata,
    flow = int(),
)

internal fun BinaryReader.ovulationTestRecord(frame: RecordFrame) = OvulationTestRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    result = int(),
    metadata = frame.metadata,
)

internal fun BinaryReader.cervicalMucusRecord(frame: RecordFrame): CervicalMucusRecord {
    val appearance = int()
    val sensation = int()
    return CervicalMucusRecord(
        time = frame.start,
        zoneOffset = frame.startOffset,
        metadata = frame.metadata,
        appearance = appearance,
        sensation = sensation,
    )
}

internal fun intermenstrualBleedingRecord(frame: RecordFrame) = IntermenstrualBleedingRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    metadata = frame.metadata,
)

internal fun BinaryReader.sexualActivityRecord(frame: RecordFrame) = SexualActivityRecord(
    time = frame.start,
    zoneOffset = frame.startOffset,
    metadata = frame.metadata,
    protectionUsed = int(),
)
