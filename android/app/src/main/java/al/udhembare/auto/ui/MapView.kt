package al.udhembare.auto.ui

import al.udhembare.auto.Geo
import al.udhembare.auto.Station
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.RouteOption
import al.udhembare.auto.ev.TerrainService
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
private const val STYLE_DARK = "https://tiles.openfreemap.org/styles/dark"

private const val SRC_ALT_ROUTES = "abrp-alt-routes-src"
private const val SRC_ROUTE = "abrp-route-src"
private const val SRC_ELEV_ROUTE = "abrp-elev-route-src"
private const val SRC_STATIONS = "abrp-stations-src"
private const val SRC_STOPS = "abrp-stops-src"
private const val SRC_USER = "abrp-user-src"

@Composable
fun UdhembareMapView(
    center: Geo.Point,
    focusTick: Int,
    isDark: Boolean,
    stations: List<Station>,
    routeOptions: List<RouteOption>,
    selectedRouteIndex: Int,
    showElevationOverlay: Boolean,
    activeJourney: PlannedJourney?,
    userLocation: Geo.Point? = null,
    navMode: Boolean = false,
    navBearing: Double = 0.0,
    navZoom: Double = 16.5,
    navTilt3d: Boolean = true,
    followUser: Boolean = true,
    onStationSelected: (Station) -> Unit = {},
    onRouteOptionSelected: (Int) -> Unit = {},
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
    val targetStyleUrl = if (isDark) STYLE_DARK else STYLE_LIGHT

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

    fun applyData(style: Style) {
        val selectedOption = routeOptions.getOrNull(selectedRouteIndex)
        val mainLine = selectedOption?.navRoute?.line ?: activeJourney?.line.orEmpty()
        val terrain = selectedOption?.terrain

        // 1. Unselected alternative routes (Google Maps style muted lines)
        val altFeatures = buildList {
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
                LineLayer("abrp-alt-routes-line", SRC_ALT_ROUTES).withProperties(
                    PropertyFactory.lineColor("#64748B"),
                    PropertyFactory.lineWidth(5.5f),
                    PropertyFactory.lineOpacity(0.65f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // 2. Selected main route base halo + line
        val mainFeatures = if (mainLine.size >= 2) {
            listOf(Feature.fromGeometry(LineString.fromLngLats(mainLine.map { Point.fromLngLat(it.lon(), it.lat()) })))
        } else emptyList()
        upsertSource(style, SRC_ROUTE, FeatureCollection.fromFeatures(mainFeatures)) {
            style.addLayer(
                LineLayer("abrp-route-halo", SRC_ROUTE).withProperties(
                    PropertyFactory.lineColor("#FFFFFF"),
                    PropertyFactory.lineWidth(10.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineOpacity(0.9f),
                )
            )
            style.addLayer(
                LineLayer("abrp-route-line", SRC_ROUTE).withProperties(
                    PropertyFactory.lineColor("#0758D6"),
                    PropertyFactory.lineWidth(6.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // 3. Elevation grade-colored route overlay (when enabled & terrain loaded)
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
                LineLayer("abrp-elev-route-line", SRC_ELEV_ROUTE).withProperties(
                    PropertyFactory.lineColor(Expression.get("color")),
                    PropertyFactory.lineWidth(6.5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // 4. Charging stations (hidden in dense 3D nav unless ultra/corridor)
        val shownStations = if (navMode) stations.filter { it.power() >= 50.0 }.take(60) else stations.take(220)
        val stationFeatures = shownStations.map { s ->
            val color = when {
                s.power() >= 150.0 -> "#7C3AED"
                s.power() >= 50.0 -> "#0758D6"
                s.power() >= 22.0 -> "#10B981"
                else -> "#F59E0B"
            }
            Feature.fromGeometry(Point.fromLngLat(s.point().lon(), s.point().lat())).apply {
                addStringProperty("id", s.id())
                addStringProperty("color", color)
            }
        }
        upsertSource(style, SRC_STATIONS, FeatureCollection.fromFeatures(stationFeatures)) {
            style.addLayer(
                CircleLayer("abrp-stations-layer", SRC_STATIONS).withProperties(
                    PropertyFactory.circleRadius(if (navMode) 6f else 7f),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2f),
                )
            )
        }

        // 5. Origin, numbered stops, destination pins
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
                        addStringProperty("color", "#0758D6")
                        addStringProperty("label", "${idx + 1}")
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
                CircleLayer("abrp-stops-circle", SRC_STOPS).withProperties(
                    PropertyFactory.circleRadius(13f),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2.5f),
                )
            )
            style.addLayer(
                SymbolLayer("abrp-stops-label", SRC_STOPS).withProperties(
                    PropertyFactory.textField(Expression.get("label")),
                    PropertyFactory.textColor("#FFFFFF"),
                    PropertyFactory.textSize(12f),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true),
                )
            )
        }

        // 6. Live user position puck
        val userFeatures = if (userLocation != null) {
            listOf(Feature.fromGeometry(Point.fromLngLat(userLocation.lon(), userLocation.lat())))
        } else emptyList()
        upsertSource(style, SRC_USER, FeatureCollection.fromFeatures(userFeatures)) {
            style.addLayer(
                CircleLayer("abrp-user-halo", SRC_USER).withProperties(
                    PropertyFactory.circleRadius(13f),
                    PropertyFactory.circleColor("#0758D6"),
                    PropertyFactory.circleOpacity(0.22f),
                )
            )
            style.addLayer(
                CircleLayer("abrp-user-dot", SRC_USER).withProperties(
                    PropertyFactory.circleRadius(7.5f),
                    PropertyFactory.circleColor("#0758D6"),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2.5f),
                )
            )
        }
    }

    LaunchedEffect(mapRef, targetStyleUrl) {
        val map = mapRef ?: return@LaunchedEffect
        if (loadedStyleUrl != targetStyleUrl) {
            styleReady = false
            loadedStyleUrl = targetStyleUrl
            map.setStyle(targetStyleUrl) { style ->
                styleReady = true
                applyData(style)
            }
        }
    }

    LaunchedEffect(styleReady, stations, routeOptions, selectedRouteIndex, showElevationOverlay, activeJourney, userLocation) {
        val map = mapRef ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        applyData(style)

        // Fit camera across all alternative routes once when route set changes
        if (!navMode && routeOptions.isNotEmpty()) {
            val key = routeOptions.joinToString("|") { it.id + ":" + it.navRoute.totalKm.toInt() }
            if (key != lastFitKey) {
                lastFitKey = key
                val allLatLngs = routeOptions.flatMap { it.navRoute.line }.map { LatLng(it.lat(), it.lon()) }
                if (allLatLngs.size >= 2) {
                    val bounds = LatLngBounds.Builder().includes(allLatLngs).build()
                    map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 90, 220, 90, 480), 650)
                }
            }
        }
    }

    // Smooth 3D navigation camera tracking
    LaunchedEffect(navMode, followUser, userLocation, navBearing, navZoom, navTilt3d) {
        val map = mapRef ?: return@LaunchedEffect
        if (navMode && followUser && userLocation != null) {
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(userLocation.lat(), userLocation.lon()))
                        .zoom(navZoom)
                        .bearing(navBearing)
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
                    .zoom(if (navMode) navZoom else 11.5)
                    .tilt(if (navMode && navTilt3d) 52.0 else 0.0)
                    .build()
                loadedStyleUrl = targetStyleUrl
                map.setStyle(targetStyleUrl) { style ->
                    styleReady = true
                    applyData(style)
                }
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        onUserDragged()
                    }
                }
                map.addOnMapClickListener { latLng ->
                    val screenPt = map.projection.toScreenLocation(latLng)
                    // 1. Check stop/station taps first
                    val stopId = map.queryRenderedFeatures(screenPt, "abrp-stops-circle").firstOrNull()?.getStringProperty("id")
                        ?: map.queryRenderedFeatures(screenPt, "abrp-stations-layer").firstOrNull()?.getStringProperty("id")
                    if (stopId != null) {
                        val hit = routeOptions.getOrNull(selectedRouteIndex)?.journey?.stops?.firstOrNull { it.station.id() == stopId }?.station
                            ?: activeJourney?.stops?.firstOrNull { it.station.id() == stopId }?.station
                            ?: stations.firstOrNull { it.id() == stopId }
                        if (hit != null) {
                            onStationSelected(hit)
                            return@addOnMapClickListener true
                        }
                    }
                    // 2. Check tap on alternative route line (Google Maps style!)
                    val altIdx = map.queryRenderedFeatures(screenPt, "abrp-alt-routes-line")
                        .firstOrNull()?.getNumberProperty("routeIndex")?.toInt()
                    if (altIdx != null && altIdx in routeOptions.indices) {
                        onRouteOptionSelected(altIdx)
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
