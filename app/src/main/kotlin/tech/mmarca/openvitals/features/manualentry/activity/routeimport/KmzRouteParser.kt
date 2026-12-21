package tech.mmarca.openvitals.features.manualentry.activity.routeimport

/** A KMZ describes one route. Prefer its primary document, then GPX, then the other KML files. */
internal object KmzRouteParser {
    fun parse(kmzBytes: ByteArray, fileName: String? = null): RouteFileImport {
        val candidates = mutableListOf<RouteArchiveEntry>()
        kmzBytes.forEachRouteEntry(
            entryLimit = MaxKmzRouteEntryBytes,
            sizeError = "KMZ route entry is too large.",
            accept = { it.hasExtension("gpx") || it.hasExtension("kml") },
        ) { candidates += it }
        require(candidates.isNotEmpty()) { "KMZ file must contain a .gpx or .kml route file." }
        candidates.sortWith(
            compareBy<RouteArchiveEntry>(
                { !it.name.equals("doc.kml", ignoreCase = true) },
                { !it.name.hasExtension("gpx") },
                { it.name },
            ),
        )
        var firstFailure: Exception? = null
        for (candidate in candidates) {
            val text = candidate.bytes.toString(Charsets.UTF_8)
            val name = fileName ?: candidate.name
            try {
                return if (candidate.name.hasExtension("gpx")) GpxRouteParser.parse(text, fileName = name)
                else KmlRouteParser.parse(text, fileName = name)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (firstFailure == null) firstFailure = error
            }
        }
        throw IllegalArgumentException(
            firstFailure?.message ?: "KMZ file must contain at least $MinRoutePoints route coordinates.",
            firstFailure,
        )
    }
}
