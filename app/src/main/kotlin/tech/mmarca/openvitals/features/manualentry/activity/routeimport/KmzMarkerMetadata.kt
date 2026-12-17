package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import org.w3c.dom.Document
import org.w3c.dom.Element
import tech.mmarca.openvitals.data.repository.MaxMarkerPhotos
import tech.mmarca.openvitals.data.repository.decodeActivityMarkers
import tech.mmarca.openvitals.data.repository.isMarkerPhotoId
import tech.mmarca.openvitals.domain.model.ActivityRecordingMarker

internal const val KmzMarkerDataName = "openvitals-marker-v1"
internal const val KmzMarkerPhotoDataName = "openvitals-marker-photo"
internal const val MaxKmzMarkers = 1_000
private const val MarkerPhotoPathPrefix = "marker-photos/"
private const val MarkerPhotoPathSuffix = ".jpg"

internal fun markerPhotoEntryName(photoId: String): String {
    require(photoId.isMarkerPhotoId())
    return "$MarkerPhotoPathPrefix$photoId$MarkerPhotoPathSuffix"
}

internal fun String.kmzPhotoId(): String? =
    takeIf { it.startsWith(MarkerPhotoPathPrefix) && it.endsWith(MarkerPhotoPathSuffix) }
        ?.removePrefix(MarkerPhotoPathPrefix)?.removeSuffix(MarkerPhotoPathSuffix)?.takeIf(String::isMarkerPhotoId)

/** Read only authored marker fields. Descriptions, links, icons and other KML resources are never resolved. */
internal fun Document.kmzMarkers(): List<ActivityRecordingMarker> {
    val markerIds = mutableSetOf<String>()
    var photoCount = 0
    return elementsByLocalName("Placemark").asSequence()
        .mapNotNull { placemark ->
            val data = placemark.directChildElement("ExtendedData") ?: return@mapNotNull null
            val fields = (0 until data.childNodes.length).mapNotNull {
                data.childNodes.item(it) as? Element
            }.filter { it.localName == "Data" }
            val encoded = fields.firstOrNull { it.getAttribute("name") == KmzMarkerDataName }
                ?.directChildText("value") ?: return@mapNotNull null
            val marker = encoded.decodeActivityMarkers().singleOrNull() ?: return@mapNotNull null
            if (marker.id.length > 128 || marker.latitude !in -90.0..90.0 || marker.longitude !in -180.0..180.0) {
                return@mapNotNull null
            }
            if (!markerIds.add(marker.id)) return@mapNotNull null
            val photoId = if (photoCount < MaxMarkerPhotos) {
                fields.firstOrNull { it.getAttribute("name") == KmzMarkerPhotoDataName }
                    ?.directChildText("value")?.kmzPhotoId()?.also { photoCount++ }
            } else null
            marker.copy(photoId = photoId)
        }
        .take(MaxKmzMarkers)
        .toList()
}
