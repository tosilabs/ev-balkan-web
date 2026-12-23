package al.udhembare.auto.ui

import al.udhembare.auto.DeviceLocation
import al.udhembare.auto.Geo
import al.udhembare.auto.NavigationTarget
import al.udhembare.auto.RegistryClient
import al.udhembare.auto.Repository
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import al.udhembare.auto.ev.AppStore
import al.udhembare.auto.ev.ChargerSourceId
import al.udhembare.auto.ev.EvRouteRepository
import al.udhembare.auto.ev.ObdBluetoothManager
import al.udhembare.auto.ev.ObdProfile
import al.udhembare.auto.ev.PairedObdDevice
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.RadarData
import al.udhembare.auto.ev.RouteOption
import al.udhembare.auto.ev.RouteWeatherSummary
import al.udhembare.auto.ev.TelemetrySnapshot
import al.udhembare.auto.ev.TelemetrySource
import al.udhembare.auto.ev.ThemeMode
import al.udhembare.auto.ev.TripHistoryEntry
import al.udhembare.auto.ev.VehicleProfile
import al.udhembare.auto.ev.WeatherService
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/** Minimalist bottom-sheet set for the one-handed Udhëmbarë UI. */
enum class MapPanel {
    NONE,
    SETTINGS,
    WEATHER,
    TERRAIN,
    STATION,
    RESULTS,
}

enum class SearchTab { ROUTE, NEAR, PLACE }

data class StationTravelInfo(
    val distanceKm: Double,
    val durationMin: Double,
    val originLabel: String,
)

data class MainUiState(
    val openPanel: MapPanel = MapPanel.NONE,
    val navActive: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val mapCenter: Geo.Point = AppStore.DEFAULT_SKOPJE,
    val userLocation: Geo.Point? = null,
    val mapFocusTick: Int = 0,
    val fitTick: Int = 0,
    val zoomDeltaTick: Pair<Int, Int> = 0 to 0,
    val pickTarget: String? = null, // "origin" | "destination" | "place"
    // Primary 3 modes (Route FIRST by default!)
    val searchTab: SearchTab = SearchTab.ROUTE,
    // Persistent preferences (edited ONLY inside Settings!)
    val options: SearchOptions = SearchOptions.defaults(),
    val open24Only: Boolean = false,
    val activeOnly: Boolean = false,
    val navigationTarget: NavigationTarget = NavigationTarget.WAZE,
    val vehicle: VehicleProfile = VehicleProfile.PRESETS.first(),
    val elevationOverlay: Boolean = true,
    val voiceGuidance: Boolean = true,
    val enabledSources: Set<ChargerSourceId> = setOf(ChargerSourceId.REGISTRY, ChargerSourceId.OVERPASS, ChargerSourceId.FINES_LIVE),
    val ocmApiKey: String = "",
    // Live Vehicle Telemetry (Audi e-tron-style adaptive planner + OBD-II BT)
    val obdProfile: ObdProfile = ObdProfile.AUDI_VW_MEB,
    val obdDeviceAddress: String = "",
    val pairedObdDevices: List<PairedObdDevice> = emptyList(),
    val obdConnecting: Boolean = false,
    val carHardwareReport: al.udhembare.auto.CarHardwareReport? = null,
    val telemetry: TelemetrySnapshot = TelemetrySnapshot(
        socPercent = 80.0,
        liveConsumptionKwhPer100Km = 22.8,
        source = TelemetrySource.ESTIMATED,
        statusText = "Pa lidhje OBD-II",
    ),
    // Route inputs
    val originText: String = "",
    val originPoint: Geo.Point? = null,
    val destinationText: String = "",
    val destinationPoint: Geo.Point? = null,
    val originSuggestions: List<Repository.Place> = emptyList(),
    val destSuggestions: List<Repository.Place> = emptyList(),
    val planMode: PlanMode = PlanMode.TIME,
    // Route results flow: alternatives -> pick (hides others!) -> commit ("Gjej karikuesit")
    val routeOptions: List<RouteOption> = emptyList(),
    val selectedRouteIndex: Int = 0,
    val routePicked: Boolean = false,
    val routeCommitted: Boolean = false,
    val activeJourney: PlannedJourney? = null,
    val excludedStopIds: Set<String> = emptySet(),
    // Displayed chargers matching persistent Settings filters
    val stations: List<Station> = emptyList(),
    val stationNote: String = "",
    // Weather, road alerts & RainViewer radar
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
    val radarStatus: String = "Aktivizo për pamjet e radarit RainViewer.",
    // Elevation cursor
    val terrainCursorIndex: Int = 0,
    // Selected station card
    val selectedStation: Station? = null,
    val stationTravel: StationTravelInfo? = null,
    val stationTravelLoading: Boolean = false,
    // Favorites & history
    val favorites: List<Station> = emptyList(),
    val favoriteIds: Set<String> = emptySet(),
    val history: List<TripHistoryEntry> = emptyList(),
    // Status
    val loading: Boolean = false,
    val locating: Boolean = false,
    val statusText: String = "",
    val statusIsError: Boolean = false,
    val snackMessage: String? = null,
) {
    val selectedRouteOption: RouteOption? get() = routeOptions.getOrNull(selectedRouteIndex)
    val hideUnselectedRoutes: Boolean get() = routePicked || routeCommitted
    val currentRadarTileUrl: String?
        get() = if (radarEnabled) radarData?.tileUrl(radarFrameIndex) else null
    val terrainCursorPoint: Geo.Point?
        get() = if (openPanel == MapPanel.TERRAIN) {
            selectedRouteOption?.terrain?.points?.getOrNull(terrainCursorIndex)?.point
        } else null

    fun filteredCountFor(opt: RouteOption): Int = opt.corridorStations.count { st ->
        if (!options.matches(st)) return@count false
        if (open24Only && !st.hours().contains("24/7")) return@count false
        if (activeOnly && !st.hours().contains("Live:", ignoreCase = true)) return@count false
        true
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = AppStore(app)
    private val baseRepo = Repository(app)
    private val routeRepo = EvRouteRepository(app)
    private val obd = ObdBluetoothManager(app)

    private var cancelLocation: Runnable = Runnable {}
    private var originSearchJob: Job? = null
    private var destSearchJob: Job? = null
    private var activeTaskJob: Job? = null
    private var weatherJob: Job? = null
    private var radarPlayJob: Job? = null
    private var travelJob: Job? = null
    private var obdJob: Job? = null

    private val initialVehicle = store.vehicleProfile()

    private val _state = MutableStateFlow(
        MainUiState(
            themeMode = store.themeMode(),
            mapCenter = store.lastCenter(),
            options = baseRepo.options(),
            open24Only = store.open24Only(),
            activeOnly = store.activeOnly(),
            navigationTarget = baseRepo.navigation(),
            vehicle = initialVehicle,
            obdProfile = store.obdProfile(),
            obdDeviceAddress = store.obdDeviceAddress(),
            telemetry = TelemetrySnapshot(
                socPercent = initialVehicle.socPercent,
                liveConsumptionKwhPer100Km = initialVehicle.consumptionKwhPer100Km,
                source = TelemetrySource.ESTIMATED,
                statusText = "Pa lidhje OBD-II",
            ),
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
        // Load local weather quietly without cluttering map startup; chargers load on search or mode switch
        loadWeatherFor(null, store.lastCenter(), null)
    }

    // ---------- Panels & Modes ----------
    fun openPanel(panel: MapPanel) {
        if (panel != MapPanel.WEATHER) stopRadarPlay()
        if (panel == MapPanel.SETTINGS) refreshPairedObdDevices()
        _state.update {
            it.copy(
                openPanel = panel,
                originSuggestions = emptyList(),
                destSuggestions = emptyList(),
                carHardwareReport = if (panel == MapPanel.SETTINGS) store.carHardwareReport() else it.carHardwareReport,
            )
        }
    }

    fun closePanels() {
        stopRadarPlay()
        _state.update { it.copy(openPanel = MapPanel.NONE, selectedStation = null) }
    }

    fun setSearchTab(tab: SearchTab) {
        _state.update {
            it.copy(
                searchTab = tab,
                openPanel = MapPanel.NONE,
                originSuggestions = emptyList(),
                destSuggestions = emptyList(),
            )
        }
        if (tab == SearchTab.NEAR) {
            requestCurrentLocation(focusAndSearch = true)
        }
    }

    fun startInAppNavigation() {
        val opt = _state.value.selectedRouteOption
        if (opt == null) {
            _state.update { it.copy(snackMessage = "Zgjidh një rrugë fillimisht.") }
            return
        }
        store.saveActiveJourney(opt.journey)
        _state.update { it.copy(navActive = true, routePicked = true, routeCommitted = true, openPanel = MapPanel.NONE) }
    }

    fun stopInAppNavigation() {
        _state.update { it.copy(navActive = false) }
    }

    fun clearSnack() { _state.update { it.copy(snackMessage = null) } }
    fun fitFullView() { _state.update { it.copy(fitTick = it.fitTick + 1) } }
    fun zoomBy(delta: Int) { _state.update { it.copy(zoomDeltaTick = (it.zoomDeltaTick.first + 1) to delta) } }

    fun startPickOnMap(target: String) {
        _state.update { it.copy(pickTarget = target, openPanel = MapPanel.NONE) }
    }

    fun cancelPickOnMap() { _state.update { it.copy(pickTarget = null) } }

    fun onMapPicked(point: Geo.Point) {
        val target = _state.value.pickTarget ?: return
        val label = String.format(java.util.Locale.ROOT, "%.5f, %.5f", point.lat(), point.lon())
        _state.update { it.copy(pickTarget = null) }
        when (target) {
            "origin" -> _state.update { it.copy(originText = label, originPoint = point, searchTab = SearchTab.ROUTE) }
            "destination" -> _state.update { it.copy(destinationText = label, destinationPoint = point, searchTab = SearchTab.ROUTE) }
            else -> {
                _state.update { it.copy(destinationText = label, destinationPoint = point, searchTab = SearchTab.PLACE) }
                loadNearby(point, focusMap = true)
            }
        }
    }

    // ---------- Persistent Filters (Settings ONLY!) ----------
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
                stations = filtered,
                statusText = if (sel != null) "${filtered.size} karikues në rrugë" else s.statusText,
            )
        }
        if (_state.value.selectedRouteOption == null && _state.value.searchTab != SearchTab.ROUTE) {
            loadNearby(_state.value.mapCenter, focusMap = false)
        }
    }

    fun setOpen24Only(v: Boolean) {
        store.saveOpen24Only(v)
        _state.update { s ->
            val sel = s.selectedRouteOption
            val filtered = if (sel != null) filterStations(sel.corridorStations, s.options, v, s.activeOnly) else s.stations
            s.copy(open24Only = v, stations = filtered)
        }
    }

    fun setActiveOnly(v: Boolean) {
        store.saveActiveOnly(v)
        _state.update { s ->
            val sel = s.selectedRouteOption
            val filtered = if (sel != null) filterStations(sel.corridorStations, s.options, s.open24Only, v) else s.stations
            s.copy(activeOnly = v, stations = filtered)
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

    // ---------- Vehicle Telemetry & OBD-II Bluetooth ----------
    fun refreshPairedObdDevices() {
        _state.update { it.copy(pairedObdDevices = obd.pairedDevices()) }
    }

    fun setObdProfile(profile: ObdProfile) {
        store.saveObdProfile(profile)
        _state.update { it.copy(obdProfile = profile) }
    }

    fun connectObd(address: String) {
        store.saveObdDeviceAddress(address)
        obdJob?.cancel()
        _state.update {
            it.copy(
                obdDeviceAddress = address,
                obdConnecting = true,
                telemetry = it.telemetry.copy(statusText = "Duke u lidhur me OBD-II…"),
            )
        }
        obdJob = viewModelScope.launch {
            obd.connectAndPoll(
                address = address,
                profile = _state.value.obdProfile,
                fallbackSoc = _state.value.telemetry.socPercent,
                fallbackCons = _state.value.telemetry.liveConsumptionKwhPer100Km,
            ) { snap ->
                val v = _state.value.vehicle.copy(
                    socPercent = snap.socPercent,
                    consumptionKwhPer100Km = snap.liveConsumptionKwhPer100Km,
                ).validated()
                store.saveVehicleProfile(v)
                _state.update { it.copy(obdConnecting = false, vehicle = v, telemetry = snap) }
            }
        }
    }

    fun disconnectObd() {
        obdJob?.cancel()
        obd.disconnect()
        _state.update {
            it.copy(
                obdConnecting = false,
                telemetry = it.telemetry.copy(
                    source = TelemetrySource.ESTIMATED,
                    connectedDeviceName = null,
                    statusText = "OBD-II u shkëput",
                ),
            )
        }
    }

    fun updateLiveSoc(soc: Double) {
        val clamped = soc.coerceIn(0.0, 100.0)
        val v = _state.value.vehicle.copy(socPercent = clamped).validated()
        store.saveVehicleProfile(v)
        _state.update {
            it.copy(
                vehicle = v,
                telemetry = it.telemetry.copy(
                    socPercent = clamped,
                    source = if (it.telemetry.source == TelemetrySource.OBD_BT) TelemetrySource.OBD_BT else TelemetrySource.MANUAL,
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun updateLiveConsumption(cons: Double) {
        val clamped = cons.coerceIn(6.0, 60.0)
        val v = _state.value.vehicle.copy(consumptionKwhPer100Km = clamped).validated()
        store.saveVehicleProfile(v)
        _state.update {
            it.copy(
                vehicle = v,
                telemetry = it.telemetry.copy(
                    liveConsumptionKwhPer100Km = clamped,
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    // ---------- Place / Route Text Autocomplete ----------
    fun updateOriginText(text: String) {
        _state.update { it.copy(originText = text, originPoint = null, excludedStopIds = emptySet()) }
        originSearchJob?.cancel()
        if (text.isBlank()) { _state.update { it.copy(originSuggestions = emptyList()) }; return }
        originSearchJob = viewModelScope.launch {
            delay(180)
            _state.update { it.copy(originSuggestions = routeRepo.searchPlaces(text)) }
        }
    }

    fun pickOrigin(place: Repository.Place) {
        originSearchJob?.cancel()
        _state.update { it.copy(originText = place.label(), originPoint = place.point(), originSuggestions = emptyList()) }
    }

    fun updateDestinationText(text: String) {
        _state.update { it.copy(destinationText = text, destinationPoint = null, excludedStopIds = emptySet()) }
        destSearchJob?.cancel()
        if (text.isBlank()) { _state.update { it.copy(destSuggestions = emptyList()) }; return }
        destSearchJob = viewModelScope.launch {
            delay(180)
            _state.update { it.copy(destSuggestions = routeRepo.searchPlaces(text)) }
        }
    }

    fun pickDestination(place: Repository.Place) {
        destSearchJob?.cancel()
        _state.update { it.copy(destinationText = place.label(), destinationPoint = place.point(), destSuggestions = emptyList()) }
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

    // ---------- Route Flow: Alternatives -> Pick (Hide Others) -> Commit ("Gjej karikuesit") ----------
    fun setPlanMode(mode: PlanMode) {
        _state.update { it.copy(planMode = mode) }
        if (_state.value.destinationText.isNotBlank() && _state.value.routeOptions.isNotEmpty()) planJourney()
    }

    /** User picks one alternative route -> hides all unselected routes immediately! */
    fun pickRouteOption(index: Int) {
        val opt = _state.value.routeOptions.getOrNull(index) ?: return
        store.saveActiveJourney(opt.journey)
        _state.update { s ->
            val filtered = filterStations(opt.corridorStations, s.options, s.open24Only, s.activeOnly)
            s.copy(
                selectedRouteIndex = index,
                routePicked = true,
                activeJourney = opt.journey,
                stations = filtered,
                weather = opt.weather,
                terrainCursorIndex = 0,
                statusText = "${opt.label} · ${filtered.size} karikues",
            )
        }
    }

    /** User clicks "Gjej karikuesit" -> shows completed map with elevation-colored route + all filtered chargers! */
    fun commitSelectedRoute() {
        val opt = _state.value.selectedRouteOption ?: return
        _state.update { s ->
            val filtered = filterStations(opt.corridorStations, s.options, s.open24Only, s.activeOnly)
            s.copy(
                routePicked = true,
                routeCommitted = true,
                stations = filtered,
                weather = opt.weather,
                fitTick = s.fitTick + 1,
                statusText = "${filtered.size} karikues në rrugë",
            )
        }
    }

    fun reopenRouteSelection() {
        _state.update { it.copy(routeCommitted = false, routePicked = false, fitTick = it.fitTick + 1) }
    }

    fun clearActiveRoute() {
        store.saveActiveJourney(null)
        _state.update {
            it.copy(
                routeOptions = emptyList(),
                selectedRouteIndex = 0,
                routePicked = false,
                routeCommitted = false,
                activeJourney = null,
                excludedStopIds = emptySet(),
                stations = emptyList(),
                statusText = "",
            )
        }
        loadWeatherFor(null, _state.value.mapCenter, null)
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
                    routePicked = false,
                    routeCommitted = false,
                    statusText = "Duke gjetur alternativat…",
                    statusIsError = false,
                    originSuggestions = emptyList(),
                    destSuggestions = emptyList(),
                )
            }
            try {
                val originPlace = current.originPoint?.let { Repository.Place(current.originText.ifBlank { "Nisja ime" }, it) }
                    ?: if (current.originText.isNotBlank()) routeRepo.resolvePlace(current.originText)
                    else Repository.Place("Pozicioni im", current.userLocation ?: current.mapCenter)
                val destPlace = current.destinationPoint?.let { Repository.Place(destQuery, it) }
                    ?: routeRepo.resolvePlace(destQuery)

                val alt = routeRepo.planRouteAlternatives(
                    originLabel = originPlace.label(),
                    destinationLabel = destPlace.label(),
                    origin = originPlace.point(),
                    destination = destPlace.point(),
                    profile = current.vehicle.copy(
                        socPercent = current.telemetry.socPercent,
                        consumptionKwhPer100Km = current.telemetry.liveConsumptionKwhPer100Km,
                    ),
                    corridorKm = current.options.radiusKm().coerceIn(0.5, 40.0),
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
                        routePicked = false,
                        routeCommitted = false,
                        activeJourney = first.journey,
                        stations = filtered,
                        stationNote = alt.note,
                        weather = first.weather,
                        terrainCursorIndex = 0,
                        history = store.history(),
                        statusText = "${alt.options.size} alternativa · zgjidh njërën",
                        statusIsError = false,
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        statusText = e.message ?: "Rruga nuk u llogarit.",
                        statusIsError = true,
                        snackMessage = e.message ?: "Rruga nuk u llogarit.",
                    )
                }
            }
        }
    }

    fun searchPlaceChargers() {
        val q = _state.value.destinationText.trim()
        if (q.isEmpty()) {
            _state.update { it.copy(snackMessage = "Shkruaj qytetin ose adresën.") }
            return
        }
        viewModelScope.launch {
            runCatching {
                val p = _state.value.destinationPoint ?: routeRepo.resolvePlace(q).point()
                _state.update { it.copy(destSuggestions = emptyList(), routeOptions = emptyList(), routePicked = false, routeCommitted = false, activeJourney = null) }
                loadNearby(p, focusMap = true)
                loadWeatherFor(null, p, null)
            }.onFailure { e ->
                _state.update { it.copy(snackMessage = e.message ?: "Vendi nuk u gjet.") }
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
                    s.copy(routeOptions = opts, snackMessage = "Rruga u rillogarit.")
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
                val list = filterStations(res.stations(), opts, _state.value.open24Only, _state.value.activeOnly)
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

    // ---------- Weather, Alerts & RainViewer Radar ----------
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

    fun pickWeatherPoint(index: Int) {
        val p = _state.value.weather?.points?.getOrNull(index) ?: return
        _state.update { it.copy(openPanel = MapPanel.WEATHER, selectedWeatherIndex = index, mapCenter = p.point, mapFocusTick = it.mapFocusTick + 1) }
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
            _state.update { it.copy(radarEnabled = true, radarStatus = "Duke marrë radar RainViewer…") }
            val data = if (!force && _state.value.radarData != null) _state.value.radarData else WeatherService.fetchRainViewerRadar()
            if (data == null) {
                _state.update { it.copy(radarEnabled = false, radarStatus = "Radari nuk u ngarkua.") }
            } else {
                _state.update {
                    it.copy(
                        radarData = data,
                        radarFrameIndex = data.frames.lastIndex,
                        radarStatus = if (data.stale) "Pamje të vjetra" else "RainViewer live",
                    )
                }
            }
        }
    }

    fun setRadarFrame(index: Int) {
        val max = _state.value.radarData?.frames?.lastIndex ?: 0
        _state.update { it.copy(radarFrameIndex = index.coerceIn(0, max)) }
    }

    fun toggleRadarPlay() {
        if (_state.value.radarPlaying) { stopRadarPlay(); return }
        val count = _state.value.radarData?.frames?.size ?: 0
        if (count < 2) return
        _state.update { it.copy(radarPlaying = true) }
        radarPlayJob = viewModelScope.launch {
            while (true) { delay(750); _state.update { s -> s.copy(radarFrameIndex = (s.radarFrameIndex + 1) % count) } }
        }
    }

    private fun stopRadarPlay() {
        radarPlayJob?.cancel(); radarPlayJob = null
        _state.update { it.copy(radarPlaying = false) }
    }

    // ---------- Elevation ----------
    fun setElevationOverlay(enabled: Boolean) {
        store.saveElevationOverlayEnabled(enabled)
        _state.update { it.copy(elevationOverlay = enabled) }
    }

    fun setTerrainCursorIndex(index: Int) { _state.update { it.copy(terrainCursorIndex = index) } }

    // ---------- Station Detail + Direct OSRM Drive Time ----------
    fun openStation(station: Station?) {
        if (station == null) {
            travelJob?.cancel()
            _state.update { it.copy(selectedStation = null, stationTravel = null, openPanel = if (it.openPanel == MapPanel.STATION) MapPanel.NONE else it.openPanel) }
            return
        }
        _state.update { it.copy(selectedStation = station, openPanel = MapPanel.STATION, stationTravel = null) }
        val origin = _state.value.userLocation ?: _state.value.mapCenter
        calculateStationTravel(station, origin, if (_state.value.userLocation != null) "Nga vendndodhja ime" else "Nga harta")
    }

    fun calculateStationTravel(station: Station, origin: Geo.Point, label: String) {
        travelJob?.cancel()
        travelJob = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(stationTravelLoading = true) }
            val info = runCatching {
                val url = "https://router.project-osrm.org/route/v1/driving/${origin.lon()},${origin.lat()};${station.point().lon()},${station.point().lat()}?overview=false"
                val raw = RegistryClient.http(url, AtomicLong())
                val r = JSONObject(raw).getJSONArray("routes").getJSONObject(0)
                StationTravelInfo(r.getDouble("distance") / 1000.0, r.getDouble("duration") / 60.0, label)
            }.getOrNull()
            _state.update { it.copy(stationTravel = info, stationTravelLoading = false) }
        }
    }

    fun navigateDirectlyToStation(station: Station) {
        val origin = _state.value.userLocation ?: _state.value.mapCenter
        viewModelScope.launch {
            _state.update { it.copy(loading = true, openPanel = MapPanel.NONE, statusText = "Duke hapur rrugën drejt ${station.name()}…") }
            runCatching {
                val nav = routeRepo.fetchDirectNavRoute(origin, station.point())
                val j = PlannedJourney(
                    originLabel = "Pozicioni im",
                    destinationLabel = station.name(),
                    origin = origin,
                    destination = station.point(),
                    startSoc = _state.value.telemetry.socPercent,
                    arrivalSoc = (_state.value.telemetry.socPercent - nav.totalKm * _state.value.telemetry.liveConsumptionKwhPer100Km / _state.value.vehicle.usableKwh).coerceAtLeast(0.0),
                    totalMinutes = nav.durationSeconds / 60.0,
                    totalChargeMinutes = 0.0,
                    totalDistanceKm = nav.totalKm,
                    totalEnergyUsedKwh = nav.totalKm * _state.value.telemetry.liveConsumptionKwhPer100Km / 100.0,
                    totalGridEnergyKwh = 0.0,
                    totalCost = null,
                    stops = emptyList(),
                    legs = emptyList(),
                    mode = PlanMode.TIME,
                    vehicleName = _state.value.vehicle.name,
                    analyzedCandidates = 1,
                    line = nav.line,
                    matrixEstimated = false,
                )
                val opt = RouteOption("direct-${station.id()}", station.name(), nav.summary, nav, j, null, null, listOf(station), "Navigim direkt", false)
                _state.update {
                    it.copy(
                        loading = false,
                        routeOptions = listOf(opt),
                        selectedRouteIndex = 0,
                        routePicked = true,
                        routeCommitted = true,
                        activeJourney = j,
                        stations = listOf(station),
                        navActive = true,
                        selectedStation = null,
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(loading = false, snackMessage = e.message ?: "Rruga nuk u llogarit.") }
            }
        }
    }

    /** Inserts an EV charger as a real stop along the active route (sorted by progressKm) and recalculates OSRM geometry! */
    fun addWaypointToRoute(station: Station) {
        val sel = _state.value.selectedRouteOption
        if (sel == null) {
            navigateDirectlyToStation(station)
            return
        }
        val existing = sel.journey.stops.map { it.station }
        if (existing.any { it.id() == station.id() }) {
            _state.update { it.copy(snackMessage = "${station.name()} është tashmë në rrugë.") }
            return
        }
        val updatedStops = (existing + station)
            .sortedBy { if (it.along()) it.progressKm() else Geo.distance(sel.journey.origin, it.point()) }
        rebuildRouteWithStops(sel, updatedStops, "${station.name()} u shtua në rrugë!")
    }

    /** Removes a stop/waypoint from the active route and recalculates the route. */
    fun removeWaypointFromRoute(stationId: String) {
        val sel = _state.value.selectedRouteOption ?: return
        val updatedStops = sel.journey.stops.map { it.station }.filterNot { it.id() == stationId }
        rebuildRouteWithStops(sel, updatedStops, "Ndalesa u hoq nga rruga.")
    }

    private fun rebuildRouteWithStops(sel: RouteOption, stopStations: List<Station>, toastMsg: String) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, openPanel = MapPanel.NONE, statusText = "Duke rillogaritur rrugën me ndalesa…") }
            runCatching {
                val origin = sel.journey.origin
                val dest = sel.journey.destination
                val nav = routeRepo.fetchRouteWithWaypoints(origin, stopStations.map { it.point() }, dest)
                val v = _state.value.vehicle
                val cons = _state.value.telemetry.liveConsumptionKwhPer100Km
                val startSoc = _state.value.telemetry.socPercent
                val totalKm = nav.totalKm
                val plannedStops = stopStations.map { st ->
                    val proj = Geo.project(st.point(), nav.line)
                    val kmAlong = proj.alongKm()
                    val usedToStop = kmAlong * cons / 100.0
                    val arrSoc = (startSoc - usedToStop / v.usableKwh * 100.0).coerceIn(5.0, 100.0)
                    val targetSoc = maxOf(arrSoc, 80.0)
                    val compat = al.udhembare.auto.ev.EnergyModel.compatiblePower(st, v)
                        ?: al.udhembare.auto.ev.CompatibleConnection(maxOf(st.power(), 22.0), st.connectors().contains("CCS2"), st.connectors().ifBlank { "EV" })
                    val chargeMin = ((targetSoc - arrSoc) / 100.0 * v.usableKwh / compat.powerKw.coerceAtLeast(7.0) * 60.0).coerceIn(5.0, 90.0)
                    al.udhembare.auto.ev.PlannedStop(st, arrSoc, targetSoc, chargeMin, 0.0, null, compat)
                }
                val totalChargeMin = plannedStops.sumOf { it.chargeMinutes }
                val usedKwh = totalKm * cons / 100.0
                val estArr = if (plannedStops.isEmpty()) {
                    (startSoc - usedKwh / v.usableKwh * 100.0).coerceIn(0.0, 100.0)
                } else {
                    val lastStop = plannedStops.last()
                    val remKm = (totalKm - Geo.project(lastStop.station.point(), nav.line).alongKm()).coerceAtLeast(0.0)
                    (lastStop.targetSoc - remKm * cons / v.usableKwh).coerceIn(0.0, 100.0)
                }
                val updatedJourney = sel.journey.copy(
                    arrivalSoc = estArr,
                    totalMinutes = nav.durationSeconds / 60.0 + totalChargeMin,
                    totalChargeMinutes = totalChargeMin,
                    totalDistanceKm = totalKm,
                    totalEnergyUsedKwh = usedKwh,
                    stops = plannedStops,
                    line = nav.line,
                )
                val updatedOpt = sel.copy(
                    navRoute = nav,
                    journey = updatedJourney,
                    roadSummary = nav.summary,
                )
                store.saveActiveJourney(updatedJourney)
                _state.update { s ->
                    val opts = s.routeOptions.toMutableList()
                    val idx = s.selectedRouteIndex.coerceIn(0, opts.lastIndex)
                    if (opts.isNotEmpty()) opts[idx] = updatedOpt
                    val filtered = filterStations(updatedOpt.corridorStations, s.options, s.open24Only, s.activeOnly)
                    s.copy(
                        loading = false,
                        routeOptions = if (opts.isNotEmpty()) opts else listOf(updatedOpt),
                        routePicked = true,
                        routeCommitted = true,
                        activeJourney = updatedJourney,
                        stations = filtered,
                        selectedStation = null,
                        fitTick = s.fitTick + 1,
                        snackMessage = toastMsg,
                        statusText = "${filtered.size} karikues · ${plannedStops.size} ndalesa",
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(loading = false, snackMessage = e.message ?: "Rillogaritja dështoi.") }
            }
        }
    }

    // ---------- Settings, Vehicle, Sources, Favorites, History ----------
    fun setThemeMode(mode: ThemeMode) { store.saveThemeMode(mode); _state.update { it.copy(themeMode = mode) } }
    fun setVoiceGuidance(enabled: Boolean) { store.saveVoiceGuidanceEnabled(enabled); _state.update { it.copy(voiceGuidance = enabled) } }
    fun setNavigationTarget(target: NavigationTarget) { baseRepo.saveOptions(_state.value.options, target); _state.update { it.copy(navigationTarget = target) } }
    fun updateVehicle(profile: VehicleProfile) {
        val c = profile.validated()
        store.saveVehicleProfile(c)
        _state.update {
            it.copy(
                vehicle = c,
                telemetry = it.telemetry.copy(
                    socPercent = c.socPercent,
                    liveConsumptionKwhPer100Km = c.consumptionKwhPer100Km,
                ),
            )
        }
    }
    fun toggleChargerSource(id: ChargerSourceId, enabled: Boolean) {
        store.setSourceEnabled(id, enabled)
        _state.update { it.copy(enabledSources = store.enabledSources()) }
        if (_state.value.selectedRouteOption != null) planJourney() else loadNearby(_state.value.mapCenter, focusMap = false)
    }
    fun saveOcmApiKey(key: String) { store.saveOcmApiKey(key); _state.update { it.copy(ocmApiKey = key.trim(), snackMessage = "Çelësi OCM u ruajt.") } }

    fun toggleFavorite(station: Station) {
        val list = store.toggleFavorite(station)
        _state.update {
            it.copy(
                favorites = list,
                favoriteIds = list.map { s -> s.id() }.toSet(),
                snackMessage = if (list.any { s -> s.id() == station.id() }) "U ruajt te të preferuarat." else "U hoq nga të preferuarat.",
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
                    if (_state.value.searchTab == SearchTab.NEAR) {
                        _state.update { it.copy(routeOptions = emptyList(), routePicked = false, routeCommitted = false, activeJourney = null) }
                    }
                    loadNearby(point, focusMap = false)
                    if (_state.value.routeOptions.isEmpty()) loadWeatherFor(null, point, null)
                }
            },
            { err -> _state.update { it.copy(locating = false, snackMessage = err) } },
        )
    }

    fun loadHistoryEntry(entry: TripHistoryEntry) {
        _state.update {
            it.copy(
                originText = entry.originLabel,
                originPoint = null,
                destinationText = entry.destinationLabel,
                destinationPoint = null,
                planMode = entry.mode,
                searchTab = SearchTab.ROUTE,
                openPanel = MapPanel.NONE,
            )
        }
        planJourney()
    }

    fun clearHistory() { store.clearHistory(); _state.update { it.copy(history = emptyList(), snackMessage = "Historiku u pastrua.") } }

    override fun onCleared() {
        cancelLocation.run(); stopRadarPlay(); activeTaskJob?.cancel(); weatherJob?.cancel(); travelJob?.cancel(); obdJob?.cancel(); obd.disconnect()
        super.onCleared()
    }
}
