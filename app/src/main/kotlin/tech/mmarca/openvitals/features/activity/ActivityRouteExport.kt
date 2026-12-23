package tech.mmarca.openvitals.features.activity

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Xml
import androidx.core.content.FileProvider
import org.xmlpull.v1.XmlSerializer
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.export.stageExport
import tech.mmarca.healthcalculations.insights.toContinuousRouteSegments
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import java.io.ByteArrayOutputStream
import java.io.File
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
    KMZ(KmzMimeType, "kmz"),
}

/** [routeGapMeters] is the recording setting the route's breaks are found by; see [routeGapBreakIndexes]. */
internal suspend fun Context.openActivityRouteInMap(workout: ExerciseData, routeGapMeters: Int?): Result<Unit> =
    offMainIo { createActivityRouteViewIntent(workout, routeGapMeters) }.mapCatching { routeIntent ->
        startActivity(
            Intent.createChooser(
                routeIntent,
                getString(R.string.activity_route_open_chooser_title),
            )
        )
    }

internal suspend fun Context.saveActivityRouteExport(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    destination: Uri,
    routeGapMeters: Int?,
    endsHidden: Boolean,
): Result<Unit> =
    offMainIo {
        // "wt": "w" may leave the end of a longer file that is replaced, with the last points of a whole route.
        contentResolver.openOutputStream(destination, "wt")?.use { output ->
            writeActivityRouteExport(
                workout = workout,
                format = format,
                output = output,
                routeGapMeters = routeGapMeters,
                endsHidden = endsHidden,
            )
        } ?: error("Unable to open export destination.")
    }

/** Stages the route file in the cache and opens the share sheet. No toast: the chooser is the feedback. */
internal suspend fun Context.shareActivityRoute(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    routeGapMeters: Int?,
    endsHidden: Boolean,
): Result<Unit> =
    offMainIo { createActivityRouteExportFile(workout, format, routeGapMeters, endsHidden) }.mapCatching { exportFile ->
        val uri = FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            exportFile,
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(contentResolver, exportFile.name, uri)
        }
        startActivity(
            Intent.createChooser(
                shareIntent,
                getString(R.string.activity_route_share_chooser_title),
            )
        )
    }

private fun Context.createActivityRouteViewIntent(workout: ExerciseData, routeGapMeters: Int?): Intent {
    // The option belongs to the export card: a map app on this phone gets the whole route.
    val exportFile = createActivityRouteExportFile(workout, ActivityRouteExportFormat.GPX, routeGapMeters, endsHidden = false)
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
    routeGapMeters: Int?,
    endsHidden: Boolean,
): File =
    File(cacheDir, RouteExportCacheDirectory)
        .stageExport(workout.routeExportFileName(format, endsHidden)) { output ->
            writeActivityRouteExport(
                workout = workout,
                format = format,
                output = output,
                routeGapMeters = routeGapMeters,
                endsHidden = endsHidden,
            )
        }

internal fun writeActivityRouteExport(
    workout: ExerciseData,
    format: ActivityRouteExportFormat,
    output: OutputStream,
    routeGapMeters: Int?,
    endsHidden: Boolean = false,
) {
    val hidden = if (endsHidden) checkNotNull(workout.withoutRouteEnds()) else null
    val exported = hidden?.workout ?: workout
    val routePoints = exported.sortedRoutePointsForExport()
    val routeBreakIndexes = (routePoints.routeGapBreakIndexes(routeGapMeters) + hidden?.breakIndexes.orEmpty()).distinct().sorted()
    when (format) {
        ActivityRouteExportFormat.GPX -> writeActivityRouteGpx(exported, routePoints, output, routeBreakIndexes)
        ActivityRouteExportFormat.KMZ -> writeActivityRouteKmz(exported, routePoints, output, routeBreakIndexes)
    }
}

/**
 * One `trkseg` per stretch of [routePoints] between [routeBreakIndexes], so a map app leaves the
 * gaps open. [serializer] is a parameter only so a JVM test can supply one.
 */
internal fun writeActivityRouteGpx(
    workout: ExerciseData,
    routePoints: List<ExerciseRoutePoint>,
    output: OutputStream,
    routeBreakIndexes: List<Int> = emptyList(),
    serializer: XmlSerializer = Xml.newSerializer(),
) {
    serializer.setOutput(output, Charsets.UTF_8.name())
    serializer.startDocument(Charsets.UTF_8.name(), true)
    serializer.startTag(null, "gpx")
    serializer.attribute(null, "version", "1.1")
    serializer.attribute(null, "creator", "OpenVitals")
    serializer.attribute(null, "xmlns", GpxNamespace)

    serializer.startTag(null, "trk")
    workout.title?.takeIf { it.isNotBlank() }?.let { title ->
        serializer.textElement("name", title)
    }
    workout.notes?.takeIf { it.isNotBlank() }?.let { notes ->
        serializer.textElement("desc", notes)
    }
    routePoints.toContinuousRouteSegments(routeBreakIndexes).forEach { segment ->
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
    routeBreakIndexes: List<Int> = emptyList(),
) {
    val kmlOutput = ByteArrayOutputStream()
    writeActivityRouteKml(
        workout = workout,
        routeSegments = routePoints.toContinuousRouteSegments(routeBreakIndexes),
        output = kmlOutput,
    )

    val zip = ZipOutputStream(output)
    zip.putNextEntry(ZipEntry(KmzDocumentFileName))
    zip.write(kmlOutput.toByteArray())
    zip.closeEntry()
    zip.finish()
}

/** One `gx:Track`; a route with breaks is a `gx:MultiTrack` of them, not joined across the gaps. */
private fun writeActivityRouteKml(
    workout: ExerciseData,
    routeSegments: List<List<ExerciseRoutePoint>>,
    output: OutputStream,
) {
    val title = workout.title?.takeIf { it.isNotBlank() }
    val notes = workout.notes?.takeIf { it.isNotBlank() }
    val kml = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""")
        append('\n')
        append("""<kml xmlns="$KmlNamespace" xmlns:gx="$KmlGxNamespace">""")
        append('\n')
        append("  <Document>\n")
        title?.let { append("    <name>${it.routeXmlEscaped()}</name>\n") }
        append("    <Placemark>\n")
        title?.let { append("      <name>${it.routeXmlEscaped()}</name>\n") }
        notes?.let { append("      <description>${it.routeXmlEscaped()}</description>\n") }
        val isMultiTrack = routeSegments.size > 1
        val indent = if (isMultiTrack) "  " else ""
        if (isMultiTrack) {
            append("      <gx:MultiTrack>\n")
            append("        <gx:interpolate>0</gx:interpolate>\n")
        }
        routeSegments.forEach { segment ->
            append("$indent      <gx:Track>\n")
            segment.forEach { point ->
                append("$indent        <when>${point.time}</when>\n")
                append(
                    "$indent        <gx:coord>${point.longitude.toRouteCoordinate()} " +
                        "${point.latitude.toRouteCoordinate()} " +
                        "${(point.altitudeMeters ?: 0.0).toRouteDecimal()}</gx:coord>\n",
                )
            }
            append("$indent      </gx:Track>\n")
        }
        if (isMultiTrack) append("      </gx:MultiTrack>\n")
        append("    </Placemark>\n")
        append("  </Document>\n")
        append("</kml>\n")
    }
    output.write(kml.toByteArray(Charsets.UTF_8))
}

private fun XmlSerializer.textElement(name: String, value: String) {
    startTag(null, name)
    text(value)
    endTag(null, name)
}

internal fun ExerciseData.routeExportFileName(format: ActivityRouteExportFormat, endsHidden: Boolean = false): String =
    exportFileName(extension = format.extension, fallbackName = "activity-route", endsHidden = endsHidden)

/**
 * Shared by the route and workout exports: sanitized title, start time, extension. With
 * [endsHidden] the start is the one in the file. That file also has a name of its own: an app that
 * was given it may still read its path later, and must not find the whole route there.
 */
internal fun ExerciseData.exportFileName(extension: String, fallbackName: String, endsHidden: Boolean = false): String {
    val titlePart = title
        ?.takeIf { it.isNotBlank() }
        ?.sanitizeRouteFileName(fallbackName)
        ?: fallbackName
    val timePart = (if (endsHidden) checkNotNull(withoutRouteEnds()).workout.startTime else startTime)
        .atZone(ZoneId.systemDefault())
        .format(RouteExportTimeFormatter)
    return "$titlePart-$timePart${if (endsHidden) "-ends-hidden" else ""}.$extension"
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
                    else -> char
                }
            )
        }
    }

private const val GpxMimeType = "application/gpx+xml"
private const val KmzMimeType = "application/vnd.google-earth.kmz"
private const val GpxNamespace = "http://www.topografix.com/GPX/1/1"
private const val KmlNamespace = "http://www.opengis.net/kml/2.2"
private const val KmlGxNamespace = "http://www.google.com/kml/ext/2.2"
private const val KmzDocumentFileName = "doc.kml"
internal const val RouteExportCacheDirectory = "route_exports"
private const val MaxRouteFileNamePrefixLength = 48
private val RouteExportTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
private val UnsafeRouteFileNameChars = Regex("[^a-z0-9._-]+")
