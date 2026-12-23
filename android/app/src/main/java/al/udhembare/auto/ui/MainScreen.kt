package al.udhembare.auto.ui

import al.udhembare.auto.Navigation
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import al.udhembare.auto.ev.ChargerSourceId
import al.udhembare.auto.ev.ObdProfile
import al.udhembare.auto.ev.RouteOption
import al.udhembare.auto.ev.TelemetrySource
import al.udhembare.auto.ev.ThemeMode
import al.udhembare.auto.ev.VehicleProfile
import al.udhembare.auto.ev.matchOperator
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Minimalist, tight-padded, one-handed Udhëmbarë UI.
 * All primary interactions sit in the bottom thumb zone; persistent filters live strictly in Settings.
 */
@Composable
fun UdhembareMainScreen(
    state: MainUiState,
    vm: MainViewModel,
    onRequestLocation: () -> Unit,
    onError: (String) -> Unit,
) {
    val isDark = when (state.themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val selectedOpt = state.selectedRouteOption
    val weatherPoints = state.weather?.points.orEmpty()
    val hazardCount = state.weather?.advisories?.size ?: 0
    val hasSheet = state.openPanel != MapPanel.NONE

    Box(modifier = Modifier.fillMaxSize()) {
        // === UNOBSTRUCTED FULL-SCREEN MAP ===
        UdhembareMapView(
            center = state.mapCenter,
            focusTick = state.mapFocusTick,
            fitTick = state.fitTick,
            zoomDeltaTick = state.zoomDeltaTick,
            isDark = isDark,
            stations = state.stations,
            routeOptions = state.routeOptions,
            selectedRouteIndex = state.selectedRouteIndex,
            hideUnselectedRoutes = state.hideUnselectedRoutes,
            showElevationOverlay = state.elevationOverlay && (state.routeCommitted || state.routePicked),
            activeJourney = state.activeJourney,
            weatherPins = if (state.routeCommitted) weatherPoints else emptyList(),
            showWeatherPins = state.showWeatherPins && state.routeCommitted,
            radarTileUrl = state.currentRadarTileUrl,
            terrainCursorPoint = state.terrainCursorPoint,
            pickMode = state.pickTarget != null,
            userLocation = state.userLocation,
            navMode = false,
            onStationSelected = { vm.openStation(it) },
            onRouteOptionSelected = { vm.pickRouteOption(it) },
            onWeatherPinSelected = { vm.pickWeatherPoint(it) },
            onMapPicked = { vm.onMapPicked(it) },
            modifier = Modifier.fillMaxSize(),
        )

        // === TOP: ULTRA-MINIMAL FLOATING STATUS & WEATHER/ALERTS CHIP ONLY ===
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.pickTarget != null) {
                FloatingPill(
                    color = BrandBlue,
                    contentColor = Color.White,
                    onClick = { vm.cancelPickOnMap() },
                ) {
                    Icon(Icons.Rounded.MyLocation, null, modifier = Modifier.size(14.dp))
                    Text("Prek pikën në hartë · Anulo", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                // Weather + road alerts chip (one-tap opens alerts/radar sheet)
                val avgTemp = state.weather?.avgTempC
                FloatingPill(
                    color = if (hazardCount > 0) Color(0xFFFEF3C7) else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    contentColor = if (hazardCount > 0) Color(0xFF92400E) else MaterialTheme.colorScheme.onSurface,
                    onClick = { vm.openPanel(MapPanel.WEATHER) },
                ) {
                    Text(
                        text = if (hazardCount > 0) "⚠" else (weatherPoints.firstOrNull()?.icon ?: "☁"),
                        fontSize = 13.sp,
                    )
                    Text(
                        text = buildString {
                            if (avgTemp != null) append("${avgTemp.roundToInt()}°C")
                            else append("Moti")
                            if (hazardCount > 0) append(" · $hazardCount alert")
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Live vehicle SoC% & telemetry pill (Audi-style)
            val soc = state.telemetry.socPercent
            FloatingPill(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                onClick = { vm.openPanel(MapPanel.SETTINGS) },
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.telemetry.source == TelemetrySource.OBD_BT) EvGreen
                            else socColor(soc, state.vehicle.minReservePercent)
                        )
                )
                Text(
                    text = "${soc.roundToInt()}% · ${String.format(Locale.ROOT, "%.1f", state.telemetry.liveConsumptionKwhPer100Km)}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Loading indicator pill (only while loading)
        if (state.loading) {
            Surface(
                shape = RoundedCornerShape(99.dp),
                shadowElevation = 4.dp,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 50.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(state.statusText.ifBlank { "Po ngarkohet…" }, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // === RIGHT THUMB MAP CONTROLS (lower half for one-hand reach) ===
        if (!hasSheet) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = if (state.routeOptions.isNotEmpty() && !state.routeCommitted) 280.dp else 186.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactMapButton(Icons.Rounded.Add, "Zmadho") { vm.zoomBy(1) }
                CompactMapButton(Icons.Rounded.Remove, "Zvogëlo") { vm.zoomBy(-1) }
                CompactMapButton(Icons.Rounded.MyLocation, "GPS", active = state.locating) { onRequestLocation() }
                if (state.routeOptions.isNotEmpty() || state.stations.isNotEmpty()) {
                    CompactMapButton(Icons.Rounded.FitScreen, "Përshtat") { vm.fitFullView() }
                }
            }
        }

        // === BOTTOM ONE-HANDED THUMB DOCK ===
        if (!hasSheet) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Context panel right above the 3-mode dock
                when (state.searchTab) {
                    SearchTab.ROUTE -> RouteThumbPanel(state, vm, selectedOpt, onRequestLocation)
                    SearchTab.NEAR -> NearThumbPanel(state, vm, onRequestLocation)
                    SearchTab.PLACE -> PlaceThumbPanel(state, vm)
                }

                // Persistent 3-mode bar + single Settings icon button
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ModePill(
                            label = "Rrugë",
                            icon = Icons.AutoMirrored.Rounded.AltRoute,
                            selected = state.searchTab == SearchTab.ROUTE,
                            modifier = Modifier.weight(1f),
                        ) { vm.setSearchTab(SearchTab.ROUTE) }
                        ModePill(
                            label = "Pranë",
                            icon = Icons.Rounded.NearMe,
                            selected = state.searchTab == SearchTab.NEAR,
                            modifier = Modifier.weight(1f),
                        ) { vm.setSearchTab(SearchTab.NEAR) }
                        ModePill(
                            label = "Vend",
                            icon = Icons.Rounded.Place,
                            selected = state.searchTab == SearchTab.PLACE,
                            modifier = Modifier.weight(1f),
                        ) { vm.setSearchTab(SearchTab.PLACE) }

                        // SINGLE Settings icon button (all persistent filters, vehicle, OBD-II, sources)
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { vm.openPanel(MapPanel.SETTINGS) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = "Cilësimet & filtrat",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }

        // === COMPACT BOTTOM SHEETS ===
        when (state.openPanel) {
            MapPanel.SETTINGS -> SettingsSheet(state, vm)
            MapPanel.STATION -> state.selectedStation?.let { StationSheet(it, state, vm, onError) }
            MapPanel.RESULTS -> StationsListSheet(state, vm)
            MapPanel.WEATHER -> WeatherAlertsSheet(state, vm)
            MapPanel.TERRAIN -> TerrainSheet(state, vm)
            MapPanel.NONE -> Unit
        }
    }
}

// ---------------------------------------------------------------------------
// BOTTOM CONTEXT PANELS (minimalist, tight padding, one-handed)
// ---------------------------------------------------------------------------
@Composable
private fun RouteThumbPanel(
    state: MainUiState,
    vm: MainViewModel,
    selectedOpt: RouteOption?,
    onRequestLocation: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when {
                // Step 3: Committed route -> completed map summary + 1-tap actions
                state.routeCommitted && selectedOpt != null -> {
                    val count = state.filteredCountFor(selectedOpt)
                    val elev = selectedOpt.terrain?.let { "↗${it.ascentM.roundToInt()}m ↘${it.descentM.roundToInt()}m" }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${formatMinutes(selectedOpt.journey.totalMinutes)} · ${selectedOpt.navRoute.totalKm.roundToInt()} km · ⚡ $count",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                            )
                            Text(
                                text = listOfNotNull(
                                    selectedOpt.label,
                                    elev,
                                    "Mbërrin ~${selectedOpt.journey.arrivalSoc.roundToInt()}%",
                                ).joinToString(" · "),
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { vm.reopenRouteSelection() },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Ndrysho", modifier = Modifier.size(18.dp))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Button(
                            onClick = { vm.startInAppNavigation() },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1.3f).height(40.dp),
                        ) {
                            Icon(Icons.Rounded.Navigation, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Nisu", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        FilledTonalButton(
                            onClick = { vm.openPanel(MapPanel.RESULTS) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Text("Lista ($count)", fontSize = 12.sp, maxLines = 1)
                        }
                        if (selectedOpt.terrain != null) {
                            FilledTonalButton(
                                onClick = { vm.openPanel(MapPanel.TERRAIN) },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.height(40.dp),
                            ) {
                                Icon(Icons.Rounded.Terrain, contentDescription = "Relievi", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                // Step 2: Alternatives returned -> pick one (hides others!) -> tap "Gjej karikuesit"
                state.routeOptions.isNotEmpty() -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (state.routePicked) "Rruga e zgjedhur" else "${state.routeOptions.size} alternativa · zgjidh rrugën",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = state.options.connector() + " ≥${state.options.minPowerKw().roundToInt()}kW · ${state.options.radiusKm()}km",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    val shownOpts = if (state.routePicked && selectedOpt != null) {
                        listOf(state.selectedRouteIndex to selectedOpt)
                    } else {
                        state.routeOptions.mapIndexed { i, o -> i to o }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        shownOpts.forEach { (idx, opt) ->
                            val isSel = idx == state.selectedRouteIndex
                            val count = state.filteredCountFor(opt)
                            val elev = opt.terrain?.let { "↗${it.ascentM.roundToInt()}m ↘${it.descentM.roundToInt()}m" } ?: "Relievi —"
                            val weatherTxt = opt.weather?.avgTempC?.let {
                                val warn = if (opt.weather.advisories.isNotEmpty()) "⚠ " else ""
                                "$warn${it.roundToInt()}°C"
                            } ?: ""
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                                    .border(
                                        width = if (isSel) 1.5.dp else 0.dp,
                                        color = if (isSel) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        shape = RoundedCornerShape(12.dp),
                                    )
                                    .clickable { vm.pickRouteOption(idx) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${opt.label} · ${opt.roadSummary}",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${formatMinutes(opt.journey.totalMinutes)} · ${opt.navRoute.totalKm.roundToInt()} km · $elev" +
                                            if (weatherTxt.isNotEmpty()) " · $weatherTxt" else "",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "⚡ $count",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = BrandBlue,
                                    )
                                    Text(
                                        text = "~${opt.journey.arrivalSoc.roundToInt()}%",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = socColor(opt.journey.arrivalSoc, state.vehicle.minReservePercent),
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { if (state.routePicked) vm.reopenRouteSelection() else vm.clearActiveRoute() },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.height(40.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kthehu", modifier = Modifier.size(18.dp))
                        }
                        Button(
                            onClick = { vm.commitSelectedRoute() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Icon(Icons.Rounded.EvStation, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Gjej karikuesit", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Step 1: Compact Origin + Destination inputs
                else -> {
                    val suggestions = state.originSuggestions.ifEmpty { state.destSuggestions }
                    val pickingOrigin = state.originSuggestions.isNotEmpty()
                    if (suggestions.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)),
                        ) {
                            suggestions.take(4).forEach { place ->
                                Text(
                                    text = place.label(),
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { if (pickingOrigin) vm.pickOrigin(place) else vm.pickDestination(place) }
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            CompactInput(
                                value = state.originText,
                                placeholder = "Nisja (ose pozicioni im)",
                                onValueChange = vm::updateOriginText,
                                trailing = {
                                    Icon(
                                        Icons.Rounded.MyLocation,
                                        contentDescription = "GPS",
                                        modifier = Modifier.size(16.dp).clickable { onRequestLocation() },
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                            )
                            CompactInput(
                                value = state.destinationText,
                                placeholder = "Ku po shkon? (destinacioni)",
                                imeAction = ImeAction.Search,
                                onDone = { vm.planJourney() },
                                onValueChange = vm::updateDestinationText,
                                trailing = {
                                    Icon(
                                        Icons.Rounded.PinDrop,
                                        contentDescription = "Zgjidh në hartë",
                                        modifier = Modifier.size(16.dp).clickable { vm.startPickOnMap("destination") },
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                            )
                        }
                        IconButton(
                            onClick = vm::swapEndpoints,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            Icon(Icons.Rounded.SwapVert, contentDescription = "Ndërro", modifier = Modifier.size(18.dp))
                        }
                    }
                    Button(
                        onClick = { vm.planJourney() },
                        enabled = !state.loading,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(40.dp),
                    ) {
                        Icon(Icons.Rounded.Route, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Gjej rrugët", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun NearThumbPanel(
    state: MainUiState,
    vm: MainViewModel,
    onRequestLocation: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.stations.isEmpty()) "Karikues pranë meje" else "⚡ ${state.stations.size} karikues",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = state.options.summary(),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (state.stations.isNotEmpty()) {
                FilledTonalButton(
                    onClick = { vm.openPanel(MapPanel.RESULTS) },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.height(38.dp),
                ) { Text("Lista", fontSize = 12.sp) }
            }
            Button(
                onClick = { onRequestLocation() },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier.height(38.dp),
            ) {
                Icon(Icons.Rounded.MyLocation, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Gjej", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PlaceThumbPanel(
    state: MainUiState,
    vm: MainViewModel,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (state.destSuggestions.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)),
                ) {
                    state.destSuggestions.take(4).forEach { place ->
                        Text(
                            text = place.label(),
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    vm.pickDestination(place)
                                    vm.searchPlaceChargers()
                                }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactInput(
                    value = state.destinationText,
                    placeholder = "Qyteti ose adresa…",
                    imeAction = ImeAction.Search,
                    onDone = { vm.searchPlaceChargers() },
                    onValueChange = vm::updateDestinationText,
                    modifier = Modifier.weight(1f),
                    trailing = {
                        Icon(
                            Icons.Rounded.PinDrop,
                            contentDescription = "Hartë",
                            modifier = Modifier.size(16.dp).clickable { vm.startPickOnMap("place") },
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
                Button(
                    onClick = { vm.searchPlaceChargers() },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(40.dp),
                ) { Text("Gjej", fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
            }
            if (state.stations.isNotEmpty() && state.routeOptions.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("⚡ ${state.stations.size} karikues (${state.options.radiusKm()} km)", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Shfaq listën",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { vm.openPanel(MapPanel.RESULTS) },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// UNIFIED SETTINGS SHEET (persistent filters, vehicle, OBD-II, map, sources)
// ---------------------------------------------------------------------------
@Composable
private fun BoxScope.SettingsSheet(state: MainUiState, vm: MainViewModel) {
    val context = LocalContext.current
    val btLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.refreshPairedObdDevices()
    }

    CompactSheet(
        title = "Cilësimet & Filtrat",
        subtitle = "Vlejnë për të 3 modet: Rrugë · Pranë · Vend",
        onClose = { vm.openPanel(MapPanel.NONE) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. PERSISTENT SEARCH FILTERS
            SectionLabel("FILTRAT E KARIKUESVE")
            Text("Rrezja / largësia nga rruga: ${state.options.radiusKm()} km", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf(1.0, 5.0, 10.0, 15.0, 25.0, 50.0)) { r ->
                    CompactChip("${r.roundToInt()} km", state.options.radiusKm() == r) {
                        vm.updateFilters(SearchOptions(r, state.options.minPowerKw(), state.options.connector()))
                    }
                }
            }
            Text("Fuqia minimale: ${state.options.minPowerKw().roundToInt()} kW", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf(0.0, 11.0, 22.0, 50.0, 150.0, 300.0)) { kw ->
                    CompactChip(if (kw == 0.0) "Të gjitha" else "${kw.roundToInt()}+ kW", state.options.minPowerKw() == kw) {
                        vm.updateFilters(SearchOptions(state.options.radiusKm(), kw, state.options.connector()))
                    }
                }
            }
            Text("Lidhësi", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Të dy", "CCS2", "Type 2").forEach { c ->
                    CompactChip(c, state.options.connector() == c) {
                        vm.updateFilters(SearchOptions(state.options.radiusKm(), state.options.minPowerKw(), c))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactChip("Vetëm 24/7", state.open24Only) { vm.setOpen24Only(!state.open24Only) }
                CompactChip("Vetëm Live", state.activeOnly) { vm.setActiveOnly(!state.activeOnly) }
            }

            HorizontalDivider()

            // 2. VEHICLE & LIVE TELEMETRY (Audi Route Planner style!)
            SectionLabel("VETURA & TELEMETRIA LIVE (OBD-II)")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(VehicleProfile.PRESETS.take(8)) { preset ->
                    CompactChip(preset.name.replace(" quattro", ""), state.vehicle.id == preset.id) {
                        vm.updateVehicle(preset.copy(socPercent = state.telemetry.socPercent))
                    }
                }
            }
            Text(
                "Bateria aktuale: ${state.telemetry.socPercent.roundToInt()}% · ${state.telemetry.source.label}",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Slider(
                value = state.telemetry.socPercent.toFloat(),
                onValueChange = { vm.updateLiveSoc(it.toDouble()) },
                valueRange = 5f..100f,
                modifier = Modifier.height(28.dp),
            )
            Text(
                "Konsumi: ${String.format(Locale.ROOT, "%.1f", state.telemetry.liveConsumptionKwhPer100Km)} kWh/100 km · Rezerva: ${state.vehicle.minReservePercent.roundToInt()}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Slider(
                value = state.telemetry.liveConsumptionKwhPer100Km.toFloat(),
                onValueChange = { vm.updateLiveConsumption(it.toDouble()) },
                valueRange = 10f..40f,
                modifier = Modifier.height(28.dp),
            )
            Text("Profili OBD-II Bluetooth:", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ObdProfile.entries) { prof ->
                    CompactChip(prof.label.substringBefore(" ("), state.obdProfile == prof) {
                        vm.setObdProfile(prof)
                    }
                }
            }
            Text(state.telemetry.statusText, fontSize = 11.sp, color = if (state.telemetry.source == TelemetrySource.OBD_BT) EvGreenDark else MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            vm.refreshPairedObdDevices()
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text("Kërko OBD-II", fontSize = 11.5.sp) }
                if (state.telemetry.source == TelemetrySource.OBD_BT) {
                    FilledTonalButton(
                        onClick = { vm.disconnectObd() },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) { Text("Shkëput", fontSize = 11.5.sp) }
                }
            }
            if (state.pairedObdDevices.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.pairedObdDevices.take(4).forEach { dev ->
                        val active = dev.address == state.obdDeviceAddress && state.telemetry.source == TelemetrySource.OBD_BT
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) EvGreen.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { vm.connectObd(dev.address) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(dev.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(if (active) "Live" else "Lidhu", fontSize = 11.5.sp, color = BrandBlue, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            HorizontalDivider()

            // 2b. ANDROID AUTO LIVE CAR HARDWARE DIAGNOSTICS
            SectionLabel("TË DHËNAT NGA ANDROID AUTO (LIVE)")
            val hw = state.carHardwareReport
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (hw == null || !hw.connected) {
                    Text(
                        "Ende pa lidhje me Android Auto. Sapo të lidhesh me makinën, këtu shfaqet saktësisht cilat të dhëna i jep vetura (Bateria, Autonomia, Lidhësit, Shpejtësia, Odometri).",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "Lidhur · Car App API ${hw.carAppApiLevel} · ${hw.supportedCount()}/6 të mbështetura",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (hw.supportedCount() > 0) EvGreenDark else MaterialTheme.colorScheme.onSurface,
                    )
                    Text("Modeli: ${hw.modelStatus}", fontSize = 11.sp)
                    Text("Bateria (SoC): ${hw.batteryStatus}", fontSize = 11.sp)
                    Text("Autonomia: ${hw.rangeStatus}", fontSize = 11.sp)
                    Text("Lidhësit EV: ${hw.connectorsStatus}", fontSize = 11.sp)
                    Text("Shpejtësia: ${hw.speedStatus}", fontSize = 11.sp)
                    Text("Odometri: ${hw.odometerStatus}", fontSize = 11.sp)
                }
            }

            HorizontalDivider()

            // 3. MAP, THEME & CHARGER SOURCES
            SectionLabel("HARTA, TEMA & BURIMET")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ThemeMode.entries.forEach { m ->
                    CompactChip(m.label, state.themeMode == m) { vm.setThemeMode(m) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactChip("Ngjyra relievi", state.elevationOverlay) { vm.setElevationOverlay(!state.elevationOverlay) }
                CompactChip("Zëri", state.voiceGuidance) { vm.setVoiceGuidance(!state.voiceGuidance) }
            }
            ChargerSourceId.entries.forEach { src ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(src.title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(src.subtitle, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(
                        checked = src in state.enabledSources,
                        onCheckedChange = { vm.toggleChargerSource(src, it) },
                    )
                }
            }
            if (ChargerSourceId.OCM_LIVE in state.enabledSources) {
                var key by remember(state.ocmApiKey) { mutableStateOf(state.ocmApiKey) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompactInput(key, "Çelësi OCM API v3", { key = it }, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = { vm.saveOcmApiKey(key) }, modifier = Modifier.height(38.dp)) {
                        Text("Ruaj", fontSize = 12.sp)
                    }
                }
            }
            Text(
                "Regjistri: ${state.stationNote.ifBlank { "OpenStreetMap / OCM / Fines Live" }}",
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://tosilabs.github.io/ev-balkan-web/"))) }
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// STATION DETAIL, LIST, WEATHER ALERTS & TERRAIN SHEETS
// ---------------------------------------------------------------------------
@Composable
private fun BoxScope.StationSheet(
    station: Station,
    state: MainUiState,
    vm: MainViewModel,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val isFav = station.id() in state.favoriteIds
    val hasActiveRoute = state.selectedRouteOption != null
    val isAlreadyStop = state.selectedRouteOption?.journey?.stops?.any { it.station.id() == station.id() } == true
    val op = remember(station) { matchOperator(station) }

    CompactSheet(
        title = station.name(),
        subtitle = buildString {
            if (station.along()) append("km ${station.progressKm().roundToInt()} · ")
            append(station.connectors())
            append(" · ")
            append(if (station.power() > 0) "deri ${station.power().roundToInt()} kW" else "kW ?")
            append(" · ")
            append(station.provider())
        },
        onClose = { vm.openStation(null) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = buildString {
                        if (station.along()) {
                            append(String.format(Locale.ROOT, "Në km %.1f të rrugës (%.0f m nga vija)", station.progressKm(), station.distanceKm() * 1000))
                        } else {
                            append(
                                state.stationTravel?.let { String.format(Locale.ROOT, "%.1f km · ~%.0f min", it.distanceKm, it.durationMin) }
                                    ?: if (state.stationTravelLoading) "Duke llogaritur…" else station.summary()
                            )
                        }
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (isFav) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    contentDescription = "Ruaj",
                    tint = if (isFav) EvAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp).clickable { vm.toggleFavorite(station) },
                )
            }
            if (station.hours().isNotBlank() || station.tariff().isNotBlank()) {
                Text(
                    text = listOfNotNull(
                        station.hours().ifBlank { null },
                        station.tariff().ifBlank { null },
                    ).joinToString(" · "),
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Primary in-app navigation choices (add to route vs replace route)
            if (hasActiveRoute) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            if (isAlreadyStop) vm.removeWaypointFromRoute(station.id())
                            else vm.addWaypointToRoute(station)
                        },
                        colors = if (isAlreadyStop) {
                            ButtonDefaults.buttonColors(containerColor = EvRed)
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1.25f).height(40.dp),
                    ) {
                        Icon(if (isAlreadyStop) Icons.Rounded.Remove else Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isAlreadyStop) "Hiq nga rruga" else "Shto në rrugë", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = { vm.navigateDirectlyToStation(station) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.weight(1f).height(40.dp),
                    ) {
                        Icon(Icons.Rounded.Navigation, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Zëvendëso", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            } else {
                Button(
                    onClick = { vm.navigateDirectlyToStation(station) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                ) {
                    Icon(Icons.Rounded.Navigation, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Navigo këtu (në app)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            // Secondary share/export options
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ndaj jashtë:", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                CompactChip("Waze", false) {
                    runCatching { Navigation.phone(context, al.udhembare.auto.NavigationTarget.WAZE, station.point()) }
                        .onFailure { onError(it.message ?: "Waze nuk është instaluar.") }
                }
                CompactChip("Google Maps", false) {
                    runCatching { Navigation.phone(context, al.udhembare.auto.NavigationTarget.GOOGLE_MAPS, station.point()) }
                        .onFailure { onError(it.message ?: "Google Maps nuk është instaluar.") }
                }
                if (op != null && op.website.isNotBlank()) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        op.name.substringBefore(" ·"),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(op.website))) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BoxScope.StationsListSheet(state: MainUiState, vm: MainViewModel) {
    val waypointIds = state.selectedRouteOption?.journey?.stops.orEmpty().map { it.station.id() }.toSet()
    CompactSheet(
        title = "Karikuesit (${state.stations.size})",
        subtitle = state.options.summary() + if (state.selectedRouteOption != null) " · sipas km në rrugë" else "",
        onClose = { vm.openPanel(MapPanel.NONE) },
    ) {
        if (state.stations.isEmpty()) {
            Text("Nuk u gjetën karikues me filtrat aktualë.", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                itemsIndexed(state.stations.take(160)) { idx, st ->
                    val isWp = st.id() in waypointIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isWp) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            )
                            .clickable { vm.openStation(st) }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(26.dp).clip(CircleShape).background(if (isWp) BrandNavy else powerTierColor(st.power())),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(if (isWp) "⚡" else "${idx + 1}", fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (st.along()) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(BrandBlue.copy(alpha = 0.16f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = "km ${st.progressKm().roundToInt()}",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = BrandBlue,
                                        )
                                    }
                                }
                                Text(st.name(), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                text = buildString {
                                    if (st.along()) append(String.format(Locale.ROOT, "%.0f m nga vija · ", st.distanceKm() * 1000))
                                    else append(String.format(Locale.ROOT, "%.1f km · ", st.distanceKm()))
                                    append(st.connectors())
                                    if (st.provider().isNotBlank() && st.provider() != "I panjohur") append(" · ${st.provider()}")
                                    if (isWp) append(" · Në rrugë")
                                },
                                fontSize = 10.8.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            if (st.power() > 0) "${st.power().roundToInt()} kW" else "—",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = powerTierColor(st.power()),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.WeatherAlertsSheet(state: MainUiState, vm: MainViewModel) {
    val w = state.weather
    CompactSheet(
        title = "Moti & Paralajmërime",
        subtitle = if (state.selectedRouteOption != null) "Kushtet gjatë rrugës së zgjedhur" else "Kushtet lokale",
        onClose = { vm.openPanel(MapPanel.NONE) },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (w == null || w.points.isEmpty()) {
                Text("Duke ngarkuar parashikimin…", fontSize = 12.sp)
            } else {
                if (w.advisories.isNotEmpty()) {
                    w.advisories.forEach { adv ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (adv.isHigh) Color(0xFFFEE2E2) else Color(0xFFFEF3C7))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("⚠", fontSize = 13.sp)
                            Text(adv.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF7C2D12))
                        }
                    }
                } else {
                    Text("Nuk ka paralajmërime moti (borë, ngricë, stuhi, mjegull).", fontSize = 12.sp, color = EvGreenDark, fontWeight = FontWeight.SemiBold)
                }
                val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                w.points.take(6).forEach { p ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("${p.icon} ${p.km.roundToInt()} km · ${timeFmt.format(Date(p.targetEpochMs))}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "${p.temperatureC?.roundToInt() ?: "—"}°C · ${p.conditionName}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            HorizontalDivider()
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Radari i reshjeve (RainViewer)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(state.radarStatus, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = state.radarEnabled, onCheckedChange = { vm.toggleRadar(it) })
            }
            if (state.radarEnabled && state.radarData != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { vm.toggleRadarPlay() }, modifier = Modifier.height(34.dp)) {
                        Text(if (state.radarPlaying) "Ndalo" else "Luaj", fontSize = 11.5.sp)
                    }
                    Slider(
                        value = state.radarFrameIndex.toFloat(),
                        onValueChange = { vm.setRadarFrame(it.roundToInt()) },
                        valueRange = 0f..(state.radarData.frames.lastIndex.coerceAtLeast(1)).toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                "Shënim: paralajmërimet bazohen në mot (Open-Meteo). Aksidentet live / trafiku i rrugës nuk ofrohen ende nga API falas.",
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BoxScope.TerrainSheet(state: MainUiState, vm: MainViewModel) {
    val opt = state.selectedRouteOption ?: return
    val terrain = opt.terrain ?: return
    CompactSheet(
        title = "Relievi i rrugës",
        subtitle = "↗ +${terrain.ascentM.roundToInt()} m · ↘ -${terrain.descentM.roundToInt()} m · ${opt.navRoute.totalKm.roundToInt()} km",
        onClose = { vm.openPanel(MapPanel.NONE) },
    ) {
        InteractiveTerrainChart(
            terrain = terrain,
            selectedIndex = state.terrainCursorIndex,
            onSelectIndex = { vm.setTerrainCursorIndex(it) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---------------------------------------------------------------------------
// REUSABLE COMPACT UI ATOMS
// ---------------------------------------------------------------------------
@Composable
private fun BoxScope.CompactSheet(
    title: String,
    subtitle: String,
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        shadowElevation = 14.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Mbyll", modifier = Modifier.size(18.dp))
                }
            }
            content()
        }
    }
}

@Composable
private fun FloatingPill(
    color: Color,
    contentColor: Color,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(99.dp),
        shadowElevation = 4.dp,
        color = color,
        contentColor = contentColor,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            content = content,
        )
    }
}

@Composable
private fun CompactMapButton(icon: ImageVector, desc: String, active: Boolean = false, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        shadowElevation = 4.dp,
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        modifier = Modifier.size(36.dp).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, desc, modifier = Modifier.size(18.dp), tint = if (active) Color.White else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun ModePill(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, modifier = Modifier.size(16.dp), tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun CompactChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun CompactInput(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Next,
    onDone: () -> Unit = {},
    trailing: @Composable (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp),
        trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
        keyboardActions = KeyboardActions(onSearch = { onDone() }, onDone = { onDone() }),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp),
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary, letterSpacing = 0.6.sp)
}

private fun formatMinutes(minutes: Double): String {
    val total = minutes.roundToInt().coerceAtLeast(1)
    return if (total >= 60) "${total / 60}h ${total % 60}m" else "${total}m"
}
