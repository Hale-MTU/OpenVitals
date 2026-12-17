package tech.mmarca.openvitals.features.activity

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Xml
import androidx.core.content.FileProvider
import org.xmlpull.v1.XmlSerializer
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.recordedPauseIntervals
import tech.mmarca.openvitals.core.geo.routeBreakIndexes
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.RoutePauseNamespace
import tech.mmarca.healthcalculations.insights.toContinuousRouteSegments
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.data.repository.ActivityMarkerPhotoFiles
import tech.mmarca.openvitals.data.repository.MaxMarkerPhotoBytes
import tech.mmarca.openvitals.data.repository.MaxMarkerPhotos
import tech.mmarca.openvitals.data.repository.encodeActivityMarkers
import tech.mmarca.openvitals.data.repository.isMarkerPhotoId
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.KmzMarkerDataName
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.KmzMarkerPhotoDataName
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.MaxKmzMarkers
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.MaxKmzRouteEntryBytes
import tech.mmarca.openvitals.features.manualentry.activity.routeimport.markerPhotoEntryName
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import tech.mmarca.openvitals.core.performance.offMainIo
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal enum class ActivityRouteExportFormat(
    val mimeType: String,
    val extension: String,
) {
    GPX(GpxMimeType, "gpx"),
    KML(KmlMimeType, "kml"),
    KMZ(KmzMimeType, "kmz"),
}

internal suspend fun Context.openActivityRouteInMap(
    workout: ExerciseData,
    routeGaps: List<RouteGap> = emptyList(),
    hideEndpoints: Boolean = false,
): Result<Unit> = offMainIo {
    createActivityRouteViewIntent(workout, routeGaps, hideEndpoints)
}.mapCatching { routeIntent ->
    startActivity(Intent.createChooser(routeIntent, getString(R.string.activity_route_open_chooser_title)))
}

internal suspend fun Context.saveActivityRouteExport(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    destination: Uri,
    markers: List<ActivityRecordingMarker> = emptyList(),
    includeMarkerPhotos: Boolean = false,
    routeGaps: List<RouteGap> = emptyList(),
    hideEndpoints: Boolean = false,
): Result<Unit> =
    offMainIo {
        contentResolver.writeFreshWorkoutDocument(destination) { output ->
            writeActivityRouteExport(workout, format, output, markers, includeMarkerPhotos, routeGaps, hideEndpoints)
        }
    }

/** Stages the route file in the cache and opens the share sheet. No toast: the chooser is the feedback. */
internal suspend fun Context.shareActivityRoute(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    markers: List<ActivityRecordingMarker> = emptyList(),
    includeMarkerPhotos: Boolean = false,
    routeGaps: List<RouteGap> = emptyList(),
    hideEndpoints: Boolean = false,
): Result<Unit> =
    offMainIo {
        createActivityRouteExportFile(workout, format, markers, includeMarkerPhotos, routeGaps, hideEndpoints)
    }.mapCatching { exportFile ->
        shareWorkoutFile(exportFile, format.mimeType, R.string.activity_route_share_chooser_title)
    }

private fun Context.createActivityRouteViewIntent(workout: ExerciseData, routeGaps: List<RouteGap>, hideEndpoints: Boolean): Intent {
    val exportFile = createActivityRouteExportFile(workout, ActivityRouteExportFormat.GPX, routeGaps = routeGaps, hideEndpoints = hideEndpoints)
    val uri = FileProvider.getUriForFile(
        this,
        "$packageName.fileprovider",
        exportFile,
    )
    return Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, GpxMimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        clipData = ClipData.newUri(contentResolver, exportFile.name, uri)
    }
}

private fun Context.createActivityRouteExportFile(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    markers: List<ActivityRecordingMarker> = emptyList(),
    includeMarkerPhotos: Boolean = false,
    routeGaps: List<RouteGap> = emptyList(),
    hideEndpoints: Boolean = false,
): File =
    File(cacheDir, RouteExportCacheDirectory)
        .stageWorkoutShare(workout.routeExportFileName(format, hideEndpoints)) { output ->
            writeActivityRouteExport(workout, format, output, markers, includeMarkerPhotos, routeGaps, hideEndpoints)
        }

/** Unattended and bulk route exports never receive markers or attachments. */
internal fun writeActivityRouteExport(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    output: OutputStream,
    routeGaps: List<RouteGap> = emptyList(),
    hideEndpoints: Boolean = false,
) {
    val route = workout.routeForOutput(routeGaps, hideEndpoints)
    writeActivityRouteExport(route.workout, format, output, emptyList(), route.gaps) { null }
}

private fun Context.writeActivityRouteExport(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    output: OutputStream,
    markers: List<ActivityRecordingMarker>,
    includeMarkerPhotos: Boolean,
    routeGaps: List<RouteGap>,
    hideEndpoints: Boolean,
) {
    if (hideEndpoints) {
        writeActivityRouteExport(workout, format, output, routeGaps, hideEndpoints = true)
        return
    }
    val photos = if (includeMarkerPhotos && format == ActivityRouteExportFormat.KMZ) ActivityMarkerPhotoFiles(this) else null
    writeActivityRouteExport(workout, format, output, markers, routeGaps) { photos?.read(it) }
}

private fun writeActivityRouteExport(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    output: OutputStream,
    markers: List<ActivityRecordingMarker>,
    routeGaps: List<RouteGap>,
    readPhoto: (String) -> ByteArray?,
) {
    val routePoints = workout.sortedRoutePointsForExport()
    when (format) {
        ActivityRouteExportFormat.GPX -> writeActivityRouteGpx(workout, routePoints, output, routeGaps = routeGaps)
        ActivityRouteExportFormat.KML -> output.write(activityRouteKml(workout, routePoints, emptyList(), emptySet(), routeGaps).toByteArray(Charsets.UTF_8))
        ActivityRouteExportFormat.KMZ -> writeActivityRouteKmz(workout, routePoints, output, markers, routeGaps, readPhoto)
    }
}

/** [serializer] is a parameter only so a JVM test can supply one. */
internal fun writeActivityRouteGpx(
    workout: ExerciseData,
    routePoints: List<ExerciseRoutePoint>,
    output: OutputStream,
    serializer: XmlSerializer = Xml.newSerializer(),
    routeGaps: List<RouteGap> = emptyList(),
) {
    serializer.setOutput(output, Charsets.UTF_8.name())
    serializer.startDocument(Charsets.UTF_8.name(), true)
    serializer.startTag(null, "gpx")
    serializer.attribute(null, "version", "1.1")
    serializer.attribute(null, "creator", "OpenVitals")
    serializer.attribute(null, "xmlns", GpxNamespace)
    val pauses = workout.recordedPauseIntervals()
    if (pauses.isNotEmpty()) serializer.attribute(null, "xmlns:ov", RoutePauseNamespace)

    serializer.startTag(null, "trk")
    workout.title?.takeIf { it.isNotBlank() }?.let { title ->
        serializer.textElement("name", title)
    }
    workout.notes?.takeIf { it.isNotBlank() }?.let { notes ->
        serializer.textElement("desc", notes)
    }
    if (pauses.isNotEmpty()) {
        serializer.startTag(null, "extensions")
        pauses.forEach { pause ->
            serializer.startTag(null, "ov:pause")
            serializer.attribute(null, "start", pause.startTime.toString())
            serializer.attribute(null, "end", pause.endTime.toString())
            serializer.endTag(null, "ov:pause")
        }
        serializer.endTag(null, "extensions")
    }
    routePoints.toContinuousRouteSegments(workout.routeBreakIndexes(routePoints, routeGaps)).forEach { segment ->
        serializer.startTag(null, "trkseg")
        segment.forEach { point ->
            serializer.startTag(null, "trkpt")
            serializer.attribute(null, "lat", point.latitude.toRouteCoordinate())
            serializer.attribute(null, "lon", point.longitude.toRouteCoordinate())
            point.altitudeMeters?.let { altitude ->
                serializer.textElement("ele", altitude.toRouteDecimal())
            }
            serializer.textElement("time", point.time.toString())
            serializer.endTag(null, "trkpt")
        }
        serializer.endTag(null, "trkseg")
    }
    serializer.endTag(null, "trk")
    serializer.endTag(null, "gpx")
    serializer.endDocument()
    serializer.flush()
}

internal fun writeActivityRouteKmz(
    workout: ExerciseData,
    routePoints: List<ExerciseRoutePoint>,
    output: OutputStream,
    markers: List<ActivityRecordingMarker> = emptyList(),
    routeGaps: List<RouteGap> = emptyList(),
    readPhoto: (String) -> ByteArray? = { null },
) {
    require(markers.size <= MaxKmzMarkers) { "Too many markers for KMZ export." }
    val photos = markers.asSequence().mapNotNull { it.photoId?.takeIf(String::isMarkerPhotoId) }
        .distinct().take(MaxMarkerPhotos).mapNotNull { id ->
            readPhoto(id)?.takeIf { it.size in 1..MaxMarkerPhotoBytes }?.let { id to it }
        }.toMap()

    val kml = activityRouteKml(workout, routePoints, markers, photos.keys, routeGaps).toByteArray(Charsets.UTF_8)
    require(kml.size <= MaxKmzRouteEntryBytes) { "KMZ route entry is too large." }
    // Close the deflater, not the caller's destination.
    ZipOutputStream(object : FilterOutputStream(output) {
        override fun close() = flush()
        override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
    }).use { zip ->
        zip.putNextEntry(ZipEntry(KmzDocumentFileName))
        zip.write(kml)
        zip.closeEntry()
        photos.forEach { (id, bytes) ->
            zip.putNextEntry(ZipEntry(markerPhotoEntryName(id)))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
}

private fun activityRouteKml(
    workout: ExerciseData,
    routePoints: List<ExerciseRoutePoint>,
    markers: List<ActivityRecordingMarker>,
    photoIds: Set<String>,
    routeGaps: List<RouteGap>,
): String {
    val title = workout.title?.takeIf { it.isNotBlank() }
    val notes = workout.notes?.takeIf { it.isNotBlank() }
    val pauses = workout.recordedPauseIntervals()
    return buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append('\n')
        append("<kml xmlns=\"$KmlNamespace\" xmlns:gx=\"$KmlGxNamespace\"")
        if (pauses.isNotEmpty()) append(" xmlns:ov=\"$RoutePauseNamespace\"")
        append('>')
        append('\n')
        append("  <Document>\n")
        title?.let { append("    <name>${it.routeXmlEscaped()}</name>\n") }
        append("    <Placemark>\n")
        title?.let { append("      <name>${it.routeXmlEscaped()}</name>\n") }
        notes?.let { append("      <description>${it.routeXmlEscaped()}</description>\n") }
        if (pauses.isNotEmpty()) {
            append("      <ExtendedData>\n")
            pauses.forEach { pause ->
                append("""        <ov:pause start="${pause.startTime}" end="${pause.endTime}"/>""")
                append('\n')
            }
            append("      </ExtendedData>\n")
        }
        val segments = routePoints.toContinuousRouteSegments(workout.routeBreakIndexes(routePoints, routeGaps))
        val hasGaps = segments.size > 1
        if (hasGaps) append("      <gx:MultiTrack><gx:interpolate>0</gx:interpolate>\n")
        segments.forEach { segment ->
            append("      <gx:Track>\n")
            segment.forEach { append("        <when>${it.time}</when>\n") }
            segment.forEach { point ->
                append(
                    "        <gx:coord>${point.longitude.toRouteCoordinate()} " +
                        "${point.latitude.toRouteCoordinate()} " +
                        "${(point.altitudeMeters ?: 0.0).toRouteDecimal()}</gx:coord>\n",
                )
            }
            append("      </gx:Track>\n")
        }
        if (hasGaps) append("      </gx:MultiTrack>\n")
        append("    </Placemark>\n")
        markers.forEach { marker -> appendKmzMarker(marker, marker.photoId?.takeIf { it in photoIds }) }
        append("  </Document>\n")
        append("</kml>\n")
    }
}

private fun StringBuilder.appendKmzMarker(marker: ActivityRecordingMarker, photoId: String?) {
    val photoPath = photoId?.let(::markerPhotoEntryName)
    append("    <Placemark>\n")
    append("      <name>${marker.name.routeXmlEscaped()}</name>\n")
    // A KML viewer may render the description as HTML. Only the generated relative image is markup.
    val description = marker.note.routeXmlEscaped() + photoPath?.let { "<br><img src=\"$it\">" }.orEmpty()
    if (description.isNotEmpty()) append("      <description>${description.routeXmlEscaped()}</description>\n")
    append("      <TimeStamp><when>${marker.time}</when></TimeStamp>\n")
    append("      <ExtendedData>\n")
    val encoded = listOf(marker.copy(photoId = null)).encodeActivityMarkers().routeXmlEscaped()
    append("        <Data name=\"$KmzMarkerDataName\"><value>$encoded</value></Data>\n")
    if (photoPath != null) {
        append("        <Data name=\"$KmzMarkerPhotoDataName\"><value>$photoPath</value></Data>\n")
    }
    append("      </ExtendedData>\n")
    append("      <Point><coordinates>${marker.longitude},${marker.latitude},${marker.altitudeMeters ?: 0.0}</coordinates></Point>\n")
    append("    </Placemark>\n")
}

private fun XmlSerializer.textElement(name: String, value: String) {
    startTag(null, name)
    text(value)
    endTag(null, name)
}

internal fun ExerciseData.routeExportFileName(format: ActivityRouteExportFormat, hideEndpoints: Boolean = false): String =
    if (hideEndpoints) "activity-route.${format.extension}" else exportFileName(format.extension, "activity-route")

/** Shared by the route and workout exports: sanitized title, start time, extension. */
internal fun ExerciseData.exportFileName(extension: String, fallbackName: String): String {
    val titlePart = title
        ?.takeIf { it.isNotBlank() }
        ?.sanitizeRouteFileName(fallbackName)
        ?: fallbackName
    val timePart = startTime
        .atZone(ZoneId.systemDefault())
        .format(RouteExportTimeFormatter)
    return "$titlePart-$timePart.$extension"
}

internal fun ExerciseData.sortedRoutePointsForExport(): List<ExerciseRoutePoint> {
    val routePoints = route.points.sortedBy { it.time }
    require(routePoints.isNotEmpty()) { "Activity has no route points to export." }
    return routePoints
}

private fun String.sanitizeRouteFileName(fallbackName: String): String =
    trim()
        .lowercase(Locale.US)
        .replace(UnsafeRouteFileNameChars, "-")
        .trim('-')
        .take(MaxRouteFileNamePrefixLength)
        .ifBlank { fallbackName }

private fun Double.toRouteCoordinate(): String =
    "%.7f".format(Locale.US, this)

private fun Double.toRouteDecimal(): String =
    "%.2f".format(Locale.US, this)

private fun String.routeXmlEscaped(): String =
    buildString(length) {
        this@routeXmlEscaped.forEach { char ->
            append(
                when (char) {
                    '&' -> "&amp;"
                    '<' -> "&lt;"
                    '>' -> "&gt;"
                    '"' -> "&quot;"
                    '\'' -> "&apos;"
                    else -> if (char >= ' ' && char != '\uFFFE' && char != '\uFFFF' || char in "\t\n\r") char else ' '
                }
            )
        }
    }

private const val GpxMimeType = "application/gpx+xml"
private const val KmlMimeType = "application/vnd.google-earth.kml+xml"
private const val KmzMimeType = "application/vnd.google-earth.kmz"
private const val GpxNamespace = "http://www.topografix.com/GPX/1/1"
private const val KmlNamespace = "http://www.opengis.net/kml/2.2"
private const val KmlGxNamespace = "http://www.google.com/kml/ext/2.2"
private const val KmzDocumentFileName = "doc.kml"
internal const val RouteExportCacheDirectory = "route_exports"
private const val MaxRouteFileNamePrefixLength = 48
private val RouteExportTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
private val UnsafeRouteFileNameChars = Regex("[^a-z0-9._-]+")
