package tech.mmarca.openvitals.features.activity.maps

import org.mapsforge.core.graphics.Canvas
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Point
import org.mapsforge.core.model.Rotation
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.Layer
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.features.activity.SavedRoutePalette

/** Batch the colored edges into one layer and at most one path per shade per frame. */
internal class MapsforgeSavedRouteLayer(
    private val points: List<ExerciseRoutePoint>,
    private val edgeColors: IntArray,
    width: Float,
) : Layer() {
    private val paints = SavedRoutePalette.map { routePaint(it, width) }

    override fun draw(bounds: BoundingBox, zoomLevel: Byte, canvas: Canvas, topLeft: Point, rotation: Rotation) {
        val paths = arrayOfNulls<org.mapsforge.core.graphics.Path>(paints.size)
        val mapSize = MercatorProjection.getMapSize(zoomLevel, displayModel.tileSize)
        fun x(point: ExerciseRoutePoint) = (MercatorProjection.longitudeToPixelX(point.longitude, mapSize) - topLeft.x).toFloat()
        fun y(point: ExerciseRoutePoint) = (MercatorProjection.latitudeToPixelY(point.latitude, mapSize) - topLeft.y).toFloat()
        var lastIndex = -1
        var lastShade = -1
        for (index in 1 until edgeColors.size) {
            val shade = edgeColors[index]
            if (shade < 0) continue
            val a = points[index - 1]
            val b = points[index]
            if ((a.latitude < bounds.minLatitude && b.latitude < bounds.minLatitude) ||
                (a.latitude > bounds.maxLatitude && b.latitude > bounds.maxLatitude) ||
                (a.longitude < bounds.minLongitude && b.longitude < bounds.minLongitude) ||
                (a.longitude > bounds.maxLongitude && b.longitude > bounds.maxLongitude)
            ) continue
            val path = paths[shade] ?: AndroidGraphicFactory.INSTANCE.createPath().also { paths[shade] = it }
            if (lastIndex != index - 1 || lastShade != shade) path.moveTo(x(a), y(a))
            path.lineTo(x(b), y(b))
            lastIndex = index
            lastShade = shade
        }
        paths.forEachIndexed { index, path -> if (path != null) canvas.drawPath(path, paints[index]) }
    }
}

internal class MapsforgeSavedRouteTapLayer(private val tap: (LatLong) -> Boolean) : Layer() {
    override fun draw(bounds: BoundingBox, zoomLevel: Byte, canvas: Canvas, topLeft: Point, rotation: Rotation) = Unit

    override fun onTap(tapLatLong: LatLong, layerXY: Point?, tapXY: Point): Boolean = tap(tapLatLong)
}
