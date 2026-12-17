package tech.mmarca.openvitals.features.activity.maps

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.FeatureCollection
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.model.CoMapsRoutePolyline
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openvitals.features.activity.RoutePreview
import tech.mmarca.openvitals.features.activity.nearestRouteFix

@Composable
internal fun OfflineRouteMapOrPreview(
    points: List<ExerciseRoutePoint>,
    routeBreakIndexes: List<Int> = emptyList(),
    currentPoint: ExerciseRoutePoint? = null,
    showRecenterControl: Boolean = false,
    plannedRoute: CoMapsRoutePolyline? = null,
    modifier: Modifier = Modifier,
    savedRoute: SavedRouteMapControls? = null,
) {
    val context = LocalContext.current
    val repository = remember(context) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            OfflineMapUiEntryPoint::class.java,
        ).offlineMapRepository()
    }
    val mapState by repository.state.collectAsStateWithLifecycle()
    val activeFormat = mapState.activeFormat
    val activeMapPacks = mapState.activeMapPacks.filter { it.file.exists() }

    if (activeFormat != null && activeMapPacks.isNotEmpty()) {
        when (activeFormat) {
            OfflineMapPackFormat.PMTILES -> MapLibreRouteMap(
                mapPacks = activeMapPacks,
                points = points,
                routeBreakIndexes = routeBreakIndexes,
                currentPoint = currentPoint,
                showRecenterControl = showRecenterControl,
                plannedRoute = plannedRoute,
                modifier = modifier,
                savedRoute = savedRoute,
            )
            OfflineMapPackFormat.MAPSFORGE -> {
                MapsforgeRouteMap(
                    mapPacks = activeMapPacks,
                    points = points,
                    routeBreakIndexes = routeBreakIndexes,
                    currentPoint = currentPoint,
                    showRecenterControl = showRecenterControl,
                    plannedRoute = plannedRoute,
                    modifier = modifier,
                    savedRoute = savedRoute,
                )
            }
        }
    } else {
        RoutePreview(
            points = points,
            routeBreakIndexes = routeBreakIndexes,
            modifier = modifier,
            savedRoute = savedRoute,
            selectedPoint = currentPoint.takeIf { savedRoute != null },
        )
    }
}

@Composable
private fun MapLibreRouteMap(
    mapPacks: List<OfflineMapPack>,
    points: List<ExerciseRoutePoint>,
    routeBreakIndexes: List<Int>,
    currentPoint: ExerciseRoutePoint?,
    showRecenterControl: Boolean,
    plannedRoute: CoMapsRoutePolyline?,
    modifier: Modifier = Modifier,
    savedRoute: SavedRouteMapControls? = null,
) {
    // The conversion walks six figures of points. Once per revision, off the UI thread.
    val plannedRouteDisplay by produceState(
        initialValue = PlannedRouteDisplay.Empty,
        plannedRoute,
    ) {
        value = withContext(Dispatchers.Default) {
            plannedRouteTurnArrows(plannedRoute).let { arrows ->
                PlannedRouteDisplay(
                    line = plannedRouteFeatureCollection(plannedRoute),
                    arrowShafts = plannedRouteArrowShaftFeatureCollection(arrows),
                    arrowHeads = plannedRouteArrowHeadFeatureCollection(arrows),
                    destination = destinationFeatureCollection(plannedRoute?.destination),
                )
            }
        }
    }
    val requestedColors = savedRoute?.edgeColors
    val coloredRoute by produceState<ColoredRouteDisplay?>(null, points, requestedColors) {
        value = requestedColors?.let { colors ->
            withContext(Dispatchers.Default) { ColoredRouteDisplay(points, colors, coloredRouteFeatureCollection(points, colors)) }
        }
    }
    val readyColors = coloredRoute?.takeIf { it.points === points && it.colors === requestedColors }
    val headingDegrees by rememberDeviceHeadingDegrees(enabled = currentPoint != null && savedRoute == null)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val renderState = remember { OfflineRouteMapRenderState() }
    val tapPoints by rememberUpdatedState(points)
    val tapControls by rememberUpdatedState(savedRoute)
    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    val recenterDescription = stringResource(R.string.cd_recenter_map)

    val mapView = remember(context) {
        initializeOfflineMapLibre(context.applicationContext)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
        MapView(context, options).apply {
            disallowAncestorInterceptDuringTouch()
            onCreate(Bundle())
            getMapAsync { map ->
                // The compass doubles as the rotation reset.
                map.uiSettings.isCompassEnabled = true
                map.uiSettings.isRotateGesturesEnabled = true
                map.uiSettings.isLogoEnabled = false
                map.uiSettings.isAttributionEnabled = true
                // A pan stops the camera chasing the fix until recenter. Zoom and rotate are not moves.
                map.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                    override fun onMoveBegin(detector: MoveGestureDetector) = renderState.onUserPan()
                    override fun onMove(detector: MoveGestureDetector) = Unit
                    override fun onMoveEnd(detector: MoveGestureDetector) = Unit
                })
                map.addOnMapClickListener { at ->
                    val controls = tapControls ?: return@addOnMapClickListener false
                    val index = nearestRouteFix(tapPoints, at.latitude, at.longitude) ?: return@addOnMapClickListener false
                    val point = tapPoints[index]
                    val click = map.projection.toScreenLocation(at)
                    val fix = map.projection.toScreenLocation(LatLng(point.latitude, point.longitude))
                    if (kotlin.math.hypot(click.x - fix.x, click.y - fix.y) >
                        RouteTapRadiusDp * context.resources.displayMetrics.density) return@addOnMapClickListener false
                    controls.onSelectPoint(index)
                    true
                }
                mapLibreMap = map
                renderState.render(
                    context = context,
                    map = map,
                    mapPacks = mapPacks,
                    points = points,
                    routeBreakIndexes = routeBreakIndexes,
                    currentPoint = currentPoint,
                    plannedRouteDisplay = plannedRouteDisplay,
                    headingDegrees = headingDegrees,
                    inspectingSavedRoute = savedRoute != null,
                    coloredRoute = readyColors,
                )
            }
        }
    }

    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }

    Box(modifier = modifier.clipToBounds()) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds(),
            update = { view ->
                view.getMapAsync { map ->
                    mapLibreMap = map
                    renderState.render(
                        context = context,
                        map = map,
                        mapPacks = mapPacks,
                        points = points,
                        routeBreakIndexes = routeBreakIndexes,
                        currentPoint = currentPoint,
                        plannedRouteDisplay = plannedRouteDisplay,
                        headingDegrees = headingDegrees,
                        inspectingSavedRoute = savedRoute != null,
                        coloredRoute = readyColors,
                    )
                }
            },
        )

        if (showRecenterControl) {
            FloatingActionButton(
                onClick = {
                    mapLibreMap?.let { map ->
                        renderState.recenter(map, points, currentPoint.takeIf { savedRoute == null })
                    }
                },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.MyLocation,
                    contentDescription = recenterDescription,
                )
            }
        }
    }
}

private fun initializeOfflineMapLibre(applicationContext: Context) {
    MapLibre.getInstance(applicationContext)
    // The app removes ACCESS_NETWORK_STATE, so MapLibre is pinned offline.
    MapLibre.setConnected(false)
}

@SuppressLint("ClickableViewAccessibility")
private fun View.disallowAncestorInterceptDuringTouch() {
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_DOWN -> view.requestAncestorIntercept(disallow = true)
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

private class OfflineRouteMapRenderState {
    private var loadedStyleKey: String? = null
    private var didFitInitialCamera = false

    /**
     * Whether the camera tracks the live fix. On from the first frame, off
     * when the user pans, until the recenter button re-engages it.
     */
    private var followCurrentPoint = true
    private var followedPoint: LatLng? = null

    /** The planned-route display last written into the style, compared by identity. */
    private var writtenPlannedRouteDisplay: PlannedRouteDisplay? = null
    private val written = RouteMapWrittenState()
    private var writtenStyle: Style? = null

    fun render(
        context: Context,
        map: MapLibreMap,
        mapPacks: List<OfflineMapPack>,
        points: List<ExerciseRoutePoint>,
        routeBreakIndexes: List<Int>,
        currentPoint: ExerciseRoutePoint?,
        plannedRouteDisplay: PlannedRouteDisplay,
        headingDegrees: Float?,
        inspectingSavedRoute: Boolean,
        coloredRoute: ColoredRouteDisplay?,
    ) {
        val styleKey = mapPacks.joinToString(separator = "|") { pack -> "${pack.id}:${pack.path}" }
        if (loadedStyleKey != styleKey) {
            loadedStyleKey = styleKey
            didFitInitialCamera = false
            val styleJson = context.offlineMapStyleJson(mapPacks)
            writtenPlannedRouteDisplay = null
            map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
                updateStyle(style, points, routeBreakIndexes, currentPoint, plannedRouteDisplay, headingDegrees, coloredRoute)
                updateCamera(map, points, currentPoint.takeUnless { inspectingSavedRoute })
            }
        } else {
            map.getStyle { style ->
                updateStyle(style, points, routeBreakIndexes, currentPoint, plannedRouteDisplay, headingDegrees, coloredRoute)
                updateCamera(map, points, currentPoint.takeUnless { inspectingSavedRoute })
            }
        }
    }

    fun onUserPan() {
        followCurrentPoint = false
    }

    fun recenter(
        map: MapLibreMap,
        points: List<ExerciseRoutePoint>,
        currentPoint: ExerciseRoutePoint?,
    ) {
        val livePoint = currentPoint?.takeIf { it.hasFiniteCoordinates() }
        if (livePoint != null) {
            followCurrentPoint = true
            followedPoint = null
            followCamera(map, livePoint)
        } else {
            fitCamera(map, points, currentPoint)
        }
        didFitInitialCamera = true
    }

    private fun updateStyle(
        style: Style,
        points: List<ExerciseRoutePoint>,
        routeBreakIndexes: List<Int>,
        currentPoint: ExerciseRoutePoint?,
        plannedRouteDisplay: PlannedRouteDisplay,
        headingDegrees: Float?,
        coloredRoute: ColoredRouteDisplay?,
    ) {
        ensureRouteImages(style)
        ensureRouteSources(style)
        ensureRouteLayers(style)
        // A new style starts with empty sources, whatever was written into the old one.
        if (style !== writtenStyle) {
            writtenStyle = style
            writtenPlannedRouteDisplay = null
            written.reset()
        }
        if (plannedRouteDisplay !== writtenPlannedRouteDisplay) {
            style.getSourceAs<GeoJsonSource>(PlannedRouteSourceId)
                ?.setGeoJson(plannedRouteDisplay.line)
            style.getSourceAs<GeoJsonSource>(PlannedArrowShaftsSourceId)
                ?.setGeoJson(plannedRouteDisplay.arrowShafts)
            style.getSourceAs<GeoJsonSource>(PlannedArrowsSourceId)
                ?.setGeoJson(plannedRouteDisplay.arrowHeads)
            style.getSourceAs<GeoJsonSource>(DestinationSourceId)
                ?.setGeoJson(plannedRouteDisplay.destination)
            writtenPlannedRouteDisplay = plannedRouteDisplay
        }
        // A compass step re-runs this. It must not hand MapLibre the whole track again.
        val changes = written.changesFor(points, routeBreakIndexes, currentPoint, headingDegrees, coloredRoute?.colors)
        if (changes.track) {
            style.getSourceAs<GeoJsonSource>(RouteSourceId)
                ?.setGeoJson(routeLineFeatureCollection(points, routeBreakIndexes))
            setRouteMetricColor(style, coloredRoute != null)
            style.getSourceAs<GeoJsonSource>(ColoredRouteSourceId)?.setGeoJson(
                coloredRoute?.features ?: EmptyColoredRoute,
            )
            style.getSourceAs<GeoJsonSource>(StartSourceId)
                ?.setGeoJson(pointFeatureCollection(points.firstOrNull()))
            style.getSourceAs<GeoJsonSource>(EndSourceId)
                ?.setGeoJson(pointFeatureCollection(points.lastOrNull()))
        }
        if (!changes.position) return
        style.getSourceAs<GeoJsonSource>(CurrentLocationSourceId)
            ?.setGeoJson(pointFeatureCollection(currentPoint))
        // The dot knows where you are; the arrow also knows which way. Only one speaks.
        val headingVisible = currentPoint != null && headingDegrees != null
        style.getSourceAs<GeoJsonSource>(HeadingSourceId)
            ?.setGeoJson(headingFeatureCollection(currentPoint, headingDegrees))
        style.getLayer(CurrentLocationLayerId)?.setProperties(
            visibility(if (headingVisible) Property.NONE else Property.VISIBLE),
        )
        style.getLayer(HeadingLayerId)?.setProperties(
            visibility(if (headingVisible) Property.VISIBLE else Property.NONE),
        )
    }

    private fun updateCamera(
        map: MapLibreMap,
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

    /** Keeps the live fix centred. Zoom and bearing stay as the user chose. */
    private fun followCamera(map: MapLibreMap, livePoint: ExerciseRoutePoint) {
        val target = LatLng(livePoint.latitude, livePoint.longitude)
        if (target == followedPoint) return
        followedPoint = target
        if (didFitInitialCamera) {
            map.easeCamera(CameraUpdateFactory.newLatLng(target))
        } else {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(target, SinglePointZoom))
            didFitInitialCamera = true
        }
    }

    private fun fitInitialCamera(
        map: MapLibreMap,
        points: List<ExerciseRoutePoint>,
        currentPoint: ExerciseRoutePoint?,
    ) {
        if (didFitInitialCamera) return
        if (points.isEmpty() && currentPoint == null) return
        fitCamera(map, points, currentPoint)
        didFitInitialCamera = true
    }
}

private fun ExerciseRoutePoint.hasFiniteCoordinates(): Boolean =
    latitude.isFinite() && longitude.isFinite()

private class ColoredRouteDisplay(val points: List<ExerciseRoutePoint>, val colors: IntArray, val features: FeatureCollection)

private val EmptyColoredRoute by lazy { coloredRouteFeatureCollection(emptyList(), IntArray(0)) }

/** The planned route ready to hand to the style, built off the UI thread. */
private class PlannedRouteDisplay(
    val line: FeatureCollection,
    val arrowShafts: FeatureCollection,
    val arrowHeads: FeatureCollection,
    val destination: FeatureCollection,
) {
    companion object {
        val Empty = PlannedRouteDisplay(
            line = plannedRouteFeatureCollection(null),
            arrowShafts = plannedRouteArrowShaftFeatureCollection(emptyList()),
            arrowHeads = plannedRouteArrowHeadFeatureCollection(emptyList()),
            destination = destinationFeatureCollection(null),
        )
    }
}

private fun fitCamera(
    map: MapLibreMap,
    points: List<ExerciseRoutePoint>,
    currentPoint: ExerciseRoutePoint?,
) {
    val cameraPoints = (points + listOfNotNull(currentPoint))
        .filter { point -> point.latitude.isFinite() && point.longitude.isFinite() }
    when (cameraPoints.size) {
        0 -> Unit
        1 -> {
            val point = cameraPoints.first()
            map.animateCamera(
                CameraUpdateFactory.newLatLngZoom(
                    LatLng(point.latitude, point.longitude),
                    SinglePointZoom,
                ),
            )
        }
        else -> {
            val boundsBuilder = LatLngBounds.Builder()
            cameraPoints.forEach { point ->
                boundsBuilder.include(LatLng(point.latitude, point.longitude))
            }
            map.animateCamera(
                CameraUpdateFactory.newLatLngBounds(boundsBuilder.build(), CameraPaddingPx),
            )
        }
    }
}

private fun Context.offlineMapStyleJson(mapPacks: List<OfflineMapPack>): String {
    val root = assets.open(OfflineMapStyleAsset).bufferedReader().use { reader ->
        Json.parseToJsonElement(reader.readText()).jsonObject
    }
    return expandPmtilesStyle(
        root = root,
        packFileUrls = mapPacks.map { pack -> Uri.fromFile(File(pack.path)).toString() },
    ).toString()
}

/** The bundled single-source style, rebound onto one source per pack. Pure, for tests. */
internal fun expandPmtilesStyle(root: JsonObject, packFileUrls: List<String>): JsonObject {
    val sourceIds = packFileUrls.mapIndexed { index, _ -> "$PmtilesSourceIdPrefix$index" }
    return buildJsonObject {
        root.forEach { (key, value) ->
            when (key) {
                SourcesKey -> put(SourcesKey, packFileUrls.toPmtilesSources(sourceIds))
                LayersKey -> put(LayersKey, root[LayersKey]?.jsonArray?.toExpandedPmtilesLayers(sourceIds) ?: JsonArray(emptyList()))
                else -> put(key, value)
            }
        }
    }
}

private fun List<String>.toPmtilesSources(sourceIds: List<String>): JsonObject =
    buildJsonObject {
        forEachIndexed { index, packFileUrl ->
            put(
                sourceIds[index],
                buildJsonObject {
                    put("type", "vector")
                    put("url", "pmtiles://$packFileUrl")
                    put("attribution", PmtilesAttribution)
                },
            )
        }
    }

private fun JsonArray.toExpandedPmtilesLayers(sourceIds: List<String>): JsonArray =
    buildJsonArray {
        forEach { element ->
            val layer = element.jsonObject
            if (layer.string(SourceKey) == TemplatePmtilesSourceId) {
                sourceIds.forEachIndexed { index, sourceId ->
                    add(layer.withSource(sourceId, suffix = "-$index"))
                }
            } else {
                add(layer)
            }
        }
    }

private fun JsonObject.withSource(sourceId: String, suffix: String): JsonObject =
    buildJsonObject {
        forEach { (key, value) ->
            when (key) {
                IdKey -> put(IdKey, "${string(IdKey).orEmpty()}$suffix")
                SourceKey -> put(SourceKey, sourceId)
                else -> put(key, value)
            }
        }
    }

private fun JsonObject.string(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull

@EntryPoint
@InstallIn(SingletonComponent::class)
interface OfflineMapUiEntryPoint {
    fun offlineMapRepository(): OfflineMapRepository
}

private const val OfflineMapStyleAsset = "offline_maps/protomaps_base_style.json"
private const val TemplatePmtilesSourceId = "openvitals_pmtiles"
private const val PmtilesSourceIdPrefix = "openvitals_pmtiles_"
private const val SourcesKey = "sources"
private const val LayersKey = "layers"
private const val IdKey = "id"
private const val SourceKey = "source"
internal const val TemplatePmtilesSourceIdForTests = TemplatePmtilesSourceId
internal const val PmtilesAttribution = "© OpenStreetMap contributors, Protomaps"
private const val SinglePointZoom = 15.5
private const val CameraPaddingPx = 64
