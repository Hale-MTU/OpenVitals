package tech.mmarca.openvitals.features.activity.maps

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource

internal fun ensureRouteSources(style: Style) {
    if (style.getSource(PlannedRouteSourceId) == null) {
        style.addSource(GeoJsonSource(PlannedRouteSourceId, plannedRouteFeatureCollection(null)))
    }
    if (style.getSource(PlannedArrowShaftsSourceId) == null) {
        style.addSource(
            GeoJsonSource(
                PlannedArrowShaftsSourceId,
                plannedRouteArrowShaftFeatureCollection(emptyList()),
            ),
        )
    }
    if (style.getSource(PlannedArrowsSourceId) == null) {
        style.addSource(
            GeoJsonSource(
                PlannedArrowsSourceId,
                plannedRouteArrowHeadFeatureCollection(emptyList()),
            ),
        )
    }
    if (style.getSource(HeadingSourceId) == null) {
        style.addSource(GeoJsonSource(HeadingSourceId, headingFeatureCollection(null, null)))
    }
    if (style.getSource(DestinationSourceId) == null) {
        style.addSource(GeoJsonSource(DestinationSourceId, destinationFeatureCollection(null)))
    }
    if (style.getSource(RouteSourceId) == null) {
        style.addSource(GeoJsonSource(RouteSourceId, routeLineFeatureCollection(emptyList(), emptyList())))
    }
    if (style.getSource(ColoredRouteSourceId) == null) {
        style.addSource(GeoJsonSource(ColoredRouteSourceId, coloredRouteFeatureCollection(emptyList(), IntArray(0))))
    }
    if (style.getSource(StartSourceId) == null) {
        style.addSource(GeoJsonSource(StartSourceId, pointFeatureCollection(null)))
    }
    if (style.getSource(EndSourceId) == null) {
        style.addSource(GeoJsonSource(EndSourceId, pointFeatureCollection(null)))
    }
    if (style.getSource(CurrentLocationSourceId) == null) {
        style.addSource(GeoJsonSource(CurrentLocationSourceId, pointFeatureCollection(null)))
    }
}

internal fun ensureRouteLayers(style: Style) {
    if (style.getLayer(RouteLayerId) == null) {
        style.addLayer(
            LineLayer(RouteLayerId, RouteSourceId).withProperties(
                lineColor(RouteLineColor),
                lineOpacity(0.94f),
                lineWidth(4.0f),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
    }
    if (style.getLayer(ColoredRouteLayerId) == null) {
        style.addLayerAbove(LineLayer(ColoredRouteLayerId, ColoredRouteSourceId).withProperties(
            lineColor(Expression.toColor(Expression.get(RouteColorProperty))),
            lineOpacity(0.94f), lineWidth(4.0f),
            lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
        ), RouteLayerId)
    }
    // Under the recorded track. Drawn CoMaps' way: a wide fill in a casing, arrows at bends.
    if (style.getLayer(PlannedCasingLayerId) == null) {
        style.addLayerBelow(
            LineLayer(PlannedCasingLayerId, PlannedRouteSourceId).withProperties(
                lineColor(PlannedRouteCasingColor),
                lineOpacity(0.9f),
                lineWidth(14.0f),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            ),
            RouteLayerId,
        )
    }
    if (style.getLayer(PlannedRouteLayerId) == null) {
        style.addLayerBelow(
            LineLayer(PlannedRouteLayerId, PlannedRouteSourceId).withProperties(
                lineColor(PlannedRouteColor),
                lineOpacity(0.95f),
                lineWidth(10.0f),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            ),
            RouteLayerId,
        )
    }
    // The bend arrows, CoMaps-style. City zooms only.
    if (style.getLayer(PlannedArrowShaftsLayerId) == null) {
        style.addLayerBelow(
            LineLayer(PlannedArrowShaftsLayerId, PlannedArrowShaftsSourceId).withProperties(
                lineColor(TurnArrowColor),
                lineOpacity(1.0f),
                lineWidth(4.0f),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            ).apply { minZoom = TurnArrowMinZoom },
            RouteLayerId,
        )
    }
    if (style.getLayer(PlannedArrowsLayerId) == null) {
        style.addLayerBelow(
            SymbolLayer(PlannedArrowsLayerId, PlannedArrowsSourceId).withProperties(
                iconImage(RouteArrowIconId),
                iconRotate(Expression.get("bearing")),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                iconSize(0.55f),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            ).apply { minZoom = TurnArrowMinZoom },
            RouteLayerId,
        )
    }
    if (style.getLayer(StartLayerId) == null) {
        style.addLayer(
            CircleLayer(StartLayerId, StartSourceId).withProperties(
                circleColor(StartMarkerColor),
                circleRadius(6.0f),
                circleStrokeColor(MarkerStrokeColor),
                circleStrokeWidth(2.0f),
            ),
        )
    }
    if (style.getLayer(EndLayerId) == null) {
        style.addLayer(
            CircleLayer(EndLayerId, EndSourceId).withProperties(
                circleColor(EndMarkerColor),
                circleRadius(6.0f),
                circleStrokeColor(MarkerStrokeColor),
                circleStrokeWidth(2.0f),
            ),
        )
    }
    if (style.getLayer(CurrentLocationLayerId) == null) {
        style.addLayer(
            CircleLayer(CurrentLocationLayerId, CurrentLocationSourceId).withProperties(
                circleColor(CurrentLocationColor),
                circleRadius(7.0f),
                circleStrokeColor(MarkerStrokeColor),
                circleStrokeWidth(2.0f),
            ),
        )
    }
    if (style.getLayer(DestinationLayerId) == null) {
        style.addLayer(
            SymbolLayer(DestinationLayerId, DestinationSourceId).withProperties(
                iconImage(DestinationIconId),
                iconSize(1.0f),
                iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            ),
        )
    }
    if (style.getLayer(HeadingLayerId) == null) {
        style.addLayer(
            SymbolLayer(HeadingLayerId, HeadingSourceId).withProperties(
                iconImage(HeadingIconId),
                iconRotate(Expression.get("bearing")),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                iconSize(1.0f),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            ),
        )
    }
}

/** The two chevrons, registered once per style: the route's and the phone's. */
internal fun ensureRouteImages(style: Style) {
    if (style.getImage(RouteArrowIconId) == null) {
        style.addImage(RouteArrowIconId, arrowHeadBitmap(sizePx = 34))
    }
    if (style.getImage(DestinationIconId) == null) {
        style.addImage(DestinationIconId, destinationFlagBitmap(sizePx = 56))
    }
    if (style.getImage(HeadingIconId) == null) {
        style.addImage(
            HeadingIconId,
            chevronBitmap(
                sizePx = 52,
                fillColor = android.graphics.Color.parseColor(CurrentLocationColor),
                strokeColor = android.graphics.Color.WHITE,
            ),
        )
    }
}

/** A solid triangular arrowhead pointing north; the layer rotates it. */
private fun arrowHeadBitmap(sizePx: Int): android.graphics.Bitmap {
    val bitmap =
        android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val path = android.graphics.Path().apply {
        moveTo(sizePx * 0.5f, sizePx * 0.05f)
        lineTo(sizePx * 0.95f, sizePx * 0.95f)
        lineTo(sizePx * 0.05f, sizePx * 0.95f)
        close()
    }
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    paint.style = android.graphics.Paint.Style.FILL
    paint.color = android.graphics.Color.WHITE
    canvas.drawPath(path, paint)
    return bitmap
}

/** A pennant on a pole, its base on the destination itself. */
private fun destinationFlagBitmap(sizePx: Int): android.graphics.Bitmap {
    val bitmap =
        android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    paint.style = android.graphics.Paint.Style.STROKE
    paint.strokeWidth = sizePx * 0.08f
    paint.strokeCap = android.graphics.Paint.Cap.ROUND
    paint.color = android.graphics.Color.parseColor(DestinationPoleColor)
    canvas.drawLine(sizePx * 0.32f, sizePx * 0.96f, sizePx * 0.32f, sizePx * 0.08f, paint)
    val pennant = android.graphics.Path().apply {
        moveTo(sizePx * 0.32f, sizePx * 0.1f)
        lineTo(sizePx * 0.92f, sizePx * 0.28f)
        lineTo(sizePx * 0.32f, sizePx * 0.46f)
        close()
    }
    paint.style = android.graphics.Paint.Style.FILL
    paint.color = android.graphics.Color.parseColor(DestinationFlagColor)
    canvas.drawPath(pennant, paint)
    paint.style = android.graphics.Paint.Style.STROKE
    paint.strokeWidth = sizePx * 0.045f
    paint.color = android.graphics.Color.WHITE
    canvas.drawPath(pennant, paint)
    return bitmap
}

/** A north-pointing chevron; the symbol layers rotate it to any bearing. */
private fun chevronBitmap(sizePx: Int, fillColor: Int, strokeColor: Int): android.graphics.Bitmap {
    val bitmap =
        android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val path = android.graphics.Path().apply {
        moveTo(sizePx * 0.5f, sizePx * 0.06f)
        lineTo(sizePx * 0.87f, sizePx * 0.9f)
        lineTo(sizePx * 0.5f, sizePx * 0.68f)
        lineTo(sizePx * 0.13f, sizePx * 0.9f)
        close()
    }
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    paint.style = android.graphics.Paint.Style.FILL
    paint.color = fillColor
    canvas.drawPath(path, paint)
    paint.style = android.graphics.Paint.Style.STROKE
    paint.strokeWidth = sizePx * 0.06f
    paint.color = strokeColor
    canvas.drawPath(path, paint)
    return bitmap
}

internal const val RouteSourceId = "openvitals-route"
internal const val PlannedRouteSourceId = "openvitals-planned-route"
internal const val PlannedArrowsSourceId = "openvitals-planned-route-arrows"
internal const val PlannedArrowShaftsSourceId = "openvitals-planned-route-arrow-shafts"
internal const val HeadingSourceId = "openvitals-heading"
internal const val DestinationSourceId = "openvitals-destination"
internal const val StartSourceId = "openvitals-route-start"
internal const val EndSourceId = "openvitals-route-end"
internal const val CurrentLocationSourceId = "openvitals-current-location"
internal fun setRouteMetricColor(style: Style, hasColors: Boolean) {
    style.getLayer(RouteLayerId)?.setProperties(lineColor(if (hasColors) UnmeasuredRouteColor else RouteLineColor))
}

internal const val ColoredRouteSourceId = "openvitals-colored-route"
private const val ColoredRouteLayerId = "openvitals-colored-route-line"
private const val RouteLayerId = "openvitals-route-line"
private const val PlannedRouteLayerId = "openvitals-planned-route-line"
private const val PlannedCasingLayerId = "openvitals-planned-route-casing"
private const val PlannedArrowsLayerId = "openvitals-planned-route-arrows"
private const val PlannedArrowShaftsLayerId = "openvitals-planned-route-arrow-shafts"
internal const val HeadingLayerId = "openvitals-heading"
private const val RouteArrowIconId = "openvitals-route-arrow-icon"
private const val HeadingIconId = "openvitals-heading-icon"
private const val DestinationLayerId = "openvitals-destination"
private const val DestinationIconId = "openvitals-destination-icon"
private const val StartLayerId = "openvitals-route-start"
private const val EndLayerId = "openvitals-route-end"
internal const val CurrentLocationLayerId = "openvitals-current-location"
private const val RouteLineColor = "#D9462F"
// Route blue, not guidance green: green vanished into park fills.
private const val PlannedRouteColor = "#1E88E5"
private const val PlannedRouteCasingColor = "#1256A0"
private const val DestinationFlagColor = "#D32F2F"
private const val TurnArrowColor = "#FFFFFF"
private const val TurnArrowMinZoom = 13f
private const val DestinationPoleColor = "#37474F"
private const val StartMarkerColor = "#1F9D55"
private const val EndMarkerColor = "#6B5DD3"
private const val CurrentLocationColor = "#1D4ED8"
private const val MarkerStrokeColor = "#FFFFFF"
