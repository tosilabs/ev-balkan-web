package al.udhembare.auto

import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.RouteOption
import android.app.Presentation
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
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

/**
 * Renders a full-screen Waze-style MapLibre GL vector map directly onto the Android Auto Surface
 * using VirtualDisplay + Presentation. Gracefully no-ops in headless Robolectric tests.
 */
class CarMapRenderer(private val carContext: CarContext) : SurfaceCallback {
    private val main = Handler(Looper.getMainLooper())
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var styleReady = false
    private var currentDark = false
    private var widthPx = 0
    private var heightPx = 0
    private var visibleArea: Rect? = null
    private var stableArea: Rect? = null

    private var userPoint: Geo.Point = Geo.Point(41.9981, 21.4254)
    private var userBearing: Double = 0.0
    private var followUser: Boolean = false
    private var tilt3d: Boolean = false
    private var zoomLevel: Double = 13.5
    private var stations: List<Station> = emptyList()
    private var routeOptions: List<RouteOption> = emptyList()
    private var selectedRouteIndex: Int = 0
    private var activeJourney: PlannedJourney? = null

    fun attach() {
        runCatching {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        }
    }

    fun is3d(): Boolean = tilt3d

    fun updateTheme(isDark: Boolean) {
        if (currentDark == isDark && map != null) return
        currentDark = isDark
        main.post { loadStyle() }
    }

    fun updateData(
        stations: List<Station> = this.stations,
        routeOptions: List<RouteOption> = this.routeOptions,
        selectedRouteIndex: Int = this.selectedRouteIndex,
        activeJourney: PlannedJourney? = this.activeJourney,
    ) {
        this.stations = stations
        this.routeOptions = routeOptions
        this.selectedRouteIndex = selectedRouteIndex
        this.activeJourney = activeJourney
        main.post { renderLayers() }
    }

    fun updatePosition(point: Geo.Point, bearing: Double = userBearing, speedMps: Double = 0.0) {
        userPoint = point
        if (bearing.isFinite()) userBearing = bearing
        if (followUser) {
            zoomLevel = if (speedMps > 20.0) 14.5 else if (speedMps > 8.0) 15.2 else 15.8
        }
        main.post {
            renderLayers()
            if (followUser) moveCameraToUser()
        }
    }

    fun setFollowUser(follow: Boolean) {
        followUser = follow
        if (follow) main.post { moveCameraToUser() }
    }

    fun zoomBy(delta: Double) {
        zoomLevel = (zoomLevel + delta).coerceIn(5.0, 19.0)
        main.post {
            map?.animateCamera(CameraUpdateFactory.zoomTo(zoomLevel), 250)
        }
    }

    fun toggle3d() {
        tilt3d = !tilt3d
        if (tilt3d) {
            followUser = true
            main.post { moveCameraToUser() }
        } else {
            main.post {
                val m = map ?: return@post
                m.animateCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder()
                            .target(m.cameraPosition.target)
                            .zoom(m.cameraPosition.zoom)
                            .bearing(0.0)
                            .tilt(0.0)
                            .build()
                    ),
                    350,
                )
            }
        }
    }

    fun fitActiveRoute() {
        main.post {
            val pts = (routeOptions.getOrNull(selectedRouteIndex)?.navRoute?.line
                .orEmpty()
                .ifEmpty { activeJourney?.line.orEmpty() })
                .map { LatLng(it.lat(), it.lon()) }
            if (pts.size >= 2) {
                followUser = false
                val bounds = LatLngBounds.Builder().includes(pts).build()
                map?.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 96), 500)
            }
        }
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface ?: return
        widthPx = surfaceContainer.width
        heightPx = surfaceContainer.height
        if (widthPx <= 0 || heightPx <= 0) return

        main.post {
            destroySurfaceObjects()
            runCatching {
                MapLibre.getInstance(carContext.applicationContext)
                val dm = carContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                virtualDisplay = dm.createVirtualDisplay(
                    "udhembare-car-map",
                    widthPx,
                    heightPx,
                    surfaceContainer.dpi.coerceAtLeast(120),
                    surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                )
                val display = virtualDisplay?.display ?: return@runCatching
                val pres = Presentation(carContext, display)
                val mv = MapView(pres.context)
                mv.onCreate(Bundle())
                mv.onStart()
                mv.onResume()
                pres.setContentView(mv)
                pres.show()
                presentation = pres
                mapView = mv

                mv.getMapAsync { m ->
                    map = m
                    m.uiSettings.isCompassEnabled = false
                    m.uiSettings.isLogoEnabled = false
                    m.uiSettings.isAttributionEnabled = false
                    currentDark = carContext.isDarkMode
                    m.cameraPosition = CameraPosition.Builder()
                        .target(LatLng(userPoint.lat(), userPoint.lon()))
                        .zoom(zoomLevel)
                        .tilt(if (tilt3d) 50.0 else 0.0)
                        .bearing(userBearing)
                        .build()
                    loadStyle()
                }
            }
        }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        this.stableArea = stableArea
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        followUser = false
        main.post {
            map?.scrollBy(-distanceX, -distanceY, 0)
        }
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return
        val delta = kotlin.math.ln(scaleFactor.toDouble()) / kotlin.math.ln(2.0)
        zoomLevel = (zoomLevel + delta).coerceIn(5.0, 19.0)
        main.post {
            map?.moveCamera(CameraUpdateFactory.zoomTo(zoomLevel))
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        main.post { destroySurfaceObjects() }
    }

    fun release() {
        main.post { destroySurfaceObjects() }
    }

    private fun loadStyle() {
        val m = map ?: return
        styleReady = false
        val url = if (currentDark) {
            "https://tiles.openfreemap.org/styles/dark"
        } else {
            "https://tiles.openfreemap.org/styles/liberty"
        }
        m.setStyle(url) { style ->
            styleReady = true
            renderLayers(style)
        }
    }

    private fun moveCameraToUser() {
        val m = map ?: return
        m.animateCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder()
                    .target(LatLng(userPoint.lat(), userPoint.lon()))
                    .zoom(zoomLevel)
                    .bearing(if (tilt3d) userBearing else 0.0)
                    .tilt(if (tilt3d) 52.0 else 0.0)
                    .build()
            ),
            400,
        )
    }

    private fun renderLayers(explicitStyle: Style? = null) {
        val style = explicitStyle ?: map?.style ?: return
        if (!styleReady) return

        fun upsert(srcId: String, fc: FeatureCollection, onCreate: () -> Unit) {
            val s = style.getSourceAs<GeoJsonSource>(srcId)
            if (s != null) s.setGeoJson(fc)
            else {
                style.addSource(GeoJsonSource(srcId, fc))
                onCreate()
            }
        }

        // Alternative routes (Waze-style muted lines)
        val altFeatures = buildList {
            routeOptions.forEachIndexed { i, opt ->
                if (i != selectedRouteIndex && opt.navRoute.line.size >= 2) {
                    add(Feature.fromGeometry(LineString.fromLngLats(opt.navRoute.line.map { Point.fromLngLat(it.lon(), it.lat()) })))
                }
            }
        }
        upsert("car-alt-src", FeatureCollection.fromFeatures(altFeatures)) {
            style.addLayer(
                LineLayer("car-alt-line", "car-alt-src").withProperties(
                    PropertyFactory.lineColor("#64748B"),
                    PropertyFactory.lineWidth(7f),
                    PropertyFactory.lineOpacity(0.55f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // Active bold Waze-style route polyline (bright cyan/purple/blue casing!)
        val mainLine = routeOptions.getOrNull(selectedRouteIndex)?.navRoute?.line
            ?: activeJourney?.line.orEmpty()
        val mainFeatures = if (mainLine.size >= 2) {
            listOf(Feature.fromGeometry(LineString.fromLngLats(mainLine.map { Point.fromLngLat(it.lon(), it.lat()) })))
        } else emptyList()
        upsert("car-route-src", FeatureCollection.fromFeatures(mainFeatures)) {
            style.addLayer(
                LineLayer("car-route-casing", "car-route-src").withProperties(
                    PropertyFactory.lineColor("#1E3A8A"),
                    PropertyFactory.lineWidth(14f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
            style.addLayer(
                LineLayer("car-route-line", "car-route-src").withProperties(
                    PropertyFactory.lineColor("#38BDF8"),
                    PropertyFactory.lineWidth(9f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
        }

        // EV Charger pins color-coded by speed tier (evenly sampled across entire route)
        val shownStations = if (stations.size <= 120) {
            stations
        } else {
            val step = stations.size.toDouble() / 120.0
            List(120) { i -> stations[(i * step).toInt().coerceIn(stations.indices)] }
        }
        val stFeatures = shownStations.mapIndexed { i, st ->
            val color = when {
                st.power() >= 150.0 -> "#7C3AED"
                st.power() >= 50.0 -> "#0758D6"
                st.power() >= 22.0 -> "#10B981"
                st.power() > 0.0 -> "#F59E0B"
                else -> "#64748B"
            }
            Feature.fromGeometry(Point.fromLngLat(st.point().lon(), st.point().lat())).apply {
                addStringProperty("color", color)
                addStringProperty("num", "${i + 1}")
            }
        }
        upsert("car-stations-src", FeatureCollection.fromFeatures(stFeatures)) {
            style.addLayer(
                CircleLayer("car-stations-circle", "car-stations-src").withProperties(
                    PropertyFactory.circleRadius(12f),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2.5f),
                )
            )
            style.addLayer(
                SymbolLayer("car-stations-label", "car-stations-src").withProperties(
                    PropertyFactory.textField(Expression.get("num")),
                    PropertyFactory.textColor("#FFFFFF"),
                    PropertyFactory.textSize(10.5f),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true),
                )
            )
        }

        // Planned ABRP stops
        val stopFeatures = (routeOptions.getOrNull(selectedRouteIndex)?.journey ?: activeJourney)
            ?.stops.orEmpty().mapIndexed { i, stop ->
                Feature.fromGeometry(Point.fromLngLat(stop.station.point().lon(), stop.station.point().lat())).apply {
                    addStringProperty("label", "⚡${i + 1}")
                }
            }
        upsert("car-stops-src", FeatureCollection.fromFeatures(stopFeatures)) {
            style.addLayer(
                CircleLayer("car-stops-circle", "car-stops-src").withProperties(
                    PropertyFactory.circleRadius(15f),
                    PropertyFactory.circleColor("#10B981"),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(3f),
                )
            )
            style.addLayer(
                SymbolLayer("car-stops-label", "car-stops-src").withProperties(
                    PropertyFactory.textField(Expression.get("label")),
                    PropertyFactory.textColor("#FFFFFF"),
                    PropertyFactory.textSize(11.5f),
                    PropertyFactory.textAllowOverlap(true),
                    PropertyFactory.textIgnorePlacement(true),
                )
            )
        }

        // Waze-style car position puck
        val userFeat = listOf(Feature.fromGeometry(Point.fromLngLat(userPoint.lon(), userPoint.lat())))
        upsert("car-user-src", FeatureCollection.fromFeatures(userFeat)) {
            style.addLayer(
                CircleLayer("car-user-halo", "car-user-src").withProperties(
                    PropertyFactory.circleRadius(18f),
                    PropertyFactory.circleColor("#38BDF8"),
                    PropertyFactory.circleOpacity(0.28f),
                )
            )
            style.addLayer(
                CircleLayer("car-user-dot", "car-user-src").withProperties(
                    PropertyFactory.circleRadius(9.5f),
                    PropertyFactory.circleColor("#0758D6"),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(3.5f),
                )
            )
        }
    }

    private fun destroySurfaceObjects() {
        styleReady = false
        map = null
        runCatching {
            mapView?.onPause()
            mapView?.onStop()
            mapView?.onDestroy()
        }
        mapView = null
        runCatching { presentation?.dismiss() }
        presentation = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
    }
}
