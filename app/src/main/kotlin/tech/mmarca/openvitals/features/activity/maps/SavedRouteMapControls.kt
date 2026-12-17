package tech.mmarca.openvitals.features.activity.maps

internal class SavedRouteMapControls(
    val edgeColors: IntArray?,
    val onSelectPoint: (Int) -> Unit,
)

internal const val RouteColorProperty = "route-color"
internal const val UnmeasuredRouteColor = "#63686E"
internal const val RouteTapRadiusDp = 28
