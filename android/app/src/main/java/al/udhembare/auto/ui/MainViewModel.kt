package al.udhembare.auto.ui

import al.udhembare.auto.DeviceLocation
import al.udhembare.auto.Geo
import al.udhembare.auto.NavigationTarget
import al.udhembare.auto.Repository
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import al.udhembare.auto.ev.AppStore
import al.udhembare.auto.ev.EvRouteRepository
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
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
    val mapFocusTick: Int = 0,
    val options: SearchOptions = SearchOptions.defaults(),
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
    val fastOnlyQuick: Boolean = false,
    val favoritesOnlyFilter: Boolean = false,
    val stations: List<Station> = emptyList(),
    val stationNote: String = "",
    val activeJourney: PlannedJourney? = null,
    val excludedStopIds: Set<String> = emptySet(),
    val favorites: List<Station> = emptyList(),
    val favoriteIds: Set<String> = emptySet(),
    val history: List<TripHistoryEntry> = emptyList(),
    val selectedStation: Station? = null,
    val showFilterSheet: Boolean = false,
    val loading: Boolean = false,
    val locating: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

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
            favorites = store.favorites(),
            favoriteIds = store.favoriteIds(),
            history = store.history(),
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    init {
        // Non-blocking startup: load nearby stations immediately around last saved center
        loadNearby(store.lastCenter(), focusMap = false)
    }

    fun selectTab(tab: ActiveTab) {
        _state.update { it.copy(tab = tab) }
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
            SearchOptions(_state.value.options.radiusKm().coerceAtLeast(10.0), 150.0, "CCS2")
        }
        baseRepo.saveOptions(nextOptions, _state.value.navigationTarget)
        _state.update { it.copy(options = nextOptions, fastOnlyQuick = !currentlyFast) }
        loadNearby(_state.value.mapCenter, focusMap = false)
    }

    fun updateOriginText(text: String) {
        _state.update { it.copy(originText = text, originPoint = null, excludedStopIds = emptySet()) }
        originSearchJob?.cancel()
        if (text.isBlank()) {
            _state.update { it.copy(originSuggestions = emptyList()) }
            return
        }
        originSearchJob = viewModelScope.launch {
            delay(220)
            val matches = routeRepo.searchPlaces(text)
            _state.update { it.copy(originSuggestions = matches) }
        }
    }

    fun pickOrigin(place: Repository.Place) {
        originSearchJob?.cancel()
        _state.update {
            it.copy(
                originText = place.label(),
                originPoint = place.point(),
                originSuggestions = emptyList(),
                excludedStopIds = emptySet(),
            )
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
            delay(220)
            val matches = routeRepo.searchPlaces(text)
            _state.update { it.copy(destSuggestions = matches) }
        }
    }

    fun pickDestination(place: Repository.Place) {
        destSearchJob?.cancel()
        _state.update {
            it.copy(
                destinationText = place.label(),
                destinationPoint = place.point(),
                destSuggestions = emptyList(),
                excludedStopIds = emptySet(),
            )
        }
    }

    fun dismissSuggestions() {
        _state.update { it.copy(originSuggestions = emptyList(), destSuggestions = emptyList()) }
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
        if (_state.value.activeJourney != null) {
            planJourney()
        }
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
                    "U shtua te të preferuarat (dhe në Android Auto)."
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
                        mapCenter = point,
                        mapFocusTick = if (focusAndSearch) it.mapFocusTick + 1 else it.mapFocusTick,
                    )
                }
                if (focusAndSearch) loadNearby(point, focusMap = false)
            },
            { err ->
                _state.update { it.copy(locating = false, errorMessage = err) }
            },
        )
    }

    fun useQuickRoute(origin: Repository.Place, destination: Repository.Place) {
        _state.update {
            it.copy(
                tab = ActiveTab.MAP,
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
                activeJourney = null,
                excludedStopIds = emptySet(),
                statusMessage = "Plani aktiv u pastrua.",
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
                _state.update {
                    it.copy(
                        loading = false,
                        stations = res.stations(),
                        stationNote = res.note(),
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        errorMessage = e.message ?: "Nuk u ngarkuan stacionet.",
                    )
                }
            }
        }
    }

    fun planJourney(statusPrefix: String = "Duke llogaritur planin ABRP…") {
        val current = _state.value
        val destQuery = current.destinationText.trim()
        if (destQuery.isEmpty()) {
            _state.update { it.copy(errorMessage = "Shkruaj destinacionin (p.sh. Tiranë, Prishtinë, Selanik).") }
            return
        }
        activeTaskJob?.cancel()
        activeTaskJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    errorMessage = null,
                    statusMessage = statusPrefix,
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
                    Repository.Place("Vendndodhja e fundit", current.mapCenter)
                }

                val destPlace = current.destinationPoint?.let {
                    Repository.Place(destQuery, it)
                } ?: routeRepo.resolvePlace(destQuery)

                val res = routeRepo.planJourney(
                    originLabel = originPlace.label(),
                    destinationLabel = destPlace.label(),
                    origin = originPlace.point(),
                    destination = destPlace.point(),
                    profile = current.vehicle,
                    corridorKm = current.corridorKm,
                    mode = current.planMode,
                    excludedStationIds = current.excludedStopIds,
                )

                store.saveActiveJourney(res.journey)
                store.recordHistory(
                    TripHistoryEntry(
                        originLabel = originPlace.label(),
                        destinationLabel = destPlace.label(),
                        mode = current.planMode,
                        summary = res.journey.compactSummary(),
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
                        activeJourney = res.journey,
                        stations = res.corridorStations,
                        stationNote = res.note,
                        history = store.history(),
                        statusMessage = "Plani u ruajt edhe për Android Auto.",
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        errorMessage = e.message ?: "Plani nuk u llogarit. Provo përsëri.",
                        statusMessage = null,
                    )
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
