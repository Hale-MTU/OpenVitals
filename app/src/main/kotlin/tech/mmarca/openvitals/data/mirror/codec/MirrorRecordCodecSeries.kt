package tech.mmarca.openvitals.data.mirror.codec

import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import androidx.health.connect.client.units.Velocity
import java.time.Instant

// The records that hold a list. A time inside one is written as the step from the time before
// it, starting at the record's own start, so a sample a second after the last costs two bytes.

/**
 * Heart rate is the one type a watch writes every second, so both numbers of a sample are
 * steps: the time from the sample before, the beats from the beats before. A day of it is about
 * a quarter of a megabyte.
 */
internal fun BinaryWriter.heartRate(record: HeartRateRecord) {
    count(record.samples.size)
    var lastMillis = record.startTime.toEpochMilli()
    var lastBeats = 0L
    for (sample in record.samples) {
        val millis = sample.time.toEpochMilli()
        long(millis - lastMillis)
        long(sample.beatsPerMinute - lastBeats)
        lastMillis = millis
        lastBeats = sample.beatsPerMinute
    }
}

internal fun BinaryReader.heartRateRecord(frame: RecordFrame): HeartRateRecord {
    var millis = frame.startMillis
    var beats = 0L
    val samples = List(count()) {
        millis += long()
        beats += long()
        HeartRateRecord.Sample(time = Instant.ofEpochMilli(millis), beatsPerMinute = beats)
    }
    return HeartRateRecord(
        startTime = frame.start,
        startZoneOffset = frame.startOffset,
        endTime = frame.end,
        endZoneOffset = frame.endOffset,
        samples = samples,
        metadata = frame.metadata,
    )
}

/** A list of (time, value) with the value kept whole. */
private inline fun <T> BinaryWriter.timedDoubles(
    startMillis: Long,
    samples: List<T>,
    time: (T) -> Instant,
    value: (T) -> Double,
) {
    count(samples.size)
    var lastMillis = startMillis
    for (sample in samples) {
        val millis = time(sample).toEpochMilli()
        long(millis - lastMillis)
        double(value(sample))
        lastMillis = millis
    }
}

private inline fun <T> BinaryReader.timedDoubles(startMillis: Long, build: (Instant, Double) -> T): List<T> {
    var millis = startMillis
    return List(count()) {
        millis += long()
        build(Instant.ofEpochMilli(millis), double())
    }
}

internal fun BinaryWriter.speed(record: SpeedRecord) =
    timedDoubles(record.startTime.toEpochMilli(), record.samples, { it.time }, { it.speed.inMetersPerSecond })

internal fun BinaryReader.speedRecord(frame: RecordFrame) = SpeedRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    samples = timedDoubles(frame.startMillis) { time, value ->
        SpeedRecord.Sample(time = time, speed = Velocity.metersPerSecond(value))
    },
    metadata = frame.metadata,
)

internal fun BinaryWriter.power(record: PowerRecord) =
    timedDoubles(record.startTime.toEpochMilli(), record.samples, { it.time }, { it.power.inWatts })

internal fun BinaryReader.powerRecord(frame: RecordFrame) = PowerRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    samples = timedDoubles(frame.startMillis) { time, value ->
        PowerRecord.Sample(time = time, power = Power.watts(value))
    },
    metadata = frame.metadata,
)

internal fun BinaryWriter.stepsCadence(record: StepsCadenceRecord) =
    timedDoubles(record.startTime.toEpochMilli(), record.samples, { it.time }, { it.rate })

internal fun BinaryReader.stepsCadenceRecord(frame: RecordFrame) = StepsCadenceRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    samples = timedDoubles(frame.startMillis) { time, value -> StepsCadenceRecord.Sample(time = time, rate = value) },
    metadata = frame.metadata,
)

internal fun BinaryWriter.cyclingCadence(record: CyclingPedalingCadenceRecord) =
    timedDoubles(record.startTime.toEpochMilli(), record.samples, { it.time }, { it.revolutionsPerMinute })

internal fun BinaryReader.cyclingCadenceRecord(frame: RecordFrame) = CyclingPedalingCadenceRecord(
    startTime = frame.start,
    startZoneOffset = frame.startOffset,
    endTime = frame.end,
    endZoneOffset = frame.endOffset,
    samples = timedDoubles(frame.startMillis) { time, value ->
        CyclingPedalingCadenceRecord.Sample(time = time, revolutionsPerMinute = value)
    },
    metadata = frame.metadata,
)

/** A stage is its start, as a step from the end of the stage before, then its length. */
internal fun BinaryWriter.sleepSession(record: SleepSessionRecord) {
    nullableString(record.title)
    nullableString(record.notes)
    count(record.stages.size)
    var lastMillis = record.startTime.toEpochMilli()
    for (stage in record.stages) {
        val start = stage.startTime.toEpochMilli()
        val end = stage.endTime.toEpochMilli()
        long(start - lastMillis)
        long(end - start)
        int(stage.stage)
        lastMillis = end
    }
}

internal fun BinaryReader.sleepSessionRecord(frame: RecordFrame): SleepSessionRecord {
    val title = nullableString()
    val notes = nullableString()
    var millis = frame.startMillis
    val stages = List(count()) {
        val start = millis + long()
        val end = start + long()
        millis = end
        SleepSessionRecord.Stage(
            startTime = Instant.ofEpochMilli(start),
            endTime = Instant.ofEpochMilli(end),
            stage = int(),
        )
    }
    return SleepSessionRecord(
        startTime = frame.start,
        startZoneOffset = frame.startOffset,
        endTime = frame.end,
        endZoneOffset = frame.endOffset,
        metadata = frame.metadata,
        title = title,
        notes = notes,
        stages = stages,
    )
}

internal fun BinaryWriter.skinTemperature(record: SkinTemperatureRecord) {
    nullableDouble(record.baseline?.inCelsius)
    int(record.measurementLocation)
    timedDoubles(record.startTime.toEpochMilli(), record.deltas, { it.time }, { it.delta.inCelsius })
}

internal fun BinaryReader.skinTemperatureRecord(frame: RecordFrame): SkinTemperatureRecord {
    val baseline = nullableDouble()?.let(Temperature::celsius)
    val measurementLocation = int()
    val deltas = timedDoubles(frame.startMillis) { time, value ->
        SkinTemperatureRecord.Delta(time = time, delta = TemperatureDelta.celsius(value))
    }
    return SkinTemperatureRecord(
        startTime = frame.start,
        startZoneOffset = frame.startOffset,
        endTime = frame.end,
        endZoneOffset = frame.endOffset,
        metadata = frame.metadata,
        deltas = deltas,
        baseline = baseline,
        measurementLocation = measurementLocation,
    )
}
