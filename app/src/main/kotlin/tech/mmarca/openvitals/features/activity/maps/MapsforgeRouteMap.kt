package tech.mmarca.openvitals.features.activity.maps

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mapsforge.core.graphics.Cap
import org.mapsforge.core.graphics.Join
import org.mapsforge.core.graphics.Paint
import org.mapsforge.core.graphics.Style
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.Dimension
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Rotation
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.util.AndroidUtil
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.datastore.MultiMapDataStore
import org.mapsforge.map.model.common.Observer
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.layer.overlay.FixedPixelCircle
import org.mapsforge.map.layer.overlay.Polyline
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import tech.mmarca.openvitals.features.activity.nearestRouteFix
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.CoMapsRoutePolyline
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.features.activity.RoutePreview
import tech.mmarca.openvitals.ui.theme.Spacing

@Composable
internal fun MapsforgeRouteMap(
    mapPacks: List<OfflineMapPack>,
    points: List<ExerciseRoutePoint>,
    routeBreakIndexes: List<Int>,
    currentPoint: ExerciseRoutePoint?,
    showRecenterControl: Boolean,
    plannedRoute: CoMapsRoutePolyline? = null,
    modifier: Modifier = Modifier,
    savedRoute: SavedRouteMapControls? = null,
) {
    // Walk the point buffer once per route revision on a worker dispatcher.
    val plannedRouteDisplay by produceState<MapsforgePlannedRoute?>(null, plannedRoute) {
        value = plannedRoute?.takeUnless { it.isEmpty }?.let { route ->
            withContext(Dispatchers.Default) {
                MapsforgePlannedRoute(
                    points = (0 until route.pointCount).map { index ->
                        LatLong(route.latitudeAt(index), route.longitudeAt(index))
                    },
                    arrows = plannedRouteTurnArrows(route),
                    destination = route.destination?.let { LatLong(it.latitude, it.longitude) },
                )
            }
        }
    }
    val headingDegrees by rememberDeviceHeadingDegrees(enabled = currentPoint != null && savedRoute == null)
    val context = LocalContext.current
    val mapPacksKey = remember(mapPacks) { mapsforgeMapPacksKey(mapPacks) }
    val renderState = remember(mapPacksKey) { MapsforgeRouteMapRenderState() }
    val mapResult = remember(context, mapPacksKey) {
        runCatching { createMapsforgeMap(context, mapPacks, onUserPan = renderState::onUserPan) }
    }
    val map = mapResult.getOrNull()
    val mapView = map?.view

    if (map == null || mapView == null) {
        RoutePreview(
            points = points,
            routeBreakIndexes = routeBreakIndexes,
            modifier = modifier,
            savedRoute = savedRoute,
            selectedPoint = currentPoint.takeIf { savedRoute != null },
        )
        return
    }

    val recenterDescription = stringResource(R.string.cd_recenter_map)
    val resetRotationDescription = stringResource(R.string.cd_reset_map_rotation)

    // Mapsforge has no compass widget, so the reset control watches the position model.
    var mapRotationDegrees by remember(mapView) { mutableFloatStateOf(mapView.mapRotation.degrees) }
    DisposableEffect(mapView) {
        val observer = Observer {
            val degrees = mapView.mapRotation.degrees
            // Observers can fire from mapsforge's animator thread.
            mapView.post { mapRotationDegrees = degrees }
        }
        mapView.getModel().mapViewPosition.addObserver(observer)
        onDispose { mapView.getModel().mapViewPosition.removeObserver(observer) }
    }

    DisposableEffect(mapView) {
        onDispose {
            // This map's own layers and caches only. The resource cache is global
            // and a second map on screen would lose its symbols.
            mapView.destroyAll()
        }
    }

    val tapPoints by rememberUpdatedState(points)
    val tapControls by rememberUpdatedState(savedRoute)
    DisposableEffect(mapView, savedRoute != null) {
        val layer = if (savedRoute == null) null else MapsforgeSavedRouteTapLayer { at ->
            val controls = tapControls ?: return@MapsforgeSavedRouteTapLayer false
            val index = nearestRouteFix(tapPoints, at.latitude, at.longitude) ?: return@MapsforgeSavedRouteTapLayer false
            val click = mapView.mapViewProjection.toPixels(at) ?: return@MapsforgeSavedRouteTapLayer false
            val fix = mapView.mapViewProjection.toPixels(tapPoints[index].toLatLong())
                ?: return@MapsforgeSavedRouteTapLayer false
            if (kotlin.math.hypot(click.x - fix.x, click.y - fix.y) >
                RouteTapRadiusDp * context.resources.displayMetrics.density) return@MapsforgeSavedRouteTapLayer false
            controls.onSelectPoint(index)
            true
        }
        val layers = mapView.getLayerManager().getLayers()
        layer?.let { layers.add(it) }
        onDispose { layer?.let { layers.remove(it) } }
    }

    Box(modifier = modifier.clipToBounds()) {
        key(mapView) {
            AndroidView(
                factory = { mapView },
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds(),
                update = { view ->
                    renderState.render(
                        map = map,
                        mapView = view,
                        points = points,
                        routeBreakIndexes = routeBreakIndexes,
                        currentPoint = currentPoint,
                        plannedRoute = plannedRouteDisplay,
                        headingDegrees = headingDegrees,
                        savedRoute = savedRoute,
                    )
                },
            )
        }

        if (abs(mapRotationDegrees) > NorthUpToleranceDegrees) {
            SmallFloatingActionButton(
                onClick = {
                    mapView.rotate(Rotation.NULL_ROTATION)
                    mapView.getLayerManager().redrawLayers()
                },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(Spacing.md),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Explore,
                    contentDescription = resetRotationDescription,
                )
            }
        }

        if (showRecenterControl) {
            FloatingActionButton(
                onClick = { renderState.recenter(map, points, currentPoint.takeIf { savedRoute == null }) },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(Spacing.md),
            ) {
                Icon(
                    imageVector = Icons.Outlined.MyLocation,
                    contentDescription = recenterDescription,
                )
            }
        }
    }
}

private class MapsforgeRouteMapRenderState {
    private var trackLayers: List<Layer> = emptyList()
    private var positionLayers: List<Layer> = emptyList()
    private val written = RouteMapWrittenState()
    private var writtenMapView: MapView? = null
    private var didFitInitialCamera = false

    /**
     * Whether the camera tracks the live fix. On from the first frame, off
     * when the user pans, until the recenter button re-engages it.
     */
    private var followCurrentPoint = true
    private var followedPoint: LatLong? = null

    /** The planned route's layers, rebuilt only per route revision. */
    private var plannedLayers: List<Layer> = emptyList()
    private var builtPlannedRoute: MapsforgePlannedRoute? = null

    fun render(
        map: MapsforgeMap,
        mapView: MapView,
        points: List<ExerciseRoutePoint>,
        routeBreakIndexes: List<Int>,
        currentPoint: ExerciseRoutePoint?,
        plannedRoute: MapsforgePlannedRoute? = null,
        headingDegrees: Float? = null,
        savedRoute: SavedRouteMapControls?,
    ) {
        updateRouteLayers(mapView, points, routeBreakIndexes, currentPoint, plannedRoute, headingDegrees, savedRoute?.edgeColors)
        updateCamera(map, points, currentPoint.takeIf { savedRoute == null })
    }

    fun onUserPan() {
        followCurrentPoint = false
    }

    fun recenter(
        map: MapsforgeMap,
        points: List<ExerciseRoutePoint>,
        currentPoint: ExerciseRoutePoint?,
    ) {
        val livePoint = currentPoint?.takeIf { it.hasFiniteCoordinates() }
        if (livePoint != null) {
            followCurrentPoint = true
            followedPoint = null
            followCamera(map, livePoint)
        } else {
            fitMapsforgeCamera(map, points, currentPoint)
        }
        didFitInitialCamera = true
    }

    private fun updateRouteLayers(
        mapView: MapView,
        points: List<ExerciseRoutePoint>,
        routeBreakIndexes: List<Int>,
        currentPoint: ExerciseRoutePoint?,
        plannedRoute: MapsforgePlannedRoute?,
        headingDegrees: Float?,
        edgeColors: IntArray?,
    ) {
        val layers = mapView.getLayerManager().getLayers()
        // A new view holds none of our layers. The old view destroyed its own.
        if (mapView !== writtenMapView) {
            writtenMapView = mapView
            written.reset()
            trackLayers = emptyList()
            positionLayers = emptyList()
            plannedLayers = emptyList()
            builtPlannedRoute = null
        }
        val plannedChanged = plannedRoute !== builtPlannedRoute
        if (plannedChanged) {
            plannedLayers.forEach { layer ->
                layers.remove(layer)
                layer.onDestroy()
            }
            plannedLayers = plannedRoute
                ?.takeIf { it.points.size >= 2 }
                ?.let(::buildPlannedRouteLayers)
                .orEmpty()
            builtPlannedRoute = plannedRoute
        }
        // A compass step re-runs this. It must not rebuild the whole track.
        val changes = written.changesFor(points, routeBreakIndexes, currentPoint, headingDegrees, edgeColors)
        val trackChanged = changes.track || plannedChanged
        if (!trackChanged && !changes.position) return
        if (trackChanged) {
            trackLayers.forEach { layer ->
                layers.remove(layer)
                layer.onDestroy()
            }
            // Re-add the track after the planned layers so the record draws over the plan.
            plannedLayers.forEach { layer ->
                layers.remove(layer)
                layers.add(layer)
            }
            trackLayers = buildMapsforgeTrackLayers(points, routeBreakIndexes, edgeColors)
            trackLayers.forEach(layers::add)
        }
        // Last, so the position marker stays on top of a rebuilt track.
        positionLayers.forEach { layer ->
            layers.remove(layer)
            layer.onDestroy()
        }
        positionLayers = buildMapsforgePositionLayers(currentPoint, headingDegrees)
        positionLayers.forEach(layers::add)
        mapView.getLayerManager().redrawLayers()
    }

    private fun updateCamera(
        map: MapsforgeMap,
        points: List<ExerciseRoutePoint>,
        currentPoint: ExerciseRoutePoint?,
    ) {
        val livePoint = currentPoint?.takeIf { it.hasFiniteCoordinates() }
        if (livePoint != null && followCurrentPoint) {
            followCamera(map, livePoint)
        } else {
            fitInitialCamera(map, points, currentPoint)
        }
    }

    /** Keeps the live fix centred. Zoom and rotation stay as the user chose. */
    private fun followCamera(map: MapsforgeMap, livePoint: ExerciseRoutePoint) {
        val target = livePoint.toLatLong()
        if (target == followedPoint) return
        followedPoint = target
        if (didFitInitialCamera) {
            map.view.getModel().mapViewPosition.animateTo(target)
        } else {
            map.view.setCenter(target)
            map.view.setZoomLevel(map.zoomRange.clamp(FollowZoom))
            didFitInitialCamera = true
        }
    }

    private fun fitInitialCamera(
        map: MapsforgeMap,
        points: List<ExerciseRoutePoint>,
        currentPoint: ExerciseRoutePoint?,
    ) {
        if (didFitInitialCamera) return
        if (points.isEmpty() && currentPoint == null) return
        fitMapsforgeCamera(map, points, currentPoint)
        didFitInitialCamera = true
    }
}

/** A built map, with the zoom range its packs actually carry tiles for. */
private class MapsforgeMap(
    val view: MapView,
    val zoomRange: MapsforgeZoomRange,
)

private fun createMapsforgeMap(
    context: Context,
    mapPacks: List<OfflineMapPack>,
    onUserPan: () -> Unit,
): MapsforgeMap {
    require(mapPacks.isNotEmpty()) { "At least one Mapsforge map pack is required." }
    val application = context.applicationContext as? Application
        ?: error("Mapsforge requires an application context.")
    ensureMapsforgeGraphicsFactory(application)

    val mapView = MapView(context)
    mapView.disallowAncestorInterceptDuringTouch(onUserPan)
    mapView.touchGestureHandler.isRotationEnabled = true
    mapView.getMapScaleBar().setVisible(true)
    mapView.setBuiltInZoomControls(false)

    val model = mapView.getModel()
    val tileCache = AndroidUtil.createTileCache(
        context,
        mapsforgeTileCacheName(mapPacks),
        model.displayModel.getTileSize(),
        1f,
        model.frameBufferModel.getOverdrawFactor(),
    )
    val mapFiles = mapPacks.map { pack -> MapFile(File(pack.path)) }
    val mapDataStore = MultiMapDataStore(MultiMapDataStore.DataPolicy.DEDUPLICATE).apply {
        mapFiles.forEachIndexed { index, mapFile ->
            addMapDataStore(mapFile, index == 0, index == 0)
        }
    }
    val tileRendererLayer = TileRendererLayer(
        tileCache,
        mapDataStore,
        model.mapViewPosition,
        AndroidGraphicFactory.INSTANCE,
    )
    tileRendererLayer.setXmlRenderTheme(MapsforgeThemes.DEFAULT)
    mapView.getLayerManager().getLayers().add(tileRendererLayer)
    mapView.setCenter(mapDataStore.startPosition())

    // What the packs hold: a zoom outside the range renders blank.
    val zoomRange = MapsforgeZoomRange(
        min = mapFiles.minOf { it.mapFileInfo.zoomLevelMin },
        max = mapFiles.maxOf { it.mapFileInfo.zoomLevelMax },
    )
    mapView.setZoomLevelMin(zoomRange.min)
    mapView.setZoomLevelMax(zoomRange.max)
    mapView.setZoomLevel(
        zoomRange.clamp(mapDataStore.startZoomLevel() ?: DefaultMapsforgeZoom),
    )
    return MapsforgeMap(view = mapView, zoomRange = zoomRange)
}

/**
 * Keeps scrolling ancestors from stealing touches, and recognises a pan:
 * one finger past the touch slop. Two-finger gestures do not count.
 */
@SuppressLint("ClickableViewAccessibility")
private fun View.disallowAncestorInterceptDuringTouch(onUserPan: () -> Unit = {}) {
    val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    var downX = 0f
    var downY = 0f
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                view.requestAncestorIntercept(disallow = true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> view.requestAncestorIntercept(disallow = true)
            MotionEvent.ACTION_MOVE -> {
                view.requestAncestorIntercept(disallow = true)
                if (event.pointerCount == 1 &&
                    kotlin.math.hypot(event.x - downX, event.y - downY) > touchSlop
                ) {
                    onUserPan()
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> view.requestAncestorIntercept(disallow = false)
        }
        false
    }
}

private fun View.requestAncestorIntercept(disallow: Boolean) {
    var currentParent = parent
    while (currentParent != null) {
        currentParent.requestDisallowInterceptTouchEvent(disallow)
        currentParent = currentParent.parent
    }
}

/** The planned route ready to hand to the layers, built off the UI thread. */
internal class MapsforgePlannedRoute(
    val points: List<LatLong>,
    val arrows: List<PlannedRouteArrow>,
    val destination: LatLong?,
)

private fun buildMapsforgeTrackLayers(
    points: List<ExerciseRoutePoint>,
    routeBreakIndexes: List<Int>,
    edgeColors: IntArray?,
): List<Layer> {
    val validPoints = points.filter { point -> point.hasFiniteCoordinates() }
    val routeLineLayers = routeSegments(points, routeBreakIndexes)
        .filter { segment -> segment.size >= 2 }
        .map { segment ->
            Polyline(routePaint(if (edgeColors == null) RouteLineColor else UnmeasuredRouteColor, RouteLineWidthPx), AndroidGraphicFactory.INSTANCE)
                .apply { setPoints(segment.map { point -> point.toLatLong() }) }
        }
    return buildList {
        addAll(routeLineLayers)
        if (edgeColors != null) add(MapsforgeSavedRouteLayer(points, edgeColors, RouteLineWidthPx))
        validPoints.firstOrNull()?.let { point ->
            add(markerCircle(point, StartMarkerColor, MarkerRadiusPx))
        }
        validPoints.lastOrNull()?.let { point ->
            add(markerCircle(point, EndMarkerColor, MarkerRadiusPx))
        }
    }
}

private fun buildMapsforgePositionLayers(
    currentPoint: ExerciseRoutePoint?,
    headingDegrees: Float?,
): List<Layer> {
    val point = currentPoint?.takeIf { it.hasFiniteCoordinates() } ?: return emptyList()
    // A phone without a heading falls back to the dot.
    return if (headingDegrees != null) {
        listOf(DeviceHeadingLayer(point.toLatLong(), headingDegrees))
    } else {
        listOf(markerCircle(point, MapsforgeCurrentLocationColor, CurrentLocationRadiusPx))
    }
}

private fun fitMapsforgeCamera(
    map: MapsforgeMap,
    points: List<ExerciseRoutePoint>,
    currentPoint: ExerciseRoutePoint?,
) {
    val boundingBox = routeBoundingBox(points, currentPoint) ?: return
    val mapView = map.view
    mapView.setCenter(boundingBox.centerPoint)

    val viewport = mapView.getModel().mapViewDimension.getDimension()
    if (viewport == null) {
        // Not measured yet; retry once the layout pass has run.
        mapView.post { applyMapsforgeZoom(map, boundingBox) }
        return
    }
    applyMapsforgeZoom(map, boundingBox, viewport)
}

private fun applyMapsforgeZoom(
    map: MapsforgeMap,
    boundingBox: BoundingBox,
    viewport: Dimension? = map.view.getModel().mapViewDimension.getDimension(),
) {
    val mapView = map.view
    val measured = viewport ?: return
    mapView.setZoomLevel(
        mapsforgeZoomForBounds(
            boundingBox = boundingBox,
            viewport = measured,
            tileSize = mapView.getModel().displayModel.getTileSize(),
            zoomRange = map.zoomRange,
        ),
    )
}

private fun markerCircle(
    point: ExerciseRoutePoint,
    fillColor: String,
    radius: Float,
): FixedPixelCircle =
    FixedPixelCircle(
        point.toLatLong(),
        radius,
        fillPaint(fillColor),
        strokePaint(MapsforgeMarkerStrokeColor, MarkerStrokeWidthPx),
    )

internal fun routePaint(color: String, strokeWidth: Float): Paint =
    strokePaint(color, strokeWidth).apply {
        setStrokeCap(Cap.ROUND)
        setStrokeJoin(Join.ROUND)
    }

internal fun fillPaint(color: String): Paint =
    AndroidGraphicFactory.INSTANCE.createPaint().apply {
        setColor(mapsforgeColor(color))
        setStyle(Style.FILL)
    }

internal fun strokePaint(color: String, strokeWidth: Float): Paint =
    AndroidGraphicFactory.INSTANCE.createPaint().apply {
        setColor(mapsforgeColor(color))
        setStrokeWidth(strokeWidth)
        setStyle(Style.STROKE)
    }

private fun mapsforgeColor(color: String): Int {
    val parsed = android.graphics.Color.parseColor(color)
    return AndroidGraphicFactory.INSTANCE.createColor(
        android.graphics.Color.alpha(parsed),
        android.graphics.Color.red(parsed),
        android.graphics.Color.green(parsed),
        android.graphics.Color.blue(parsed),
    )
}

private fun ExerciseRoutePoint.toLatLong(): LatLong =
    LatLong(latitude, longitude)

private fun ExerciseRoutePoint.hasFiniteCoordinates(): Boolean =
    latitude.isFinite() && longitude.isFinite()

private const val RouteLineColor = "#D9462F"
private const val StartMarkerColor = "#1F9D55"
private const val EndMarkerColor = "#6B5DD3"
internal const val MapsforgeCurrentLocationColor = "#1D4ED8"
internal const val MapsforgeMarkerStrokeColor = "#FFFFFF"
private const val RouteLineWidthPx = 8.0f
private const val MarkerRadiusPx = 7.0f
private const val CurrentLocationRadiusPx = 8.0f
private const val MarkerStrokeWidthPx = 3.0f
private const val DefaultMapsforgeZoom: Byte = 12

/** The first follow frame's zoom: street level, clamped to what the pack holds. */
private const val FollowZoom: Byte = 16

/** Below this the map counts as facing north and the reset control hides. */
private const val NorthUpToleranceDegrees = 0.5f
