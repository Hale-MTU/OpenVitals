package tech.mmarca.openvitals.features.activity.maps

import org.mapsforge.core.graphics.Paint
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Point
import org.mapsforge.core.model.Rotation
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.model.DisplayModel
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.layer.overlay.Polyline

/** Every point CoMaps served, drawn CoMaps' way: a wide fill in a casing, arrows at bends. */
internal fun buildPlannedRouteLayers(route: MapsforgePlannedRoute): List<Layer> = buildList {
    // Density-scaled: mapsforge paints are raw pixels.
    val scale = DisplayModel.getDeviceScaleFactor()
    add(
        Polyline(
            routePaint(PlannedRouteCasingColor, PlannedCasingWidthPx * scale),
            AndroidGraphicFactory.INSTANCE,
        ).apply { setPoints(route.points) },
    )
    add(
        Polyline(
            routePaint(PlannedRouteColor, PlannedRouteLineWidthPx * scale),
            AndroidGraphicFactory.INSTANCE,
        ).apply { setPoints(route.points) },
    )
    add(PlannedRouteArrowsLayer(route.arrows))
    route.destination?.let { add(DestinationFlagLayer(it)) }
}

/** The route's bend arrows, one layer: drawn only in the viewport and at zooms where a bend shows. */
private class PlannedRouteArrowsLayer(
    private val arrows: List<PlannedRouteArrow>,
) : Layer() {
    private val shaftPaint =
        routePaint(TurnArrowFillColor, TurnArrowShaftWidthPx * DisplayModel.getDeviceScaleFactor())
    private val headPaint = fillPaint(TurnArrowFillColor)

    override fun draw(
        boundingBox: BoundingBox,
        zoomLevel: Byte,
        canvas: org.mapsforge.core.graphics.Canvas,
        topLeftPoint: Point,
        rotation: Rotation,
    ) {
        if (zoomLevel < MinTurnArrowZoom) return
        val mapSize = MercatorProjection.getMapSize(zoomLevel, displayModel.tileSize)
        val headSize = TurnArrowHeadSizePx * displayModel.scaleFactor
        var lastX = Float.NEGATIVE_INFINITY
        var lastY = Float.NEGATIVE_INFINITY
        arrows.forEach { arrow ->
            val cornerLat = arrow.shaft[2]
            val cornerLon = arrow.shaft[3]
            if (cornerLat < boundingBox.minLatitude || cornerLat > boundingBox.maxLatitude ||
                cornerLon < boundingBox.minLongitude || cornerLon > boundingBox.maxLongitude
            ) {
                return@forEach
            }

            fun pixelX(lon: Double): Float =
                (MercatorProjection.longitudeToPixelX(lon, mapSize) - topLeftPoint.x).toFloat()

            fun pixelY(lat: Double): Float =
                (MercatorProjection.latitudeToPixelY(lat, mapSize) - topLeftPoint.y).toFloat()

            val cornerX = pixelX(cornerLon)
            val cornerY = pixelY(cornerLat)
            // Two bends of a switchback do not both need an arrow.
            if (kotlin.math.hypot(cornerX - lastX, cornerY - lastY) < headSize * 2.5f) return@forEach
            lastX = cornerX
            lastY = cornerY

            // The shaft, bent along the route through the bend.
            val shaft = AndroidGraphicFactory.INSTANCE.createPath()
            shaft.moveTo(pixelX(arrow.shaft[1]), pixelY(arrow.shaft[0]))
            shaft.lineTo(cornerX, cornerY)
            shaft.lineTo(pixelX(arrow.shaft[5]), pixelY(arrow.shaft[4]))
            canvas.drawPath(shaft, shaftPaint)
            // And the head, at the tip of the exit arm, pointing the way on.
            drawMapsforgeArrowHead(
                canvas,
                pixelX(arrow.headLongitude), pixelY(arrow.headLatitude),
                arrow.bearingDegrees, headSize, headPaint,
            )
        }
    }
}

/** CoMaps' destination: a pennant on a pole, its base on the point itself. */
private class DestinationFlagLayer(private val position: LatLong) : Layer() {
    private val pole = strokePaint(DestinationPoleColor, 5.0f * DisplayModel.getDeviceScaleFactor())
    private val pennantFill = fillPaint(DestinationFlagColor)
    private val pennantStroke = strokePaint("#FFFFFF", 2.5f * DisplayModel.getDeviceScaleFactor())

    override fun draw(
        boundingBox: BoundingBox,
        zoomLevel: Byte,
        canvas: org.mapsforge.core.graphics.Canvas,
        topLeftPoint: Point,
        rotation: Rotation,
    ) {
        if (!boundingBox.contains(position)) return
        val mapSize = MercatorProjection.getMapSize(zoomLevel, displayModel.tileSize)
        val x = (MercatorProjection.longitudeToPixelX(position.longitude, mapSize) - topLeftPoint.x).toFloat()
        val y = (MercatorProjection.latitudeToPixelY(position.latitude, mapSize) - topLeftPoint.y).toFloat()
        val height = DestinationFlagHeightPx * displayModel.scaleFactor
        // A billboard: counter-rotate the canvas so the flag stays upright.
        if (!Rotation.noRotation(rotation)) {
            canvas.rotate(Rotation(-rotation.degrees, x, y))
        }
        canvas.drawLine(x.toInt(), y.toInt(), x.toInt(), (y - height).toInt(), pole)
        val pennant = AndroidGraphicFactory.INSTANCE.createPath()
        pennant.moveTo(x, y - height)
        pennant.lineTo(x + height * 0.62f, y - height * 0.81f)
        pennant.lineTo(x, y - height * 0.62f)
        pennant.close()
        canvas.drawPath(pennant, pennantFill)
        canvas.drawPath(pennant, pennantStroke)
        if (!Rotation.noRotation(rotation)) {
            canvas.rotate(Rotation(rotation.degrees, x, y))
        }
    }
}

/** The phone's chevron at the current fix, pointing where the phone points. */
internal class DeviceHeadingLayer(
    private val position: LatLong,
    private val bearingDegrees: Float,
) : Layer() {
    private val fill = fillPaint(MapsforgeCurrentLocationColor)
    private val stroke = strokePaint(
        MapsforgeMarkerStrokeColor,
        HeadingStrokeWidthPx * DisplayModel.getDeviceScaleFactor(),
    )

    override fun draw(
        boundingBox: BoundingBox,
        zoomLevel: Byte,
        canvas: org.mapsforge.core.graphics.Canvas,
        topLeftPoint: Point,
        rotation: Rotation,
    ) {
        if (!boundingBox.contains(position)) return
        val mapSize = MercatorProjection.getMapSize(zoomLevel, displayModel.tileSize)
        val x = (MercatorProjection.longitudeToPixelX(position.longitude, mapSize) - topLeftPoint.x).toFloat()
        val y = (MercatorProjection.latitudeToPixelY(position.latitude, mapSize) - topLeftPoint.y).toFloat()
        drawMapsforgeChevron(
            canvas, x, y, bearingDegrees,
            HeadingArrowSizePx * displayModel.scaleFactor, fill, stroke,
        )
    }
}

/** A solid triangular head centred on (x, y), rotated to a bearing. */
private fun drawMapsforgeArrowHead(
    canvas: org.mapsforge.core.graphics.Canvas,
    centerX: Float,
    centerY: Float,
    bearingDegrees: Float,
    sizePx: Float,
    fill: Paint,
) {
    val theta = Math.toRadians(bearingDegrees.toDouble())
    val cosTheta = kotlin.math.cos(theta).toFloat()
    val sinTheta = kotlin.math.sin(theta).toFloat()

    fun rotatedX(x: Float, y: Float): Float = centerX + x * cosTheta - y * sinTheta
    fun rotatedY(x: Float, y: Float): Float = centerY + x * sinTheta + y * cosTheta

    val tipY = -0.55f * sizePx
    val baseX = 0.45f * sizePx
    val baseY = 0.4f * sizePx
    val path = AndroidGraphicFactory.INSTANCE.createPath()
    path.moveTo(rotatedX(0f, tipY), rotatedY(0f, tipY))
    path.lineTo(rotatedX(baseX, baseY), rotatedY(baseX, baseY))
    path.lineTo(rotatedX(-baseX, baseY), rotatedY(-baseX, baseY))
    path.close()
    canvas.drawPath(path, fill)
}

/** A chevron at (x, y) rotated by moving its model points, so nothing else on the frame moves. */
private fun drawMapsforgeChevron(
    canvas: org.mapsforge.core.graphics.Canvas,
    centerX: Float,
    centerY: Float,
    bearingDegrees: Float,
    sizePx: Float,
    fill: Paint,
    stroke: Paint,
) {
    val theta = Math.toRadians(bearingDegrees.toDouble())
    val cosTheta = kotlin.math.cos(theta).toFloat()
    val sinTheta = kotlin.math.sin(theta).toFloat()

    fun rotatedX(x: Float, y: Float): Float = centerX + x * cosTheta - y * sinTheta
    fun rotatedY(x: Float, y: Float): Float = centerY + x * sinTheta + y * cosTheta

    val tipY = -0.46f * sizePx
    val wingX = 0.37f * sizePx
    val wingY = 0.42f * sizePx
    val notchY = 0.2f * sizePx
    val path = AndroidGraphicFactory.INSTANCE.createPath()
    path.moveTo(rotatedX(0f, tipY), rotatedY(0f, tipY))
    path.lineTo(rotatedX(wingX, wingY), rotatedY(wingX, wingY))
    path.lineTo(rotatedX(0f, notchY), rotatedY(0f, notchY))
    path.lineTo(rotatedX(-wingX, wingY), rotatedY(-wingX, wingY))
    path.close()
    canvas.drawPath(path, fill)
    canvas.drawPath(path, stroke)
}

// Route blue, not guidance green: green vanished into park fills.
private const val PlannedRouteColor = "#1E88E5"
private const val PlannedRouteCasingColor = "#1256A0"
private const val TurnArrowFillColor = "#FFFFFF"
private const val DestinationFlagColor = "#D32F2F"
private const val DestinationPoleColor = "#37474F"
private const val PlannedRouteLineWidthPx = 10.0f
private const val PlannedCasingWidthPx = 14.0f
private const val TurnArrowShaftWidthPx = 4.0f
private const val TurnArrowHeadSizePx = 9.0f
private const val HeadingArrowSizePx = 34.0f
private const val HeadingStrokeWidthPx = 3.0f
private const val MinTurnArrowZoom: Byte = 13
private const val DestinationFlagHeightPx = 34.0f
