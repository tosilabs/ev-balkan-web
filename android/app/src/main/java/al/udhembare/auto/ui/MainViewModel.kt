package al.udhembare.auto.ui

import al.udhembare.auto.DeviceLocation
import al.udhembare.auto.Geo
import al.udhembare.auto.NavigationTarget
import al.udhembare.auto.Repository
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import al.udhembare.auto.ev.AppStore
import al.udhembare.auto.ev.ChargerSourceId
import al.udhembare.auto.ev.EvRouteRepository
import al.udhembare.auto.ev.NavRoute
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.RadarData
import al.udhembare.auto.ev.RouteOption
import al.udhembare.auto.ev.RouteWeatherSummary
import al.udhembare.auto.ev.ThemeMode
import al.udhembare.auto.ev.TripHistoryEntry
import al.udhembare.auto.ev.VehicleProfile
import al.udhembare.auto.ev.WeatherService
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/** Exact panel set mirroring dist/index.html & dist/interface.mjs. */
enum class MapPanel {
    NONE,
    SEARCH,
    RESULTS,
    JOURNEY,
    WEATHER,
    TERRAIN,
    STATION,
    MENU,
    LAYERS,
    VEHICLE,
    SAVED,
    HISTORY,
    SOURCES,
}

enum class SearchTab { NEAR, ROUTE, PLACE }

data class StationTravelInfo(
    val distanceKm: Double,
    val durationMin: Double,
    val originLabel: String,
)

data class MainUiState(
    val openPanel: MapPanel = MapPanel.NONE,
    val drivingMode: Boolean = false,
    val navActive: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val mapCenter: Geo.Point = AppStore.DEFAULT_SKOPJE,
    val userLocation: Geo.Point? = null,
    val mapFocusTick: Int = 0,
    val fitTick: Int = 0,
    val zoomDeltaTick: Pair<Int, Int> = 0 to 0,
    val pickTarget: String? = null, // "origin" | "destination" | "place" | "travel"
    // Search & filters (matching dist/index.html #search-dialog)
    val searchTab: SearchTab = SearchTab.NEAR,
    val options: SearchOptions = SearchOptions.defaults(),
    val open24Only: Boolean = false,
    val activeOnly: Boolean = false,
    val routeOrder: String = "progress", // progress | near | offset
    val navigationTarget: NavigationTarget = NavigationTarget.WAZE,
    val vehicle: VehicleProfile = VehicleProfile.PRESETS.first(),
    val originText: String = "",
    val originPoint: Geo.Point? = null,
    val destinationText: String = "",
    val destinationPoint: Geo.Point? = null,
    val originSuggestions: List<Repository.Place> = emptyList(),
    val destSuggestions: List<Repository.Place> = emptyList(),
    val planMode: PlanMode = PlanMode.TIME,
    val corridorKm: Double = 10.0,
    val routeSheetMinimized: Boolean = false,
    // Results & routes
    val stations: List<Station> = emptyList(),
    val stationNote: String = "",
    val routeOptions: List<RouteOption> = emptyList(),
    val selectedRouteIndex: Int = 0,
    val activeJourney: PlannedJourney? = null,
    val excludedStopIds: Set<String> = emptySet(),
    // Weather & RainViewer radar (matching #weather-panel)
    val weather: RouteWeatherSummary? = null,
    val weatherLoading: Boolean = false,
    val weatherArrivalMode: Boolean = true,
    val showWeatherPins: Boolean = true,
    val selectedWeatherIndex: Int = 0,
    val radarEnabled: Boolean = false,
    val radarData: RadarData? = null,
    val radarFrameIndex: Int = 0,
    val radarOpacity: Float = 0.65f,
    val radarPlaying: Boolean = false,
    val radarStatus: String = "Aktivizo për pamjet e fundit RainViewer.",
    // Elevation & interactive scrubber (#terrain-panel)
    val elevationOverlay: Boolean = true,
    val terrainCursorIndex: Int = 0,
    // Station detail travel time (#station-panel)
    val selectedStation: Station? = null,
    val stationTravel: StationTravelInfo? = null,
    val stationTravelLoading: Boolean = false,
    // Multi-source charger databases
    val enabledSources: Set<ChargerSourceId> = setOf(ChargerSourceId.REGISTRY, ChargerSourceId.OVERPASS, ChargerSourceId.FINES_LIVE),
    val ocmApiKey: String = "",
    // Voice guidance
    val voiceGuidance: Boolean = true,
    // Saved & history
    val favorites: List<Station> = emptyList(),
    val favoriteIds: Set<String> = emptySet(),
    val history: List<TripHistoryEntry> = emptyList(),
    val loading: Boolean = false,
    val locating: Boolean = false,
    val statusText: String = "Duke përgatitur hartën…",
    val statusIsError: Boolean = false,
    val snackMessage: String? = null,
) {
    val selectedRouteOption: RouteOption? get() = routeOptions.getOrNull(selectedRouteIndex)
    val currentRadarTileUrl: String?
        get() = if (radarEnabled) radarData?.tileUrl(radarFrameIndex) else null
    val terrainCursorPoint: Geo.Point?
        get() = if (openPanel == MapPanel.TERRAIN) {
            selectedRouteOption?.terrain?.points?.getOrNull(terrainCursorIndex)?.point
        } else null
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = AppStore(app)
    private val baseRepo = Repository(app)
    private val routeRepo = EvRouteRepository(app)

    private var cancelLocation: Runnable = Runnable {}
    private var originSearchJob: Job? = null
    private var destSearchJob: Job? = null
    private var activeTaskJob: Job? = null
    private var weatherJob: Job? = null
    private var radarPlayJob: Job? = null
    private var travelJob: Job? = null

    private val _state = MutableStateFlow(
        MainUiState(
            themeMode = store.themeMode(),
            mapCenter = store.lastCenter(),
            options = baseRepo.options(),
            navigationTarget = baseRepo.navigation(),
            vehicle = store.vehicleProfile(),
            activeJourney = store.activeJourney(),
            originText = store.activeJourney()?.originLabel.orEmpty(),
            originPoint = store.activeJourney()?.origin,
            destinationText = store.activeJourney()?.destinationLabel.orEmpty(),
            destinationPoint = store.activeJourney()?.destination,
            enabledSources = store.enabledSources(),
            ocmApiKey = store.ocmApiKey(),
            elevationOverlay = store.elevationOverlayEnabled(),
            voiceGuidance = store.voiceGuidanceEnabled(),
            favorites = store.favorites(),
            favoriteIds = store.favoriteIds(),
            history = store.history(),
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    init {
        // Non-blocking startup: load nearby stations AND local weather immediately!
        loadNearby(store.lastCenter(), focusMap = false)
        loadWeatherFor(null, store.lastCenter(), null)
    }

    // ---------- Panel & Navigation state ----------
    fun openPanel(panel: MapPanel) {
        if (panel != MapPanel.WEATHER) stopRadarPlay()
        _state.update { it.copy(openPanel = panel, originSuggestions = emptyList(), destSuggestions = emptyList()) }
    }

    fun closePanels() {
        stopRadarPlay()
        _state.update { it.copy(openPanel = MapPanel.NONE, selectedStation = null) }
    }

    fun setDrivingMode(enabled: Boolean) {
        _state.update { it.copy(drivingMode = enabled, openPanel = MapPanel.NONE) }
    }

    fun startInAppNavigation() {
        val opt = _state.value.selectedRouteOption
        if (opt == null) {
            _state.update { it.copy(snackMessage = "Krijo një itinerar fillimisht.") }
            return
        }
        store.saveActiveJourney(opt.journey)
        _state.update { it.copy(navActive = true, drivingMode = false, openPanel = MapPanel.NONE) }
    }

    fun stopInAppNavigation() {
        _state.update { it.copy(navActive = false) }
    }

    fun clearSnack() {
        _state.update { it.copy(snackMessage = null) }
    }

    fun fitFullView() {
        _state.update { it.copy(fitTick = it.fitTick + 1) }
    }

    fun zoomBy(delta: Int) {
        _state.update { it.copy(zoomDeltaTick = (it.zoomDeltaTick.first + 1) to delta) }
    }

    fun startPickOnMap(target: String) {
        _state.update { it.copy(pickTarget = target, openPanel = MapPanel.NONE) }
    }

    fun cancelPickOnMap() {
        _state.update { it.copy(pickTarget = null) }
    }

    fun onMapPicked(point: Geo.Point) {
        val target = _state.value.pickTarget ?: return
        val label = String.format(java.util.Locale.ROOT, "%.5f, %.5f", point.lat(), point.lon())
        _state.update { it.copy(pickTarget = null) }
        when (target) {
            "origin" -> _state.update { it.copy(originText = label, originPoint = point, searchTab = SearchTab.ROUTE, openPanel = MapPanel.SEARCH) }
            "destination" -> _state.update { it.copy(destinationText = label, destinationPoint = point, searchTab = SearchTab.ROUTE, openPanel = MapPanel.SEARCH) }
            "travel" -> _state.value.selectedStation?.let { calculateStationTravel(it, point, "Nisja manuale") }
            else -> {
                _state.update { it.copy(destinationText = label, destinationPoint = point, searchTab = SearchTab.PLACE) }
                loadNearby(point, focusMap = true)
            }
        }
    }

    fun setRouteSheetMinimized(min: Boolean) {
        _state.update { it.copy(routeSheetMinimized = min) }
    }

    // ---------- Search & Filters ----------
    fun setSearchTab(tab: SearchTab) {
        _state.update { it.copy(searchTab = tab) }
    }

    fun setOpen24Only(v: Boolean) {
        _state.update { s ->
            val next = s.copy(open24Only = v)
            val sel = s.selectedRouteOption ?: return@update next
            next.copy(stations = filterStations(sel.corridorStations, s.options, v, s.activeOnly))
        }
    }

    fun setActiveOnly(v: Boolean) {
        _state.update { s ->
            val next = s.copy(activeOnly = v)
            val sel = s.selectedRouteOption ?: return@update next
            next.copy(stations = filterStations(sel.corridorStations, s.options, s.open24Only, v))
        }
    }

    fun setRouteOrder(order: String) {
        _state.update { it.copy(routeOrder = order) }
    }

    fun updateFilters(options: SearchOptions) {
        baseRepo.saveOptions(options, _state.value.navigationTarget)
        _state.update { s ->
            val sel = s.selectedRouteOption
            val filtered = if (sel != null) {
                filterStations(sel.corridorStations, options, s.open24Only, s.activeOnly)
            } else {
                s.stations
            }
            s.copy(
                options = options,
                corridorKm = options.radiusKm().coerceIn(0.3, 100.0),
                stations = filtered,
                statusText = if (sel != null) "${s.routeOptions.size} rrugë · ${filtered.size} karikues" else s.statusText,
            )
        }
    }

    private fun filterStations(
        list: List<Station>,
        options: SearchOptions,
        open24Only: Boolean,
        activeOnly: Boolean,
    ): List<Station> = list.filter { st ->
        if (!options.matches(st)) return@filter false
        if (open24Only && !st.hours().contains("24/7")) return@filter false
        if (activeOnly && !st.hours().contains("Live:", ignoreCase = true)) return@filter false
        true
    }

    fun runSearchFromDialog() {
        val s = _state.value
        when (s.searchTab) {
            SearchTab.NEAR -> {
                openPanel(MapPanel.NONE)
                loadNearby(s.userLocation ?: s.mapCenter, focusMap = true)
            }
            SearchTab.PLACE -> {
                val q = s.destinationText.trim()
                if (q.isEmpty()) {
                    _state.update { it.copy(snackMessage = "Shkruaj qytetin ose adresën.") }
                    return
                }
                viewModelScope.launch {
                    runCatching {
                        val p = s.destinationPoint ?: routeRepo.resolvePlace(q).point()
                        openPanel(MapPanel.NONE)
                        loadNearby(p, focusMap = true)
                        loadWeatherFor(null, p, null)
                    }.onFailure { e ->
                        _state.update { it.copy(snackMessage = e.message ?: "Vendi nuk u gjet.") }
                    }
                }
            }
            SearchTab.ROUTE -> planJourney()
        }
    }

    fun updateOriginText(text: String) {
        _state.update { it.copy(originText = text, originPoint = null, excludedStopIds = emptySet()) }
        originSearchJob?.cancel()
        if (text.isBlank()) { _state.update { it.copy(originSuggestions = emptyList()) }; return }
        originSearchJob = viewModelScope.launch {
            delay(200)
            _state.update { it.copy(originSuggestions = routeRepo.searchPlaces(text)) }
        }
    }

    fun pickOrigin(place: Repository.Place) {
        originSearchJob?.cancel()
        _state.update { it.copy(originText = place.label(), originPoint = place.point(), originSuggestions = emptyList(), excludedStopIds = emptySet()) }
    }

    fun updateDestinationText(text: String) {
        _state.update { it.copy(destinationText = text, destinationPoint = null, excludedStopIds = emptySet()) }
        destSearchJob?.cancel()
        if (text.isBlank()) { _state.update { it.copy(destSuggestions = emptyList()) }; return }
        destSearchJob = viewModelScope.launch {
            delay(200)
            _state.update { it.copy(destSuggestions = routeRepo.searchPlaces(text)) }
        }
    }

    fun pickDestination(place: Repository.Place) {
        destSearchJob?.cancel()
        _state.update { it.copy(destinationText = place.label(), destinationPoint = place.point(), destSuggestions = emptyList(), excludedStopIds = emptySet()) }
    }

    fun swapEndpoints() {
        _state.update {
            it.copy(
                originText = it.destinationText, originPoint = it.destinationPoint,
                destinationText = it.originText, destinationPoint = it.originPoint,
                originSuggestions = emptyList(), destSuggestions = emptyList(),
            )
        }
    }

    // ---------- Route Alternatives & EV Planning ----------
    fun setPlanMode(mode: PlanMode) {
        _state.update { it.copy(planMode = mode) }
        if (_state.value.destinationText.isNotBlank() && _state.value.routeOptions.isNotEmpty()) planJourney()
    }

    fun selectRouteOption(index: Int) {
        val opt = _state.value.routeOptions.getOrNull(index) ?: return
        store.saveActiveJourney(opt.journey)
        _state.update { s ->
            val filtered = filterStations(opt.corridorStations, s.options, s.open24Only, s.activeOnly)
            s.copy(
                selectedRouteIndex = index,
                activeJourney = opt.journey,
                stations = filtered,
                weather = opt.weather,
                terrainCursorIndex = 0,
                statusText = "${s.routeOptions.size} rrugë · ${filtered.size} karikues",
            )
        }
    }

    fun clearActiveRoute() {
        store.saveActiveJourney(null)
        _state.update {
            it.copy(
                routeOptions = emptyList(),
                selectedRouteIndex = 0,
                activeJourney = null,
                excludedStopIds = emptySet(),
                routeSheetMinimized = false,
                statusText = "${it.stations.size} karikues",
            )
        }
        loadWeatherFor(null, _state.value.mapCenter, null)
    }

    fun excludeStopAndReplan(stationId: String) {
        _state.update { it.copy(excludedStopIds = it.excludedStopIds + stationId) }
        planJourney()
    }

    fun planJourney() {
        val current = _state.value
        val destQuery = current.destinationText.trim()
        if (destQuery.isEmpty()) {
            _state.update { it.copy(snackMessage = "Shkruaj destinacionin.") }
            return
        }
        activeTaskJob?.cancel()
        activeTaskJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    openPanel = MapPanel.NONE,
                    statusText = "Duke llogaritur rrugët, lartësinë dhe motin…",
                    statusIsError = false,
                    originSuggestions = emptyList(),
                    destSuggestions = emptyList(),
                )
            }
            try {
                val originPlace = current.originPoint?.let { Repository.Place(current.originText.ifBlank { "Nisja ime" }, it) }
                    ?: if (current.originText.isNotBlank()) routeRepo.resolvePlace(current.originText)
                    else Repository.Place("Vendndodhja ime", current.userLocation ?: current.mapCenter)
                val destPlace = current.destinationPoint?.let { Repository.Place(destQuery, it) }
                    ?: routeRepo.resolvePlace(destQuery)

                val alt = routeRepo.planRouteAlternatives(
                    originLabel = originPlace.label(),
                    destinationLabel = destPlace.label(),
                    origin = originPlace.point(),
                    destination = destPlace.point(),
                    profile = current.vehicle,
                    corridorKm = current.corridorKm.coerceIn(0.3, 40.0),
                    mode = current.planMode,
                    excludedStationIds = current.excludedStopIds,
                )
                val first = alt.options.first()
                store.saveActiveJourney(first.journey)
                store.recordHistory(
                    TripHistoryEntry(
                        originLabel = originPlace.label(),
                        destinationLabel = destPlace.label(),
                        mode = current.planMode,
                        summary = first.journey.compactSummary(),
                        timestampMs = System.currentTimeMillis(),
                    )
                )
                _state.update { s ->
                    val filtered = filterStations(first.corridorStations, s.options, s.open24Only, s.activeOnly)
                    s.copy(
                        loading = false,
                        originText = originPlace.label(),
                        originPoint = originPlace.point(),
                        destinationText = destPlace.label(),
                        destinationPoint = destPlace.point(),
                        routeOptions = alt.options,
                        selectedRouteIndex = 0,
                        activeJourney = first.journey,
                        stations = filtered,
                        stationNote = alt.note,
                        weather = first.weather,
                        terrainCursorIndex = 0,
                        routeSheetMinimized = false,
                        history = store.history(),
                        statusText = "${alt.options.size} rrugë · ${filtered.size} karikues",
                        statusIsError = false,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        statusText = e.message ?: "Itinerari nuk u llogarit.",
                        statusIsError = true,
                        snackMessage = e.message ?: "Itinerari nuk u llogarit.",
                    )
                }
            }
        }
    }

    fun rerouteFrom(position: Geo.Point) {
        val dest = _state.value.selectedRouteOption?.journey?.destination ?: return
        viewModelScope.launch {
            runCatching {
                val nav = routeRepo.fetchDirectNavRoute(position, dest)
                _state.update { s ->
                    val opts = s.routeOptions.toMutableList()
                    val sel = opts.getOrNull(s.selectedRouteIndex) ?: return@update s
                    opts[s.selectedRouteIndex] = sel.copy(navRoute = nav)
                    s.copy(routeOptions = opts, snackMessage = "Itinerari u rillogarit.")
                }
            }
        }
    }

    // ---------- Nearby Chargers ----------
    fun loadNearby(center: Geo.Point, focusMap: Boolean = true) {
        activeTaskJob?.cancel()
        val opts = _state.value.options
        activeTaskJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    statusText = "Duke kërkuar karikuesit…",
                    statusIsError = false,
                    mapCenter = center,
                    mapFocusTick = if (focusMap) it.mapFocusTick + 1 else it.mapFocusTick,
                )
            }
            try {
                val res = routeRepo.searchNearby(center, opts)
                val list = res.stations().filter { st ->
                    if (_state.value.open24Only && !st.hours().contains("24/7")) return@filter false
                    if (_state.value.activeOnly && !st.hours().contains("Live:", ignoreCase = true)) return@filter false
                    true
                }
                _state.update {
                    it.copy(
                        loading = false,
                        stations = list,
                        stationNote = res.note(),
                        statusText = "${list.size} karikues · ${opts.radiusKm()} km",
                        statusIsError = false,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        statusText = e.message ?: "Nuk u ngarkuan stacionet.",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    // ---------- Weather & RainViewer Radar ----------
    fun loadWeatherFor(line: List<Geo.Point>?, center: Geo.Point, durationMin: Double?, arrivalMode: Boolean = _state.value.weatherArrivalMode) {
        weatherJob?.cancel()
        weatherJob = viewModelScope.launch {
            _state.update { it.copy(weatherLoading = true) }
            val w = WeatherService.loadRouteWeather(line, center, durationMin, arrivalMode)
            _state.update { it.copy(weather = w, weatherLoading = false) }
        }
    }

    fun refreshWeather() {
        val opt = _state.value.selectedRouteOption
        loadWeatherFor(opt?.navRoute?.line, _state.value.mapCenter, opt?.navRoute?.durationSeconds?.div(60.0))
        if (_state.value.radarEnabled) enableRadar(force = true)
    }

    fun setWeatherArrivalMode(arrival: Boolean) {
        _state.update { it.copy(weatherArrivalMode = arrival) }
        val opt = _state.value.selectedRouteOption
        loadWeatherFor(opt?.navRoute?.line, _state.value.mapCenter, opt?.navRoute?.durationSeconds?.div(60.0), arrival)
    }

    fun setShowWeatherPins(show: Boolean) {
        _state.update { it.copy(showWeatherPins = show) }
    }

    fun pickWeatherPoint(index: Int) {
        val p = _state.value.weather?.points?.getOrNull(index) ?: return
        _state.update {
            it.copy(
                openPanel = MapPanel.WEATHER,
                selectedWeatherIndex = index,
                mapCenter = p.point,
                mapFocusTick = it.mapFocusTick + 1,
            )
        }
    }

    fun toggleRadar(enabled: Boolean) {
        if (!enabled) {
            stopRadarPlay()
            _state.update { it.copy(radarEnabled = false, radarStatus = "Radari është i çaktivizuar.") }
            return
        }
        enableRadar(force = false)
    }

    private fun enableRadar(force: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(radarEnabled = true, radarStatus = "Duke marrë pamjet e radarit…") }
            val data = if (!force && _state.value.radarData != null) _state.value.radarData else WeatherService.fetchRainViewerRadar()
            if (data == null) {
                _state.update { it.copy(radarEnabled = false, radarStatus = "Radari nuk u ngarkua. Kontrollo internetin.") }
            } else {
                _state.update {
                    it.copy(
                        radarData = data,
                        radarFrameIndex = data.frames.lastIndex,
                        radarStatus = if (data.stale) "Pamje të fundit (të vjetra)" else "Pamje të fundit RainViewer",
                    )
                }
            }
        }
    }

    fun setRadarFrame(index: Int) {
        val max = _state.value.radarData?.frames?.lastIndex ?: 0
        _state.update { it.copy(radarFrameIndex = index.coerceIn(0, max)) }
    }

    fun setRadarOpacity(opacity: Float) {
        _state.update { it.copy(radarOpacity = opacity.coerceIn(0.2f, 0.9f)) }
    }

    fun toggleRadarPlay() {
        if (_state.value.radarPlaying) { stopRadarPlay(); return }
        val count = _state.value.radarData?.frames?.size ?: 0
        if (count < 2) return
        _state.update { it.copy(radarPlaying = true) }
        radarPlayJob = viewModelScope.launch {
            while (true) {
                delay(750)
                _state.update { s -> s.copy(radarFrameIndex = (s.radarFrameIndex + 1) % count) }
            }
        }
    }

    private fun stopRadarPlay() {
        radarPlayJob?.cancel()
        radarPlayJob = null
        _state.update { it.copy(radarPlaying = false) }
    }

    // ---------- Elevation Scrubber ----------
    fun setElevationOverlay(enabled: Boolean) {
        store.saveElevationOverlayEnabled(enabled)
        _state.update { it.copy(elevationOverlay = enabled) }
    }

    fun setTerrainCursorIndex(index: Int) {
        _state.update { it.copy(terrainCursorIndex = index) }
    }

    // ---------- Station Detail + Real OSRM Drive Time ----------
    fun openStation(station: Station?) {
        if (station == null) {
            travelJob?.cancel()
            _state.update { it.copy(selectedStation = null, stationTravel = null, openPanel = if (it.openPanel == MapPanel.STATION) MapPanel.NONE else it.openPanel) }
            return
        }
        _state.update { it.copy(selectedStation = station, openPanel = MapPanel.STATION, stationTravel = null) }
        val origin = _state.value.userLocation ?: _state.value.mapCenter
        calculateStationTravel(station, origin, if (_state.value.userLocation != null) "Nga vendndodhja ime" else "Nga qendra e hartës")
    }

    fun calculateStationTravel(station: Station, origin: Geo.Point, label: String) {
        travelJob?.cancel()
        travelJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _state.update { it.copy(stationTravelLoading = true) }
            val info = runCatching {
                val url = "https://router.project-osrm.org/route/v1/driving/${origin.lon()},${origin.lat()};${station.point().lon()},${station.point().lat()}?overview=false"
                val raw = al.udhembare.auto.RegistryClient.http(url, AtomicLong())
                val r = JSONObject(raw).getJSONArray("routes").getJSONObject(0)
                StationTravelInfo(r.getDouble("distance") / 1000.0, r.getDouble("duration") / 60.0, label)
            }.getOrNull()
            _state.update { it.copy(stationTravel = info, stationTravelLoading = false) }
        }
    }

    // ---------- Settings, Vehicle, Sources, Favorites, History ----------
    fun setThemeMode(mode: ThemeMode) { store.saveThemeMode(mode); _state.update { it.copy(themeMode = mode) } }
    fun setVoiceGuidance(enabled: Boolean) { store.saveVoiceGuidanceEnabled(enabled); _state.update { it.copy(voiceGuidance = enabled) } }
    fun setNavigationTarget(target: NavigationTarget) { baseRepo.saveOptions(_state.value.options, target); _state.update { it.copy(navigationTarget = target) } }
    fun updateVehicle(profile: VehicleProfile) { val c = profile.validated(); store.saveVehicleProfile(c); _state.update { it.copy(vehicle = c) } }
    fun toggleChargerSource(id: ChargerSourceId, enabled: Boolean) {
        store.setSourceEnabled(id, enabled)
        _state.update { it.copy(enabledSources = store.enabledSources()) }
        loadNearby(_state.value.mapCenter, focusMap = false)
    }
    fun saveOcmApiKey(key: String) { store.saveOcmApiKey(key); _state.update { it.copy(ocmApiKey = key.trim(), snackMessage = "Çelësi Open Charge Map u ruajt.") } }

    fun toggleFavorite(station: Station) {
        val list = store.toggleFavorite(station)
        _state.update {
            it.copy(
                favorites = list,
                favoriteIds = list.map { s -> s.id() }.toSet(),
                snackMessage = if (list.any { s -> s.id() == station.id() }) "U ruajt te të preferuarat (dhe në Android Auto)." else "U hoq nga të preferuarat.",
            )
        }
    }

    fun requestCurrentLocation(focusAndSearch: Boolean = true) {
        cancelLocation.run()
        _state.update { it.copy(locating = true) }
        cancelLocation = DeviceLocation.request(
            getApplication(),
            { point ->
                store.saveLastCenter(point)
                _state.update {
                    it.copy(locating = false, userLocation = point, mapCenter = point, mapFocusTick = if (focusAndSearch) it.mapFocusTick + 1 else it.mapFocusTick)
                }
                if (focusAndSearch) {
                    loadNearby(point, focusMap = false)
                    if (_state.value.routeOptions.isEmpty()) loadWeatherFor(null, point, null)
                }
            },
            { err -> _state.update { it.copy(locating = false, snackMessage = err) } },
        )
    }

    fun useQuickRoute(origin: Repository.Place, dest: Repository.Place) {
        _state.update { it.copy(originText = origin.label(), originPoint = origin.point(), destinationText = dest.label(), destinationPoint = dest.point(), searchTab = SearchTab.ROUTE) }
        planJourney()
    }

    fun loadHistoryEntry(entry: TripHistoryEntry) {
        _state.update { it.copy(originText = entry.originLabel, originPoint = null, destinationText = entry.destinationLabel, destinationPoint = null, planMode = entry.mode, searchTab = SearchTab.ROUTE) }
        planJourney()
    }

    fun clearHistory() { store.clearHistory(); _state.update { it.copy(history = emptyList(), snackMessage = "Historiku u pastrua.") } }

    override fun onCleared() {
        cancelLocation.run(); stopRadarPlay(); activeTaskJob?.cancel(); weatherJob?.cancel(); travelJob?.cancel()
        super.onCleared()
    }
}
