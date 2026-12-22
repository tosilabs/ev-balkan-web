package al.udhembare.auto.ui

import al.udhembare.auto.Geo
import al.udhembare.auto.Station
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.RouteOption
import al.udhembare.auto.ev.RouteWeatherPoint
import al.udhembare.auto.ev.TerrainService
import android.graphics.RectF
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
private const val STYLE_DARK = "https://tiles.openfreemap.org/styles/dark"

private const val SRC_RADAR = "ud-radar-src"
private const val LAYER_RADAR = "ud-radar-layer"
private const val SRC_ALT_ROUTES = "ud-alt-routes-src"
private const val SRC_ROUTE = "ud-route-src"
private const val SRC_ELEV_ROUTE = "ud-elev-route-src"
private const val SRC_STATIONS = "ud-stations-src"
private const val SRC_STOPS = "ud-stops-src"
private const val SRC_WEATHER = "ud-weather-src"
private const val SRC_TERRAIN_CURSOR = "ud-terrain-cursor-src"
private const val SRC_USER = "ud-user-src"

@Composable
fun UdhembareMapView(
    center: Geo.Point,
    focusTick: Int,
    fitTick: Int = 0,
    zoomDeltaTick: Pair<Int, Int> = 0 to 0,
    isDark: Boolean,
    stations: List<Station>,
    routeOptions: List<RouteOption>,
    selectedRouteIndex: Int,
    hideUnselectedRoutes: Boolean = false,
    showElevationOverlay: Boolean,
    activeJourney: PlannedJourney?,
    weatherPins: List<RouteWeatherPoint> = emptyList(),
    showWeatherPins: Boolean = false,
    radarTileUrl: String? = null,
    radarOpacity: Float = 0.65f,
    terrainCursorPoint: Geo.Point? = null,
    pickMode: Boolean = false,
    userLocation: Geo.Point? = null,
    navMode: Boolean = false,
    navBearing: Double = 0.0,
    navZoom: Double = 16.5,
    navTilt3d: Boolean = false,
    followUser: Boolean = true,
    onStationSelected: (Station) -> Unit = {},
    onRouteOptionSelected: (Int) -> Unit = {},
    onWeatherPinSelected: (Int) -> Unit = {},
    onMapPicked: (Geo.Point) -> Unit = {},
    onUserDragged: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    remember { MapLibre.getInstance(context.applicationContext) }
    val mapView = remember { MapView(context).apply { onCreate(Bundle()) } }

    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    var loadedStyleUrl by remember { mutableStateOf<String?>(null) }
    var lastFitKey by remember { mutableStateOf<String?>(null) }
    var lastRadarUrl by remember { mutableStateOf<String?>(null) }
    val targetStyleUrl = if (isDark) STYLE_DARK else STYLE_LIGHT

    val currentStations by rememberUpdatedState(stations)
    val currentRouteOptions by rememberUpdatedState(routeOptions)
    val currentSelectedRouteIndex by rememberUpdatedState(selectedRouteIndex)
    val currentActiveJourney by rememberUpdatedState(activeJourney)
    val currentPickMode by rememberUpdatedState(pickMode)
    val currentOnStationSelected by rememberUpdatedState(onStationSelected)
    val currentOnRouteOptionSelected by rememberUpdatedState(onRouteOptionSelected)
    val currentOnWeatherPinSelected by rememberUpdatedState(onWeatherPinSelected)
    val currentOnMapPicked by rememberUpdatedState(onMapPicked)
    val currentOnUserDragged by rememberUpdatedState(onUserDragged)

    DisposableEffect(lifecycleOwner, mapView) {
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
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    fun upsertSource(style: Style, id: String, fc: FeatureCollection, onCreate: () -> Unit) {
        val src = style.getSourceAs<GeoJsonSource>(id)
        if (src != null) src.setGeoJson(fc)
        else {
            style.addSource(GeoJsonSource(id, fc))
            onCreate()
        }
    }

    fun applyRadar(style: Style) {
        if (radarTileUrl == null) {
            if (style.getLayer(LAYER_RADAR) != null) style.removeLayer(LAYER_RADAR)
            if (style.getSource(SRC_RADAR) != null) style.removeSource(SRC_RADAR)
            lastRadarUrl = null
            return
        }
        if (radarTileUrl != lastRadarUrl) {
            if (style.getLayer(LAYER_RADAR) != null) style.removeLayer(LAYER_RADAR)
            if (style.getSource(SRC_RADAR) != null) style.removeSource(SRC_RADAR)
            val tileset = TileSet("tileset", radarTileUrl).apply {
                minZoom = 2f
                maxZoom = 7f
            }
            style.addSource(RasterSource(SRC_RADAR, tileset, 256))
            val layer = RasterLayer(LAYER_RADAR, SRC_RADAR).withProperties(
                PropertyFactory.rasterOpacity(radarOpacity.coerceIn(0.1f, 0.95f)),
            )
            if (style.getLayer("ud-route-halo") != null) {
                style.addLayerBelow(layer, "ud-route-halo")
            } else {
                style.addLayer(layer)
            }
            lastRadarUrl = radarTileUrl
        } else {
            style.getLayerAs<RasterLayer>(LAYER_RADAR)?.setProperties(
                PropertyFactory.rasterOpacity(radarOpacity.coerceIn(0.1f, 0.95f)),
            )
        }
    }

    fun applyData(style: Style) {
        val selectedOption = routeOptions.getOrNull(selectedRouteIndex)
        val mainLine = selectedOption?.navRoute?.line ?: activeJourney?.line.orEmpty()
        val terrain = selectedOption?.terrain

        // 1. Unselected alternative routes (hidden once user picks one route!)
        val altFeatures = if (hideUnselectedRoutes) emptyList() else buildList {
            routeOptions.forEachIndexed { idx, opt ->
                if (idx != selectedRouteIndex && opt.navRoute.line.size >= 2) {
                    val coords = opt.navRoute.line.map { Point.fromLngLat(it.lon(), it.lat()) }
                    add(Feature.fromGeometry(LineString.fromLngLats(coords)).apply {
                        addNumberProperty("routeIndex", idx)
                    })
                }
            }
        }
        upsertSource(style, SRC_ALT_ROUTES, FeatureCollection.fromFeatures(altFeatures)) {
            style.addLayer(
                LineLayer("ud-alt-routes-line", SRC_ALT_ROUTES).withProperties(
                    PropertyFactory.lineColor("#64748B"),
                    PropertyFactory.lineWidth(5.5f),
                    PropertyFactory.lineOpacity(0.62f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // 2. Main route base halo + electric blue line
        val mainFeatures = if (mainLine.size >= 2) {
            listOf(Feature.fromGeometry(LineString.fromLngLats(mainLine.map { Point.fromLngLat(it.lon(), it.lat()) })))
        } else emptyList()
        upsertSource(style, SRC_ROUTE, FeatureCollection.fromFeatures(mainFeatures)) {
            style.addLayer(
                LineLayer("ud-route-halo", SRC_ROUTE).withProperties(
                    PropertyFactory.lineColor("#FFFFFF"),
                    PropertyFactory.lineWidth(10.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineOpacity(0.92f),
                )
            )
            style.addLayer(
                LineLayer("ud-route-line", SRC_ROUTE).withProperties(
                    PropertyFactory.lineColor("#0758D6"),
                    PropertyFactory.lineWidth(6.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // 3. Elevation grade-colored route overlay (matches dist/terrain.mjs!)
        val elevFeatures = buildList {
            if (showElevationOverlay && terrain != null && mainLine.size >= 2) {
                val dists = TerrainService.lineDistances(mainLine)
                val totalKm = dists.last().coerceAtLeast(0.001)
                val scale = totalKm / terrain.totalKm.coerceAtLeast(0.001)
                for (seg in terrain.segments) {
                    val startTarget = seg.startKm * scale
                    val endTarget = seg.endKm * scale
                    val segPts = mutableListOf<Point>()
                    for (i in mainLine.indices) {
                        if (dists[i] in startTarget..endTarget) {
                            segPts.add(Point.fromLngLat(mainLine[i].lon(), mainLine[i].lat()))
                        }
                    }
                    if (segPts.size >= 2) {
                        add(Feature.fromGeometry(LineString.fromLngLats(segPts)).apply {
                            addStringProperty("color", seg.grade.colorHex)
                        })
                    }
                }
            }
        }
        upsertSource(style, SRC_ELEV_ROUTE, FeatureCollection.fromFeatures(elevFeatures)) {
            style.addLayer(
                LineLayer("ud-elev-route-line", SRC_ELEV_ROUTE).withProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(6.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // 4. Numbered EV charger pins matching Karikuesit list order & EAFO/AFIR colors!
        // Respect the user's filters in both normal and navMode (never silently hide <50 kW).
        val maxPins = 160
        val shownStations = if (stations.size <= maxPins) {
            stations
        } else {
            val step = stations.size.toDouble() / maxPins.toDouble()
            List(maxPins) { i -> stations[(i * step).toInt().coerceIn(stations.indices)] }
        }
        val stationFeatures = shownStations.mapIndexed { idx, s ->
            val color = when {
                s.power() >= 150.0 -> "#7C3AED"
                s.power() >= 50.0 -> "#0758D6"
                s.power() >= 22.0 -> "#10B981"
                s.power() > 0.0 -> "#F59E0B"
                else -> "#64748B"
            }
            Feature.fromGeometry(Point.fromLngLat(s.point().lon(), s.point().lat())).apply {
                addStringProperty("id", s.id())
                addStringProperty("color", color)
                addStringProperty("num", "${idx + 1}")
            }
        }
        upsertSource(style, SRC_STATIONS, FeatureCollection.fromFeatures(stationFeatures)) {
            style.addLayer(
                CircleLayer("ud-stations-circle", SRC_STATIONS).withProperties(
                    PropertyFactory.circleRadius(if (navMode) 11f else 12.5f),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2.4f),
                )
            )
            style.addLayer(
                SymbolLayer("ud-stations-label", SRC_STATIONS).withProperties(
                    PropertyFactory.textField(Expression.get("num")),
                    PropertyFactory.textColor("#FFFFFF"),
                    PropertyFactory.textSize(if (navMode) 9.5f else 10.5f),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true),
                )
            )
        }

        // 5. Interactive Weather Pins along the route (matches app.mjs drawWeatherPins!)
        val wFeatures = if (showWeatherPins && !navMode) {
            weatherPins.mapIndexed { i, wp ->
                val tempTxt = wp.temperatureC?.let { "${wp.icon} ${Math.round(it)}°" } ?: wp.icon
                val borderHex = when {
                    wp.advisories.any { it.isHigh } -> "#C34839"
                    wp.advisories.isNotEmpty() -> "#D38B24"
                    else -> "#0758D6"
                }
                val bgHex = when {
                    wp.advisories.any { it.isHigh } -> "#FEE2E2"
                    wp.advisories.isNotEmpty() -> "#FEF3C7"
                    else -> "#FFFFFF"
                }
                Feature.fromGeometry(Point.fromLngLat(wp.point.lon(), wp.point.lat())).apply {
                    addNumberProperty("wIndex", i)
                    addStringProperty("label", tempTxt)
                    addStringProperty("border", borderHex)
                    addStringProperty("bg", bgHex)
                }
            }
        } else emptyList()
        upsertSource(style, SRC_WEATHER, FeatureCollection.fromFeatures(wFeatures)) {
            style.addLayer(
                CircleLayer("ud-weather-bg", SRC_WEATHER).withProperties(
                    PropertyFactory.circleRadius(18f),
                    PropertyFactory.circleColor(Expression.get("bg")),
                    PropertyFactory.circleStrokeColor(Expression.get("border")),
                    PropertyFactory.circleStrokeWidth(2.2f),
                )
            )
            style.addLayer(
                SymbolLayer("ud-weather-label", SRC_WEATHER).withProperties(
                    PropertyFactory.textField(Expression.get("label")),
                    PropertyFactory.textColor("#152D46"),
                    PropertyFactory.textSize(10f),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true),
                )
            )
        }

        // 6. Origin, numbered ABRP charging stops, and destination markers
        val j = selectedOption?.journey ?: activeJourney
        val stopFeatures = buildList {
            if (j != null) {
                add(Feature.fromGeometry(Point.fromLngLat(j.origin.lon(), j.origin.lat())).apply {
                    addStringProperty("color", "#10B981")
                    addStringProperty("label", "N")
                })
                j.stops.forEachIndexed { idx, stop ->
                    add(Feature.fromGeometry(Point.fromLngLat(stop.station.point().lon(), stop.station.point().lat())).apply {
                        addStringProperty("id", stop.station.id())
                        addStringProperty("color", "#0F2540")
                        addStringProperty("label", "⚡${idx + 1}")
                    })
                }
                add(Feature.fromGeometry(Point.fromLngLat(j.destination.lon(), j.destination.lat())).apply {
                    addStringProperty("color", "#EF4444")
                    addStringProperty("label", "D")
                })
            }
        }
        upsertSource(style, SRC_STOPS, FeatureCollection.fromFeatures(stopFeatures)) {
            style.addLayer(
                CircleLayer("ud-stops-circle", SRC_STOPS).withProperties(
                    PropertyFactory.circleRadius(14f),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2.5f),
                )
            )
            style.addLayer(
                SymbolLayer("ud-stops-label", SRC_STOPS).withProperties(
                    PropertyFactory.textField(Expression.get("label")),
                    PropertyFactory.textColor("#FFFFFF"),
                    PropertyFactory.textSize(11f),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true),
                )
            )
        }

        // 7. Live Terrain Scrubber Cursor pin on route
        val cursorFeatures = if (terrainCursorPoint != null) {
            listOf(Feature.fromGeometry(Point.fromLngLat(terrainCursorPoint.lon(), terrainCursorPoint.lat())))
        } else emptyList()
        upsertSource(style, SRC_TERRAIN_CURSOR, FeatureCollection.fromFeatures(cursorFeatures)) {
            style.addLayer(
                CircleLayer("ud-terrain-cursor", SRC_TERRAIN_CURSOR).withProperties(
                    PropertyFactory.circleRadius(9f),
                    PropertyFactory.circleColor("#F59E0B"),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(3f),
                )
            )
        }

        // 8. Live GPS User Dot
        val userFeatures = if (userLocation != null) {
            listOf(Feature.fromGeometry(Point.fromLngLat(userLocation.lon(), userLocation.lat())))
        } else emptyList()
        upsertSource(style, SRC_USER, FeatureCollection.fromFeatures(userFeatures)) {
            style.addLayer(
                CircleLayer("ud-user-halo", SRC_USER).withProperties(
                    PropertyFactory.circleRadius(14f),
                    PropertyFactory.circleColor("#0758D6"),
                    PropertyFactory.circleOpacity(0.22f),
                )
            )
            style.addLayer(
                CircleLayer("ud-user-dot", SRC_USER).withProperties(
                    PropertyFactory.circleRadius(7.5f),
                    PropertyFactory.circleColor("#0758D6"),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2.5f),
                )
            )
        }

        // 9. RainViewer radar raster layer below route
        applyRadar(style)
    }

    LaunchedEffect(mapRef, targetStyleUrl) {
        val map = mapRef ?: return@LaunchedEffect
        if (loadedStyleUrl != targetStyleUrl) {
            styleReady = false
            lastRadarUrl = null
            loadedStyleUrl = targetStyleUrl
            map.setStyle(targetStyleUrl) { style ->
                styleReady = true
                applyData(style)
            }
        }
    }

    LaunchedEffect(
        styleReady, stations, routeOptions, selectedRouteIndex, hideUnselectedRoutes, showElevationOverlay,
        activeJourney, weatherPins, showWeatherPins, radarTileUrl, radarOpacity,
        terrainCursorPoint, userLocation,
    ) {
        val map = mapRef ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        applyData(style)

        if (!navMode && routeOptions.isNotEmpty()) {
            val key = routeOptions.joinToString("|") { it.id + ":" + it.navRoute.totalKm.toInt() }
            if (key != lastFitKey) {
                lastFitKey = key
                val allPts = routeOptions.flatMap { it.navRoute.line }.map { LatLng(it.lat(), it.lon()) }
                if (allPts.size >= 2) {
                    val bounds = LatLngBounds.Builder().includes(allPts).build()
                    map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 85, 220, 85, 360), 650)
                }
            }
        }
    }

    LaunchedEffect(mapRef, fitTick) {
        val map = mapRef ?: return@LaunchedEffect
        if (fitTick > 0) {
            val pts = (routeOptions.getOrNull(selectedRouteIndex)?.navRoute?.line
                .orEmpty()
                .ifEmpty { routeOptions.flatMap { it.navRoute.line } }
                .ifEmpty { stations.map { it.point() } })
                .map { LatLng(it.lat(), it.lon()) }
            if (pts.size >= 2) {
                val bounds = LatLngBounds.Builder().includes(pts).build()
                map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 85, 200, 85, 260), 550)
            }
        }
    }

    LaunchedEffect(zoomDeltaTick) {
        val map = mapRef ?: return@LaunchedEffect
        val (tick, delta) = zoomDeltaTick
        if (tick > 0 && delta != 0) {
            val nextZoom = (map.cameraPosition.zoom + delta).coerceIn(3.0, 19.0)
            map.animateCamera(CameraUpdateFactory.zoomTo(nextZoom), 280)
        }
    }

    LaunchedEffect(navMode, followUser, userLocation, navBearing, navZoom, navTilt3d) {
        val map = mapRef ?: return@LaunchedEffect
        if (navMode && followUser && userLocation != null) {
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(userLocation.lat(), userLocation.lon()))
                        .zoom(if (navTilt3d) navZoom else (navZoom - 0.8).coerceAtLeast(11.5))
                        .bearing(if (navTilt3d) navBearing else 0.0)
                        .tilt(if (navTilt3d) 52.0 else 0.0)
                        .build()
                ),
                450,
            )
        }
    }

    LaunchedEffect(focusTick) {
        val map = mapRef ?: return@LaunchedEffect
        if (focusTick > 0) {
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder().target(LatLng(center.lat(), center.lon())).zoom(13.0).tilt(0.0).bearing(0.0).build()
                ),
                500,
            )
        }
    }

    AndroidView(
        factory = {
            mapView.getMapAsync { map ->
                mapRef = map
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isAttributionEnabled = true
                map.uiSettings.isLogoEnabled = false
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(center.lat(), center.lon()))
                    .zoom(if (navMode) navZoom else 11.8)
                    .tilt(if (navMode && navTilt3d) 52.0 else 0.0)
                    .build()
                loadedStyleUrl = targetStyleUrl
                map.setStyle(targetStyleUrl) { style ->
                    styleReady = true
                    applyData(style)
                }
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        currentOnUserDragged()
                    }
                }
                map.addOnMapClickListener { latLng ->
                    if (currentPickMode) {
                        currentOnMapPicked(Geo.Point(latLng.latitude, latLng.longitude))
                        return@addOnMapClickListener true
                    }
                    val screenPt = map.projection.toScreenLocation(latLng)
                    val hitRadius = 28f * context.resources.displayMetrics.density.coerceAtLeast(1f) * 0.65f
                    val hitBox = RectF(
                        screenPt.x - hitRadius,
                        screenPt.y - hitRadius,
                        screenPt.x + hitRadius,
                        screenPt.y + hitRadius,
                    )
                    // 1. Stop or numbered EV charger tap (circle OR label layer, forgiving hit box!)
                    val stopId = map.queryRenderedFeatures(hitBox, "ud-stops-circle", "ud-stops-label")
                        .firstOrNull { !it.getStringProperty("id").isNullOrBlank() }
                        ?.getStringProperty("id")
                        ?: map.queryRenderedFeatures(hitBox, "ud-stations-circle", "ud-stations-label")
                            .firstOrNull { !it.getStringProperty("id").isNullOrBlank() }
                            ?.getStringProperty("id")
                    if (stopId != null) {
                        val hit = currentRouteOptions.getOrNull(currentSelectedRouteIndex)
                            ?.journey?.stops?.firstOrNull { it.station.id() == stopId }?.station
                            ?: currentActiveJourney?.stops?.firstOrNull { it.station.id() == stopId }?.station
                            ?: currentStations.firstOrNull { it.id() == stopId }
                            ?: currentRouteOptions.getOrNull(currentSelectedRouteIndex)
                                ?.corridorStations?.firstOrNull { it.id() == stopId }
                        if (hit != null) {
                            currentOnStationSelected(hit)
                            return@addOnMapClickListener true
                        }
                    }
                    // 2. Weather pin tap
                    val wIdx = map.queryRenderedFeatures(hitBox, "ud-weather-bg", "ud-weather-label")
                        .firstOrNull()?.getNumberProperty("wIndex")?.toInt()
                    if (wIdx != null) {
                        currentOnWeatherPinSelected(wIdx)
                        return@addOnMapClickListener true
                    }
                    // 3. Alternative route line tap
                    val altIdx = map.queryRenderedFeatures(hitBox, "ud-alt-routes-line")
                        .firstOrNull()?.getNumberProperty("routeIndex")?.toInt()
                    if (altIdx != null && altIdx in currentRouteOptions.indices) {
                        currentOnRouteOptionSelected(altIdx)
                        return@addOnMapClickListener true
                    }
                    false
                }
            }
            mapView
        },
        modifier = modifier,
    )
}
