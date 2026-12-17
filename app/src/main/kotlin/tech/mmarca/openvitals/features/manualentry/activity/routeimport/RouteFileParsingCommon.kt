package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import tech.mmarca.openvitals.features.manualentry.*
import tech.mmarca.openvitals.features.manualentry.activity.*
import tech.mmarca.openvitals.features.manualentry.activity.recording.*
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.*
import tech.mmarca.openvitals.features.manualentry.body.*
import tech.mmarca.openvitals.features.manualentry.hydration.*
import tech.mmarca.openvitals.features.manualentry.mindfulness.*
import tech.mmarca.openvitals.features.manualentry.vitals.*



import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.healthcalculations.insights.RouteElevation
import tech.mmarca.healthcalculations.insights.toContinuousRouteSegments
import tech.mmarca.healthcalculations.model.ActivityPauseInterval
import tech.mmarca.openvitals.core.geo.pauseRouteBreakIndexes
import tech.mmarca.openvitals.core.geo.routeElevationGainWithoutBridges
import tech.mmarca.openvitals.core.geo.routeGapsAt
import tech.mmarca.openvitals.core.geo.routeStorageTime
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint

internal data class RouteFileMetadata(
    val name: String?,
    val description: String?,
    val type: String?,
)

internal data class MutableRoutePoint(
    val latitude: Double?,
    val longitude: Double?,
    var elevationMeters: Double? = null,
    var time: Instant? = null,
)

internal fun buildRouteImport(
    fileName: String?,
    points: List<ExerciseRoutePoint>,
    metadata: RouteFileMetadata,
    hasRecordedTimestamps: Boolean = true,
    hasImportedTimeRange: Boolean = true,
    routeBreakIndexes: List<Int> = emptyList(),
    pauseIntervals: List<ActivityPauseInterval> = emptyList(),
): RouteFileImport {
    val sortedPoints = if (routeBreakIndexes.isEmpty()) points.sortedBy { it.time }.distinctBy { it.time } else points
    require(sortedPoints.size >= MinRoutePoints) {
        "Route must contain at least $MinRoutePoints unique location points."
    }
    val breaks = (routeBreakIndexes + sortedPoints.pauseRouteBreakIndexes(pauseIntervals)).distinct().sorted()
    return RouteFileImport(
        fileName = fileName,
        points = sortedPoints,
        distanceMeters = sortedPoints.toContinuousRouteSegments(breaks).sumOf(::routeDistanceMeters),
        elevationGainedMeters = sortedPoints.routeElevationGainWithoutBridges(breaks),
        startTime = minOf(sortedPoints.first().time, pauseIntervals.firstOrNull()?.startTime ?: sortedPoints.first().time),
        endTime = maxOf(sortedPoints.last().time, pauseIntervals.lastOrNull()?.endTime ?: sortedPoints.last().time),
        name = metadata.name,
        description = metadata.description,
        type = metadata.type,
        hasRecordedTimestamps = hasRecordedTimestamps,
        hasImportedTimeRange = hasImportedTimeRange,
        routeGaps = sortedPoints.routeGapsAt(routeBreakIndexes),
        pauseIntervals = pauseIntervals,
    )
}

internal fun buildSegmentedRouteImport(
    fileName: String?,
    legs: List<List<ExerciseRoutePoint>>,
    metadata: RouteFileMetadata,
    pauseIntervals: List<ActivityPauseInterval>,
): RouteFileImport {
    val nonEmpty = legs.filter { it.isNotEmpty() }
    if (nonEmpty.size <= 1) {
        return buildRouteImport(fileName, nonEmpty.flatten(), metadata, pauseIntervals = pauseIntervals)
    }

    // Health Connect sorts one flat trace by time. Do not invent a chronology or lose a leg.
    val points = nonEmpty.flatten()
    require((1 until points.size).all { points[it - 1].time.routeStorageTime() < points[it].time.routeStorageTime() }) {
        "Route legs must have strictly increasing timestamps without overlapping or touching endpoints."
    }
    var index = 0
    val breaks = nonEmpty.dropLast(1).map { leg ->
        index += leg.size
        index
    }
    return buildRouteImport(fileName, points, metadata, routeBreakIndexes = breaks, pauseIntervals = pauseIntervals)
}

internal fun Document.elementsByLocalName(localName: String): List<Element> {
    val namespaced = getElementsByTagNameNS("*", localName)
    val plain = if (namespaced.length == 0) getElementsByTagName(localName) else namespaced
    return List(plain.length) { index -> plain.item(index) }
        .filterIsInstance<Element>()
}

internal fun Element.directChildElement(localName: String): Element? {
    return List(childNodes.length) { index -> childNodes.item(index) }
        .filterIsInstance<Element>()
        .firstOrNull { child ->
            child.localName == localName || child.nodeName == localName || child.nodeName.endsWith(":$localName")
        }
}

internal fun Element.directChildren(localName: String): List<Element> {
    return List(childNodes.length) { index -> childNodes.item(index) }
        .filterIsInstance<Element>()
        .filter { child ->
            child.localName == localName || child.nodeName == localName || child.nodeName.endsWith(":$localName")
        }
}

internal fun Element.directChildTexts(localName: String): List<String> =
    directChildren(localName).mapNotNull { it.textContent.cleanText() }

internal fun Element.directChildText(localName: String): String? =
    directChildTexts(localName).firstOrNull()

internal fun Element.ancestorByLocalName(localName: String): Element? {
    var candidate = parentNode
    while (candidate != null) {
        if (candidate is Element && (candidate.localName == localName || candidate.nodeName == localName)) {
            return candidate
        }
        candidate = candidate.parentNode
    }
    return null
}

internal fun String?.cleanText(): String? =
    this?.trim()?.takeIf { it.isNotBlank() }

internal fun routeDocumentBuilderFactory(): DocumentBuilderFactory =
    DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
        trySetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        trySetFeature("http://xml.org/sax/features/external-general-entities", false)
        trySetFeature("http://xml.org/sax/features/external-parameter-entities", false)
        trySetFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    }

private fun DocumentBuilderFactory.trySetFeature(name: String, value: Boolean) {
    runCatching { setFeature(name, value) }
}

internal fun String.toInstantOrNull(): Instant? =
    runCatching { Instant.parse(this) }
        .recoverCatching { java.time.OffsetDateTime.parse(this).toInstant() }
        .getOrNull()

internal fun List<MutableRoutePoint>.toRoutePoints(): List<ExerciseRoutePoint> =
    mapNotNull { point ->
        val time = point.time ?: return@mapNotNull null
        val latitude = point.latitude?.takeIf { it in MinLatitude..MaxLatitude } ?: return@mapNotNull null
        val longitude = point.longitude?.takeIf { it in MinLongitude..MaxLongitude } ?: return@mapNotNull null
        ExerciseRoutePoint(
            time = time,
            latitude = latitude,
            longitude = longitude,
            altitudeMeters = point.elevationMeters,
            horizontalAccuracyMeters = null,
            verticalAccuracyMeters = null,
        )
    }

internal fun ByteArray.isZipArchive(): Boolean =
    size >= 4 && this[0] == 0x50.toByte() && this[1] == 0x4B.toByte()

internal fun String?.hasExtension(extension: String): Boolean =
    this?.substringAfterLast('.', missingDelimiterValue = "")
        ?.equals(extension, ignoreCase = true) == true

internal fun InputStream.readBytesBounded(maxBytes: Int, message: String): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = read(buffer)
        if (read == -1) break
        total += read
        if (total > maxBytes) {
            throw IllegalArgumentException(message)
        }
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

internal fun routeDistanceMeters(points: List<ExerciseRoutePoint>): Double =
    points.zipWithNext().sumOf { (start, end) ->
        haversineMeters(
            startLatitude = start.latitude,
            startLongitude = start.longitude,
            endLatitude = end.latitude,
            endLongitude = end.longitude,
        )
    }

/** Through the smoothing filter, as a recording is; a raw sum banks GPS noise. */
internal fun routeElevationGainMeters(points: List<ExerciseRoutePoint>): Double =
    RouteElevation.routeElevationGain(points)

internal const val MinRoutePoints = 2
internal const val MaxRouteFileBytes = 15 * 1024 * 1024
internal const val MaxKmzRouteEntryBytes = 15 * 1024 * 1024
internal const val MinLatitude = -90.0
internal const val MaxLatitude = 90.0
internal const val MinLongitude = -180.0
internal const val MaxLongitude = 180.0
