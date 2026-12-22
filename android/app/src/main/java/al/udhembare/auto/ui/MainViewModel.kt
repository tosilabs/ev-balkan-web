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
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.RouteOption
import al.udhembare.auto.ev.ThemeMode
import al.udhembare.auto.ev.TripHistoryEntry
import al.udhembare.auto.ev.VehicleProfile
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

enum class ActiveTab { MAP, STATIONS, VEHICLE, SAVED }

data class MainUiState(
    val tab: ActiveTab = ActiveTab.MAP,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val mapCenter: Geo.Point = AppStore.DEFAULT_SKOPJE,
    val userLocation: Geo.Point? = null,
    val mapFocusTick: Int = 0,
    val options: SearchOptions = SearchOptions.defaults(),
    val navigationTarget: NavigationTarget = NavigationTarget.WAZE,
    val vehicle: VehicleProfile = VehicleProfile.PRESETS.first(),
    // Search overlay (decluttered idle map!)
    val searchExpanded: Boolean = false,
    val drivingMode: Boolean = false,
    val navActive: Boolean = false,
    val elevationOverlay: Boolean = true,
    val voiceGuidance: Boolean = true,
    val originText: String = "",
    val originPoint: Geo.Point? = null,
    val destinationText: String = "",
    val destinationPoint: Geo.Point? = null,
    val originSuggestions: List<Repository.Place> = emptyList(),
    val destSuggestions: List<Repository.Place> = emptyList(),
    val planMode: PlanMode = PlanMode.TIME,
    val corridorKm: Double = 10.0,
    val fastOnlyQuick: Boolean = false,
    val favoritesOnlyFilter: Boolean = false,
    val stations: List<Station> = emptyList(),
    val stationNote: String = "",
    // Google Maps-style route alternatives
    val routeOptions: List<RouteOption> = emptyList(),
    val selectedRouteIndex: Int = 0,
    val activeJourney: PlannedJourney? = null,
    val excludedStopIds: Set<String> = emptySet(),
    // Multi-source charger databases
    val enabledSources: Set<ChargerSourceId> = setOf(ChargerSourceId.REGISTRY, ChargerSourceId.OVERPASS),
    val ocmApiKey: String = "",
    // Saved & misc
    val favorites: List<Station> = emptyList(),
    val favoriteIds: Set<String> = emptySet(),
    val history: List<TripHistoryEntry> = emptyList(),
    val selectedStation: Station? = null,
    val showFilterSheet: Boolean = false,
    val showLayersSheet: Boolean = false,
    val loading: Boolean = false,
    val locating: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val selectedRouteOption: RouteOption? get() = routeOptions.getOrNull(selectedRouteIndex)
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = AppStore(app)
    private val baseRepo = Repository(app)
    private val routeRepo = EvRouteRepository(app)

    private var cancelLocation: Runnable = Runnable {}
    private var originSearchJob: Job? = null
    private var destSearchJob: Job? = null
    private var activeTaskJob: Job? = null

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
        loadNearby(store.lastCenter(), focusMap = false)
    }

    fun selectTab(tab: ActiveTab) {
        _state.update { it.copy(tab = tab, searchExpanded = false) }
    }

    fun setSearchExpanded(expanded: Boolean) {
        _state.update { it.copy(searchExpanded = expanded, originSuggestions = emptyList(), destSuggestions = emptyList()) }
    }

    fun setDrivingMode(enabled: Boolean) {
        _state.update { it.copy(drivingMode = enabled, searchExpanded = false) }
    }

    fun startInAppNavigation() {
        val current = _state.value
        val routeOpt = current.selectedRouteOption
        if (routeOpt == null) {
            _state.update { it.copy(errorMessage = "Zgjidh një destinacion dhe rrugë fillimisht.") }
            return
        }
        store.saveActiveJourney(routeOpt.journey)
        _state.update { it.copy(navActive = true, drivingMode = false, searchExpanded = false) }
    }

    fun stopInAppNavigation() {
        _state.update { it.copy(navActive = false) }
    }

    fun setVoiceGuidance(enabled: Boolean) {
        store.saveVoiceGuidanceEnabled(enabled)
        _state.update { it.copy(voiceGuidance = enabled) }
    }

    fun setElevationOverlay(enabled: Boolean) {
        store.saveElevationOverlayEnabled(enabled)
        _state.update { it.copy(elevationOverlay = enabled) }
    }

    fun setShowLayersSheet(show: Boolean) {
        _state.update { it.copy(showLayersSheet = show) }
    }

    fun toggleChargerSource(id: ChargerSourceId, enabled: Boolean) {
        store.setSourceEnabled(id, enabled)
        _state.update { it.copy(enabledSources = store.enabledSources()) }
        loadNearby(_state.value.mapCenter, focusMap = false)
    }

    fun saveOcmApiKey(key: String) {
        store.saveOcmApiKey(key)
        _state.update { it.copy(ocmApiKey = key.trim(), statusMessage = "Çelësi Open Charge Map u ruajt.") }
    }

    fun toggleThemeQuick() {
        val next = when (_state.value.themeMode) {
            ThemeMode.DARK -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.DARK
            ThemeMode.SYSTEM -> ThemeMode.DARK
        }
        setThemeMode(next)
    }

    fun setThemeMode(mode: ThemeMode) {
        store.saveThemeMode(mode)
        _state.update { it.copy(themeMode = mode) }
    }

    fun setNavigationTarget(target: NavigationTarget) {
        baseRepo.saveOptions(_state.value.options, target)
        _state.update { it.copy(navigationTarget = target, statusMessage = "Navigimi: ${target.label}") }
    }

    fun clearMessages() {
        _state.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun openStation(station: Station?) {
        _state.update { it.copy(selectedStation = station) }
    }

    fun setShowFilterSheet(show: Boolean) {
        _state.update { it.copy(showFilterSheet = show) }
    }

    fun updateFilters(options: SearchOptions, favoritesOnly: Boolean = _state.value.favoritesOnlyFilter) {
        baseRepo.saveOptions(options, _state.value.navigationTarget)
        _state.update {
            it.copy(
                options = options,
                favoritesOnlyFilter = favoritesOnly,
                fastOnlyQuick = options.connector() == "CCS2" && options.minPowerKw() >= 150.0,
                corridorKm = options.radiusKm().coerceIn(1.0, 40.0),
                showFilterSheet = false,
            )
        }
        loadNearby(_state.value.mapCenter, focusMap = false)
    }

    fun toggleFastOnlyQuick() {
        val currentlyFast = _state.value.fastOnlyQuick
        val nextOptions = if (currentlyFast) {
            SearchOptions(_state.value.options.radiusKm(), 0.0, "Të dy")
        } else {
            SearchOptions(_state.value.options.radiusKm().coerceAtLeast(15.0), 150.0, "CCS2")
        }
        baseRepo.saveOptions(nextOptions, _state.value.navigationTarget)
        _state.update { it.copy(options = nextOptions, fastOnlyQuick = !currentlyFast) }
        loadNearby(_state.value.mapCenter, focusMap = false)
    }

    fun selectRouteOption(index: Int) {
        val opt = _state.value.routeOptions.getOrNull(index) ?: return
        store.saveActiveJourney(opt.journey)
        _state.update {
            it.copy(
                selectedRouteIndex = index,
                activeJourney = opt.journey,
                stations = opt.corridorStations,
            )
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
                    s.copy(routeOptions = opts, statusMessage = "Itinerari u rillogarit.")
                }
            }
        }
    }

    fun updateOriginText(text: String) {
        _state.update { it.copy(originText = text, originPoint = null, excludedStopIds = emptySet()) }
        originSearchJob?.cancel()
        if (text.isBlank()) {
            _state.update { it.copy(originSuggestions = emptyList()) }
            return
        }
        originSearchJob = viewModelScope.launch {
            delay(200)
            val matches = routeRepo.searchPlaces(text)
            _state.update { it.copy(originSuggestions = matches) }
        }
    }

    fun pickOrigin(place: Repository.Place) {
        originSearchJob?.cancel()
        _state.update {
            it.copy(originText = place.label(), originPoint = place.point(), originSuggestions = emptyList(), excludedStopIds = emptySet())
        }
    }

    fun updateDestinationText(text: String) {
        _state.update { it.copy(destinationText = text, destinationPoint = null, excludedStopIds = emptySet()) }
        destSearchJob?.cancel()
        if (text.isBlank()) {
            _state.update { it.copy(destSuggestions = emptyList()) }
            return
        }
        destSearchJob = viewModelScope.launch {
            delay(200)
            val matches = routeRepo.searchPlaces(text)
            _state.update { it.copy(destSuggestions = matches) }
        }
    }

    fun pickDestination(place: Repository.Place) {
        destSearchJob?.cancel()
        _state.update {
            it.copy(destinationText = place.label(), destinationPoint = place.point(), destSuggestions = emptyList(), excludedStopIds = emptySet())
        }
        // Immediately show route alternatives like Google Maps!
        planJourney()
    }

    fun swapEndpoints() {
        _state.update {
            it.copy(
                originText = it.destinationText,
                originPoint = it.destinationPoint,
                destinationText = it.originText,
                destinationPoint = it.originPoint,
                originSuggestions = emptyList(),
                destSuggestions = emptyList(),
                excludedStopIds = emptySet(),
            )
        }
    }

    fun setPlanMode(mode: PlanMode) {
        _state.update { it.copy(planMode = mode) }
        if (_state.value.destinationText.isNotBlank()) planJourney()
    }

    fun updateVehicle(profile: VehicleProfile) {
        val clean = profile.validated()
        store.saveVehicleProfile(clean)
        _state.update { it.copy(vehicle = clean) }
    }

    fun toggleFavorite(station: Station) {
        val list = store.toggleFavorite(station)
        _state.update {
            it.copy(
                favorites = list,
                favoriteIds = list.map { s -> s.id() }.toSet(),
                statusMessage = if (list.any { s -> s.id() == station.id() }) {
                    "U shtua te të preferuarat."
                } else {
                    "U hoq nga të preferuarat."
                },
            )
        }
    }

    fun requestCurrentLocation(focusAndSearch: Boolean = true) {
        cancelLocation.run()
        _state.update { it.copy(locating = true, errorMessage = null) }
        cancelLocation = DeviceLocation.request(
            getApplication(),
            { point ->
                store.saveLastCenter(point)
                _state.update {
                    it.copy(
                        locating = false,
                        userLocation = point,
                        mapCenter = point,
                        mapFocusTick = if (focusAndSearch) it.mapFocusTick + 1 else it.mapFocusTick,
                    )
                }
                if (focusAndSearch) loadNearby(point, focusMap = false)
            },
            { err -> _state.update { it.copy(locating = false, errorMessage = err) } },
        )
    }

    fun useQuickRoute(origin: Repository.Place, destination: Repository.Place) {
        _state.update {
            it.copy(
                tab = ActiveTab.MAP,
                searchExpanded = false,
                originText = origin.label(),
                originPoint = origin.point(),
                destinationText = destination.label(),
                destinationPoint = destination.point(),
                originSuggestions = emptyList(),
                destSuggestions = emptyList(),
                excludedStopIds = emptySet(),
            )
        }
        planJourney()
    }

    fun loadHistoryEntry(entry: TripHistoryEntry) {
        _state.update {
            it.copy(
                tab = ActiveTab.MAP,
                searchExpanded = false,
                originText = entry.originLabel,
                originPoint = null,
                destinationText = entry.destinationLabel,
                destinationPoint = null,
                planMode = entry.mode,
                excludedStopIds = emptySet(),
            )
        }
        planJourney()
    }

    fun clearHistory() {
        store.clearHistory()
        _state.update { it.copy(history = emptyList(), statusMessage = "Historiku u pastrua.") }
    }

    fun clearActiveJourney() {
        store.saveActiveJourney(null)
        _state.update {
            it.copy(
                routeOptions = emptyList(),
                selectedRouteIndex = 0,
                activeJourney = null,
                excludedStopIds = emptySet(),
                statusMessage = "Itinerari u pastrua.",
            )
        }
    }

    fun excludeStopAndReplan(stationId: String) {
        _state.update { it.copy(excludedStopIds = it.excludedStopIds + stationId) }
        planJourney(statusPrefix = "Duke kërkuar alternativë…")
    }

    fun loadNearby(center: Geo.Point, focusMap: Boolean = true) {
        activeTaskJob?.cancel()
        val opts = _state.value.options
        activeTaskJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    errorMessage = null,
                    mapCenter = center,
                    mapFocusTick = if (focusMap) it.mapFocusTick + 1 else it.mapFocusTick,
                )
            }
            try {
                val res = routeRepo.searchNearby(center, opts)
                _state.update { it.copy(loading = false, stations = res.stations(), stationNote = res.note()) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, errorMessage = e.message ?: "Nuk u ngarkuan stacionet.") }
            }
        }
    }

    fun planJourney(statusPrefix: String = "Duke kërkuar rrugët dhe profilin e lartësisë…") {
        val current = _state.value
        val destQuery = current.destinationText.trim()
        if (destQuery.isEmpty()) {
            _state.update { it.copy(errorMessage = "Shkruaj destinacionin.") }
            return
        }
        activeTaskJob?.cancel()
        activeTaskJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    errorMessage = null,
                    statusMessage = statusPrefix,
                    searchExpanded = false,
                    originSuggestions = emptyList(),
                    destSuggestions = emptyList(),
                )
            }
            try {
                val originPlace = current.originPoint?.let {
                    Repository.Place(current.originText.ifBlank { "Nisja ime" }, it)
                } ?: if (current.originText.isNotBlank()) {
                    routeRepo.resolvePlace(current.originText)
                } else {
                    Repository.Place("Pozicioni im", current.userLocation ?: current.mapCenter)
                }

                val destPlace = current.destinationPoint?.let {
                    Repository.Place(destQuery, it)
                } ?: routeRepo.resolvePlace(destQuery)

                val alt = routeRepo.planRouteAlternatives(
                    originLabel = originPlace.label(),
                    destinationLabel = destPlace.label(),
                    origin = originPlace.point(),
                    destination = destPlace.point(),
                    profile = current.vehicle,
                    corridorKm = current.corridorKm,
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

                _state.update {
                    it.copy(
                        loading = false,
                        originText = originPlace.label(),
                        originPoint = originPlace.point(),
                        destinationText = destPlace.label(),
                        destinationPoint = destPlace.point(),
                        routeOptions = alt.options,
                        selectedRouteIndex = 0,
                        activeJourney = first.journey,
                        stations = first.corridorStations,
                        stationNote = alt.note,
                        history = store.history(),
                        statusMessage = if (alt.options.size > 1) "${alt.options.size} rrugë u gjetën — zgjidh njërën." else "Rruga gati · sinkronizuar me Android Auto.",
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(loading = false, errorMessage = e.message ?: "Rruga nuk u llogarit.", statusMessage = null)
                }
            }
        }
    }

    override fun onCleared() {
        cancelLocation.run()
        activeTaskJob?.cancel()
        originSearchJob?.cancel()
        destSearchJob?.cancel()
        super.onCleared()
    }
}
