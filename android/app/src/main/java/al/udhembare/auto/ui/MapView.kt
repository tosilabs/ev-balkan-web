package al.udhembare.auto.ui

import al.udhembare.auto.Geo
import al.udhembare.auto.Station
import al.udhembare.auto.ev.PlannedJourney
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

private const val SRC_ROUTE = "abrp-route-src"
private const val SRC_STATIONS = "abrp-stations-src"
private const val SRC_STOPS = "abrp-stops-src"

@Composable
fun UdhembareMapView(
    center: Geo.Point,
    focusTick: Int,
    isDark: Boolean,
    stations: List<Station>,
    journey: PlannedJourney?,
    onStationSelected: (Station) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    remember { MapLibre.getInstance(context.applicationContext) }

    val mapView = remember {
        MapView(context).apply { onCreate(Bundle()) }
    }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }
    var loadedStyleUrl by remember { mutableStateOf<String?>(null) }
    var lastJourneyKey by remember { mutableStateOf<String?>(null) }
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

    fun applyData(style: Style) {
        // 1. Route line
        val routeCoords = journey?.line.orEmpty().map { Point.fromLngLat(it.lon(), it.lat()) }
        val routeFeatures = if (routeCoords.size >= 2) {
            listOf(Feature.fromGeometry(LineString.fromLngLats(routeCoords)))
        } else emptyList()
        val routeSource = style.getSourceAs<GeoJsonSource>(SRC_ROUTE)
        if (routeSource != null) {
            routeSource.setGeoJson(FeatureCollection.fromFeatures(routeFeatures))
        } else {
            style.addSource(GeoJsonSource(SRC_ROUTE, FeatureCollection.fromFeatures(routeFeatures)))
            style.addLayer(
                LineLayer("abrp-route-halo", SRC_ROUTE).withProperties(
                    PropertyFactory.lineColor("#FFFFFF"),
                    PropertyFactory.lineWidth(9f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineOpacity(0.85f),
                )
            )
            style.addLayer(
                LineLayer("abrp-route-line", SRC_ROUTE).withProperties(
                    PropertyFactory.lineColor("#0758D6"),
                    PropertyFactory.lineWidth(5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // 2. All stations (colored by power tier)
        val stationFeatures = stations.take(250).map { s ->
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
        val stationSource = style.getSourceAs<GeoJsonSource>(SRC_STATIONS)
        if (stationSource != null) {
            stationSource.setGeoJson(FeatureCollection.fromFeatures(stationFeatures))
        } else {
            style.addSource(GeoJsonSource(SRC_STATIONS, FeatureCollection.fromFeatures(stationFeatures)))
            style.addLayer(
                CircleLayer("abrp-stations-layer", SRC_STATIONS).withProperties(
                    PropertyFactory.circleRadius(7f),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2f),
                )
            )
        }

        // 3. Planned ABRP stops + origin/destination pins
        val stopFeatures = buildList {
            if (journey != null) {
                add(Feature.fromGeometry(Point.fromLngLat(journey.origin.lon(), journey.origin.lat())).apply {
                    addStringProperty("color", "#10B981")
                    addStringProperty("label", "N")
                    addStringProperty("kind", "origin")
                })
                journey.stops.forEachIndexed { idx, stop ->
                    add(Feature.fromGeometry(Point.fromLngLat(stop.station.point().lon(), stop.station.point().lat())).apply {
                        addStringProperty("id", stop.station.id())
                        addStringProperty("color", "#0758D6")
                        addStringProperty("label", "${idx + 1}")
                        addStringProperty("kind", "stop")
                    })
                }
                add(Feature.fromGeometry(Point.fromLngLat(journey.destination.lon(), journey.destination.lat())).apply {
                    addStringProperty("color", "#EF4444")
                    addStringProperty("label", "D")
                    addStringProperty("kind", "dest")
                })
            }
        }
        val stopSource = style.getSourceAs<GeoJsonSource>(SRC_STOPS)
        if (stopSource != null) {
            stopSource.setGeoJson(FeatureCollection.fromFeatures(stopFeatures))
        } else {
            style.addSource(GeoJsonSource(SRC_STOPS, FeatureCollection.fromFeatures(stopFeatures)))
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

    LaunchedEffect(styleReady, stations, journey) {
        val map = mapRef ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        applyData(style)

        // Auto-fit route bounds once per new planned journey
        val key = journey?.let { "${it.origin.lat()},${it.origin.lon()}-${it.destination.lat()},${it.destination.lon()}-${it.stops.size}" }
        if (journey != null && key != lastJourneyKey) {
            lastJourneyKey = key
            val pts = (journey.line.ifEmpty { listOf(journey.origin, journey.destination) })
                .map { LatLng(it.lat(), it.lon()) }
            if (pts.size >= 2) {
                val bounds = LatLngBounds.Builder().includes(pts).build()
                map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 100, 260, 100, 520), 650)
            }
        }
    }

    LaunchedEffect(focusTick) {
        val map = mapRef ?: return@LaunchedEffect
        if (focusTick > 0) {
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder().target(LatLng(center.lat(), center.lon())).zoom(12.5).build()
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
                    .zoom(11.5)
                    .build()
                loadedStyleUrl = targetStyleUrl
                map.setStyle(targetStyleUrl) { style ->
                    styleReady = true
                    applyData(style)
                }
                map.addOnMapClickListener { latLng ->
                    val screenPt = map.projection.toScreenLocation(latLng)
                    val stopHits = map.queryRenderedFeatures(screenPt, "abrp-stops-circle")
                    val hitId = stopHits.firstOrNull()?.getStringProperty("id")
                        ?: map.queryRenderedFeatures(screenPt, "abrp-stations-layer")
                            .firstOrNull()?.getStringProperty("id")
                    if (hitId != null) {
                        val match = journey?.stops?.firstOrNull { it.station.id() == hitId }?.station
                            ?: stations.firstOrNull { it.id() == hitId }
                        if (match != null) {
                            onStationSelected(match)
                            return@addOnMapClickListener true
                        }
                    }
                    false
                }
            }
            mapView
        },
        modifier = modifier,
    )
}
