package tech.mmarca.openvitals.features.manualentry.activity.routeimport

import org.w3c.dom.Element
import tech.mmarca.healthcalculations.model.ActivityPauseInterval

internal const val RoutePauseNamespace = "https://openvitals.app/xml/route/1"

internal fun Element?.openVitalsPauseIntervals(): List<ActivityPauseInterval> {
    val pauses = this?.directChildren("pause").orEmpty()
        .filter { it.namespaceURI == RoutePauseNamespace }
    val intervals = pauses.mapNotNull { element ->
        val start = element.getAttribute("start").toInstantOrNull() ?: return@mapNotNull null
        val end = element.getAttribute("end").toInstantOrNull() ?: return@mapNotNull null
        if (start < end) ActivityPauseInterval(start, end) else null
    }.sortedBy { it.startTime }
    return intervals.takeIf { it.size == pauses.size && it.zipWithNext().none { (a, b) -> a.endTime > b.startTime } }
        .orEmpty()
}
