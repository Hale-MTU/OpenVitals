package tech.mmarca.openvitals.healthconnect

import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Velocity
import androidx.health.connect.client.units.meters
import java.time.Duration
import java.time.ZoneId
import tech.mmarca.openvitals.core.geo.RouteDistanceInterval
import tech.mmarca.openvitals.core.geo.RouteProgress
import tech.mmarca.openvitals.domain.model.ActivityWriteRequest
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer

/*
 * What a workout with a route stores beside it, so an app that charts speed or distance over
 * time sees the workout as it went. A phone recording used to store the route and one
 * distance for the whole session, and nothing measured speed without a sensor. Health Sync
 * built the speed it hands Intervals.icu from that: the whole distance in the first minute,
 * zero after it, and one minute of moving time (#444).
 */

/** The client-id kind of the speed read off the route. */
internal const val RouteSpeedKind = "gps_speed"

/**
 * [meters] in one record a minute, each the share the route covered in it, or one record for
 * the session when there is no route to share it by. [metadata] numbers them from 0.
 */
internal fun ActivityWriteRequest.toDistanceRecords(
    meters: Double,
    zone: ZoneId,
    metadata: (index: Int) -> Metadata,
): List<DistanceRecord> =
    (RouteProgress.of(routePoints)?.distanceIntervals(startTime, endTime, meters).orEmpty())
        .ifEmpty { listOf(RouteDistanceInterval(startTime, endTime, meters)) }
        .mapIndexed { index, interval ->
            DistanceRecord(
                startTime = interval.start,
                startZoneOffset = zone.rules.getOffset(interval.start),
                endTime = interval.end,
                endZoneOffset = zone.rules.getOffset(interval.end),
                distance = interval.meters.meters,
                metadata = metadata(index),
            )
        }

/**
 * The speed along the route, a sample a second, for a workout no sensor measured speed in.
 * Null with a sensor's speed, or without a route that goes anywhere. A long workout samples
 * less often, to stay inside the cap the sensor series keep.
 */
internal fun ActivityWriteRequest.toRouteSpeedRecord(zone: ZoneId, metadata: Metadata): SpeedRecord? {
    if (bleSamples.speedSamples.isNotEmpty()) return null
    val progress = RouteProgress.of(routePoints) ?: return null
    val seconds = Duration.between(startTime, endTime).seconds
    val cap = BleRecordingSampleBuffer.MaxSamplesPerSeries.toLong()
    val stepSeconds = ((seconds + cap - 1) / cap).coerceAtLeast(1L)
    val speeds = progress.speeds(startTime, endTime, step = Duration.ofSeconds(stepSeconds))
    if (speeds.isEmpty()) return null
    return SpeedRecord(
        startTime = startTime,
        startZoneOffset = zone.rules.getOffset(startTime),
        endTime = endTime,
        endZoneOffset = zone.rules.getOffset(endTime),
        samples = speeds.map { SpeedRecord.Sample(time = it.time, speed = Velocity.metersPerSecond(it.metersPerSecond)) },
        metadata = metadata,
    )
}
