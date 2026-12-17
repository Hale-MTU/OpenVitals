package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import tech.mmarca.openvitals.data.repository.MaxMarkerPhotoBytes
import tech.mmarca.openvitals.data.repository.MaxMarkerPhotos

internal object KmzRouteParser {
    fun parse(kmzBytes: ByteArray, fileName: String? = null): RouteFileImport {
        val (candidates, photos) = kmzBytes.readKmz()
        require(candidates.isNotEmpty()) { "KMZ file must contain a .gpx or .kml route file." }
        val failures = mutableListOf<Throwable>()
        candidates.sortedWith(routeCandidateComparator()).forEach { (name, bytes) ->
            val result = runCatching {
                val text = bytes.toString(Charsets.UTF_8)
                require(!text.contains("<!DOCTYPE", ignoreCase = true)) { "KMZ document types are not supported." }
                if (name.hasExtension("gpx")) {
                    GpxRouteParser.parse(text, fileName = fileName ?: name)
                } else {
                    KmlRouteParser.parse(text, fileName = fileName ?: name, includeMarkers = true)
                }
            }
            result.onSuccess { route ->
                val linkedPhotos = route.markers.mapNotNullTo(mutableSetOf()) { it.photoId }
                return route.copy(kmzPhotoEntries = photos.filterKeys { it in linkedPhotos })
            }
            result.onFailure(failures::add)
        }
        throw IllegalArgumentException(
            failures.firstOrNull()?.message ?: "KMZ file must contain at least $MinRoutePoints route coordinates.",
        )
    }
}

private data class ZipRouteCandidate(val name: String, val bytes: ByteArray)

private fun ByteArray.readKmz(): Pair<List<ZipRouteCandidate>, Map<String, ByteArray>> {
    val candidates = mutableListOf<ZipRouteCandidate>()
    val photos = mutableMapOf<String, ByteArray>()
    val seenPhotos = mutableSetOf<String>()
    var expandedBytes = 0
    var entryCount = 0
    val buffer = ByteArray(8192)
    ZipInputStream(ByteArrayInputStream(this)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            require(++entryCount <= MaxKmzEntries) { "KMZ has too many entries." }
            val name = entry.name
            val isRoute = !entry.isDirectory && name.isSafeKmzPath() &&
                (name.hasExtension("gpx") || name.hasExtension("kml"))
            val photoId = name.kmzPhotoId()
            val isPhoto = photoId != null && seenPhotos.add(photoId) && photos.size < MaxMarkerPhotos
            if (photoId != null && !isPhoto) photos.remove(photoId)
            val limit = if (isRoute) MaxKmzRouteEntryBytes else MaxMarkerPhotoBytes
            val output = if (isRoute || isPhoto) ByteArrayOutputStream() else null
            var size = 0
            while (true) {
                val read = zip.read(buffer)
                if (read < 0) break
                size += read
                expandedBytes += read
                require(expandedBytes <= MaxKmzExpandedBytes) { "Expanded KMZ is too large." }
                require(!isRoute || size <= limit) { "KMZ route entry is too large." }
                if (size <= limit) output?.write(buffer, 0, read)
            }
            if (output != null && size <= limit) {
                if (isRoute) candidates += ZipRouteCandidate(name, output.toByteArray())
                else if (photoId != null) photos[photoId] = output.toByteArray()
            }
            zip.closeEntry()
        }
    }
    return candidates to photos
}

private fun String.isSafeKmzPath(): Boolean = '\\' !in this && ':' !in this &&
    split('/').none { it.isEmpty() || it == "." || it == ".." }

private fun routeCandidateComparator(): Comparator<ZipRouteCandidate> = compareBy(
    { if (it.name.equals("doc.kml", ignoreCase = true)) 0 else 1 },
    { if (it.name.hasExtension("gpx")) 0 else 1 },
    { it.name },
)

private const val MaxKmzEntries = 512
private const val MaxKmzExpandedBytes = 32 * 1024 * 1024
