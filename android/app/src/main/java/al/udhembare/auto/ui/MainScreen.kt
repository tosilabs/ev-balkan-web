package al.udhembare.auto.ui

import al.udhembare.auto.Navigation
import al.udhembare.auto.NavigationTarget
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import al.udhembare.auto.ev.ChargerSourceId
import al.udhembare.auto.ev.EnergyModel
import al.udhembare.auto.ev.EvRouteRepository
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.PlannedStop
import al.udhembare.auto.ev.RouteOption
import al.udhembare.auto.ev.ThemeMode
import al.udhembare.auto.ev.VehicleProfile
import al.udhembare.auto.ev.matchOperator
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Terrain
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmtDur(minutes: Double): String {
    val total = minutes.toInt().coerceAtLeast(0)
    val h = total / 60
    val m = total % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

private fun fmtTime(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

private fun launchNav(context: Context, target: NavigationTarget, station: Station, onError: (String) -> Unit) {
    try {
        Navigation.phone(context, target, station.point())
    } catch (_: ActivityNotFoundException) {
        onError("${target.label} nuk është instaluar.")
    } catch (_: SecurityException) {
        onError("Nuk u hap ${target.label}.")
    }
}

private fun shareStation(context: Context, station: Station) {
    val text = buildString {
        append(station.name())
        if (station.address().isNotBlank()) append("\n").append(station.address())
        append("\n").append(station.connectors())
        if (station.power() > 0) append(" · deri ${station.power().toInt()} kW")
        append("\nhttps://maps.google.com/?q=${station.point().lat()},${station.point().lon()}")
    }
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, station.name())
        putExtra(Intent.EXTRA_TEXT, text)
    }, "Dërgo te Audi / Ndaj"))
}

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/**
 * Exact native Android mirror of Udhëmbarë v3.6.1 web app (dist/index.html + dist/minimal.css):
 * Topbar (brand + Kërko stacione + ⋯), grouped right map-tools (◎ / ▱),
 * bottom map-context (Nis 3D + Moti alert + Alternativat + Status),
 * and the exact 3-button dock: Filtrat | Udhëtimi | Karikuesit [N].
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
    val hasOpenSheet = state.openPanel != MapPanel.NONE
    val selectedOpt = state.selectedRouteOption
    val weatherPoints = state.weather?.points.orEmpty()
    val hazardPoints = state.weather?.hazardPoints().orEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        // === FULL-SCREEN INTERACTIVE MAPLIBRE MAP ===
        UdhembareMapView(
            center = state.mapCenter,
            focusTick = state.mapFocusTick,
            fitTick = state.fitTick,
            zoomDeltaTick = state.zoomDeltaTick,
            isDark = isDark,
            stations = state.stations,
            routeOptions = state.routeOptions,
            selectedRouteIndex = state.selectedRouteIndex,
            showElevationOverlay = state.elevationOverlay,
            activeJourney = state.activeJourney,
            weatherPins = weatherPoints,
            showWeatherPins = state.showWeatherPins,
            radarTileUrl = state.currentRadarTileUrl,
            radarOpacity = state.radarOpacity,
            terrainCursorPoint = state.terrainCursorPoint,
            pickMode = state.pickTarget != null,
            userLocation = state.userLocation,
            onStationSelected = { vm.openStation(it) },
            onRouteOptionSelected = { vm.selectRouteOption(it) },
            onWeatherPinSelected = { vm.pickWeatherPoint(it) },
            onMapPicked = { vm.onMapPicked(it) },
            modifier = Modifier.fillMaxSize(),
        )

        // === TOPBAR (exact minimal.css: brand icon + Kërko stacione + ⋯) ===
        if (!state.drivingMode) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Brand icon badge
                    Box(
                        modifier = Modifier.size(38.dp).background(BrandBlue, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = "Udhëmbarë", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    // Search launch pill
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.weight(1f).height(46.dp).clickable { vm.openPanel(MapPanel.SEARCH) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = state.destinationText.ifBlank { "Kërko stacione" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (state.destinationText.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    // More menu (⋯)
                    IconButton(onClick = { vm.openPanel(MapPanel.MENU) }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Rounded.MoreHoriz, contentDescription = "Më shumë mundësi", modifier = Modifier.size(26.dp))
                    }
                }
            }
        }

        // === RIGHT MAP TOOLS (exact minimal.css: grouped ◎ / ▱ — hidden when any panel is open!) ===
        if (!hasOpenSheet && !state.drivingMode) {
            Surface(
                shape = RoundedCornerShape(19.dp),
                shadowElevation = 5.dp,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 86.dp, end = 14.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier.size(48.dp).clickable { onRequestLocation() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.locating) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.MyLocation, contentDescription = "Vendndodhja ime", tint = BrandBlue, modifier = Modifier.size(23.dp))
                    }
                    HorizontalDivider(modifier = Modifier.width(34.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Box(
                        modifier = Modifier.size(48.dp).clickable { vm.openPanel(MapPanel.LAYERS) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Layers, contentDescription = "Harta dhe shtresat", tint = BrandBlue, modifier = Modifier.size(23.dp))
                    }
                }
            }

            // Live mini temperature pill (top-left under topbar, matching quick web glance!)
            val currentTemp = state.weather?.points?.firstOrNull()
            if (currentTemp != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = 4.dp,
                    color = if (currentTemp.advisories.isNotEmpty()) Color(0xFFFFF7E2) else MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, if (currentTemp.advisories.isNotEmpty()) Color(0xFFEBD7A4) else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 86.dp, start = 14.dp)
                        .clickable { vm.openPanel(MapPanel.WEATHER) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(currentTemp.icon, fontSize = 15.sp)
                        Text(
                            text = currentTemp.temperatureC?.let { "${Math.round(it)}°C" } ?: "Moti",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF152D46),
                        )
                    }
                }
            }
        }

        // === PICK ON MAP BANNER (#pick-hint) ===
        if (state.pickTarget != null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                shadowElevation = 8.dp,
                color = BrandBlue,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 90.dp, start = 20.dp, end = 20.dp)
                    .clickable { vm.cancelPickOnMap() },
            ) {
                Text(
                    text = when (state.pickTarget) {
                        "origin" -> "Prek hartën për nisjen · Anulo ×"
                        "destination" -> "Prek hartën për destinacionin · Anulo ×"
                        "travel" -> "Prek hartën për nisjen te stacioni · Anulo ×"
                        else -> "Prek hartën për vendin · Anulo ×"
                    },
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        // === BOTTOM STACK: map-context + exact 3-button dock (Filtrat | Udhëtimi | Karikuesit) ===
        if (!state.drivingMode && state.openPanel != MapPanel.STATION) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // map-context (auto-hidden when a sheet is open!)
                if (!hasOpenSheet) {
                    // Weather alert pill (exact web #route-weather-alert!)
                    if (hazardPoints.isNotEmpty()) {
                        val firstH = hazardPoints.first()
                        Surface(
                            shape = RoundedCornerShape(15.dp),
                            shadowElevation = 4.dp,
                            color = Color(0xFFFFF7E2),
                            border = BorderStroke(1.dp, Color(0xFFEBD7A4)),
                            modifier = Modifier.fillMaxWidth().clickable { vm.openPanel(MapPanel.WEATHER) },
                        ) {
                            Text(
                                text = "△ ${hazardPoints.size} pika me sinjale · ${firstH.km.toInt()} km · ${firstH.advisories.first().label}",
                                color = Color(0xFF71501B),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                    }

                    // Google Maps-style Route Alternatives picker (minimizable!)
                    if (selectedOpt != null) {
                        if (state.routeSheetMinimized) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                shadowElevation = 5.dp,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth().clickable { vm.setRouteSheetMinimized(false) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.ExpandLess, contentDescription = "Zgjero", tint = BrandBlue)
                                    Text(
                                        text = "${selectedOpt.label} · ${fmtDur(selectedOpt.journey.totalMinutes)} · ${selectedOpt.journey.totalDistanceKm.toInt()} km · ${selectedOpt.journey.arrivalSoc.toInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (selectedOpt.terrain != null) {
                                        TextButton(onClick = { vm.openPanel(MapPanel.TERRAIN) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                                            Text("⌁ Profili", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                shadowElevation = 6.dp,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "${state.routeOptions.size} opcione rruge · ${selectedOpt.label}",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (selectedOpt.terrain != null) {
                                                TextButton(onClick = { vm.openPanel(MapPanel.TERRAIN) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                                                    Text("⌁ Profili", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                            TextButton(onClick = { vm.setRouteSheetMinimized(true) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                                                Icon(Icons.Rounded.ExpandMore, contentDescription = "Minimizo", modifier = Modifier.size(16.dp))
                                                Text("Minimizo", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        itemsIndexed(state.routeOptions) { idx, opt ->
                                            RouteOptionChip(opt, idx == state.selectedRouteIndex, state.vehicle.minReservePercent) {
                                                vm.selectRouteOption(idx)
                                            }
                                        }
                                    }
                                    if (selectedOpt.reserveViolated) {
                                        Text(
                                            text = "⚠ Cenon rezervën (${state.vehicle.minReservePercent.toInt()}%). Zgjero korridorin ose rrit SoC.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = EvRed,
                                        )
                                    }
                                }
                            }
                        }

                        // Exact #navigate-route button!
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = vm::startInAppNavigation,
                                shape = RoundedCornerShape(15.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                                modifier = Modifier.weight(1f).height(46.dp),
                            ) {
                                Text("➤ Nis navigimin · 3D", fontWeight = FontWeight.Bold)
                            }
                            Surface(
                                shape = RoundedCornerShape(15.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.size(46.dp).clickable { vm.clearActiveRoute() },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Mbyll itinerarin", modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    } else {
                        // Status pill (#status — taps directly into Karikuesit!)
                        Surface(
                            shape = RoundedCornerShape(15.dp),
                            shadowElevation = 3.dp,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, if (state.statusIsError) EvRed.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth().clickable { vm.openPanel(MapPanel.RESULTS) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = state.statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (state.statusIsError) EvRed else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (state.loading) {
                                    Spacer(Modifier.width(8.dp))
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                }

                // === EXACT 3-BUTTON DOCK: Filtrat | Udhëtimi | Karikuesit [N] ===
                Surface(
                    shape = RoundedCornerShape(21.dp),
                    shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        DockButton(
                            text = "☷ Filtrat",
                            selected = state.openPanel == MapPanel.SEARCH,
                            primary = false,
                            modifier = Modifier.weight(1f),
                            onClick = { vm.openPanel(if (state.openPanel == MapPanel.SEARCH) MapPanel.NONE else MapPanel.SEARCH) },
                        )
                        DockButton(
                            text = "⚡ Udhëtimi",
                            selected = state.openPanel == MapPanel.JOURNEY,
                            primary = false,
                            modifier = Modifier.weight(1f),
                            onClick = { vm.openPanel(if (state.openPanel == MapPanel.JOURNEY) MapPanel.NONE else MapPanel.JOURNEY) },
                        )
                        DockButton(
                            text = "ϟ Karikuesit${if (state.stations.isNotEmpty()) " ${state.stations.size}" else ""}",
                            selected = state.openPanel == MapPanel.RESULTS,
                            primary = true,
                            modifier = Modifier.weight(1.35f),
                            onClick = { vm.openPanel(if (state.openPanel == MapPanel.RESULTS) MapPanel.NONE else MapPanel.RESULTS) },
                        )
                    }
                }
            }
        }

        // === ACTIVE BOTTOM SHEETS / DIALOGS (exact web panels!) ===
        val sheetBottomPad = 92.dp
        when (state.openPanel) {
            MapPanel.SEARCH -> SearchSheet(state, vm, bottomPad = sheetBottomPad)
            MapPanel.RESULTS -> ResultsSheet(state, vm, onError = onError, bottomPad = sheetBottomPad)
            MapPanel.JOURNEY -> JourneySheet(state, vm, onError = onError, bottomPad = sheetBottomPad)
            MapPanel.WEATHER -> WeatherSheet(state, vm, bottomPad = sheetBottomPad)
            MapPanel.TERRAIN -> TerrainSheet(state, vm, bottomPad = sheetBottomPad)
            MapPanel.STATION -> state.selectedStation?.let { StationSheet(it, state, vm, onRequestLocation, onError) }
            MapPanel.LAYERS -> LayersDialogOverlay(state, vm)
            MapPanel.MENU -> MenuDialogOverlay(state, vm)
            MapPanel.VEHICLE -> VehicleSheet(state, vm, bottomPad = sheetBottomPad)
            MapPanel.SAVED -> SavedListSheet(state, vm, onError = onError, bottomPad = sheetBottomPad)
            MapPanel.HISTORY -> HistorySheet(state, vm, bottomPad = sheetBottomPad)
            MapPanel.SOURCES -> SourcesSheet(state, vm, bottomPad = sheetBottomPad)
            MapPanel.NONE -> Unit
        }

        // === DRIVING MODE OVERLAY (#driving) ===
        if (state.drivingMode) {
            DrivingModeOverlay(state, vm, onRequestLocation, onExit = { vm.setDrivingMode(false) }, onError = onError)
        }
    }
}

@Composable
private fun DockButton(
    text: String,
    selected: Boolean,
    primary: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val bg = when {
        primary -> BrandBlue
        selected -> MaterialTheme.colorScheme.primaryContainer
        else -> Color.Transparent
    }
    val fg = when {
        primary -> Color.White
        selected -> BrandBlue
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = RoundedCornerShape(15.dp),
        color = bg,
        modifier = modifier.height(48.dp).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(text, color = fg, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RouteOptionChip(opt: RouteOption, selected: Boolean, minReserve: Double, onClick: () -> Unit) {
    val j = opt.journey
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) BrandBlue else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.width(178.dp).clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(opt.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (selected) BrandBlue else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    (if (opt.reserveViolated) "⚠ " else "") + "${j.arrivalSoc.toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (opt.reserveViolated) EvRed else socColor(j.arrivalSoc, minReserve),
                )
            }
            Text("${fmtDur(j.totalMinutes)} · ${j.totalDistanceKm.toInt()} km", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text(
                "${j.stops.size} ndalesa" + (opt.terrain?.let { " · ↑${it.ascentM.toInt()}m" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SheetFrame(
    eyebrow: String? = null,
    title: String,
    onClose: () -> Unit,
    bottomPad: androidx.compose.ui.unit.Dp,
    content: @Composable () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Surface(
            shape = RoundedCornerShape(topStart = 25.dp, topEnd = 25.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            shadowElevation = 12.dp,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(start = 10.dp, end = 10.dp, bottom = bottomPad)
                .heightIn(max = 520.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Box(modifier = Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(4.dp).background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)))
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (eyebrow != null) {
                            Text(eyebrow, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                        }
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.size(40.dp).clickable(onClick = onClose)) {
                        Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Close, contentDescription = "Mbyll") }
                    }
                }
                Spacer(Modifier.height(10.dp))
                content()
            }
        }
    }
}

// ============================================================
// #search-dialog — Exact 3-tab search: Pranë meje | Në rrugë | Një vend
// ============================================================
@Composable
private fun SearchSheet(state: MainUiState, vm: MainViewModel, bottomPad: androidx.compose.ui.unit.Dp) {
    SheetFrame(title = "Ku dëshiron të karikosh?", onClose = { vm.openPanel(MapPanel.NONE) }, bottomPad = bottomPad) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(SearchTab.NEAR to "Pranë meje", SearchTab.ROUTE to "Në rrugë", SearchTab.PLACE to "Një vend").forEach { (tab, label) ->
                    FilterChip(selected = state.searchTab == tab, onClick = { vm.setSearchTab(tab) }, label = { Text(label) }, modifier = Modifier.weight(1f))
                }
            }

            if (state.searchTab == SearchTab.ROUTE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = state.originText,
                        onValueChange = vm::updateOriginText,
                        label = { Text("Nga (bosh = GPS)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    )
                    IconButton(onClick = vm::swapEndpoints) { Icon(Icons.Rounded.SwapVert, contentDescription = "Ndërro") }
                }
                if (state.originSuggestions.isNotEmpty()) {
                    SuggestionList(state.originSuggestions, vm::pickOrigin)
                }
                OutlinedButton(onClick = { vm.startPickOnMap("origin") }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("⌖ Zgjidh nisjen në hartë")
                }
            }

            if (state.searchTab != SearchTab.NEAR) {
                OutlinedTextField(
                    value = state.destinationText,
                    onValueChange = vm::updateDestinationText,
                    label = { Text("Destinacioni (qytet / koordinata)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                if (state.destSuggestions.isNotEmpty()) {
                    SuggestionList(state.destSuggestions, vm::pickDestination)
                }
                OutlinedButton(
                    onClick = { vm.startPickOnMap(if (state.searchTab == SearchTab.ROUTE) "destination" else "place") },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("⌖ Zgjidh pikën në hartë") }
            }

            Text("Rrezja / largësia nga rruga: ${state.options.radiusKm()} km", style = MaterialTheme.typography.labelLarge)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.3, 1.0, 5.0, 10.0, 25.0, 50.0, 100.0).forEach { r ->
                    FilterChip(
                        selected = state.options.radiusKm() == r,
                        onClick = { vm.updateFilters(SearchOptions(r, state.options.minPowerKw(), state.options.connector())) },
                        label = { Text(if (r < 1) "${(r * 1000).toInt()} m" else "${r.toInt()} km") },
                    )
                }
            }

            Text("Fuqia minimale", style = MaterialTheme.typography.labelLarge)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.0, 22.0, 50.0, 100.0, 150.0).forEach { kw ->
                    FilterChip(
                        selected = state.options.minPowerKw() == kw,
                        onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), kw, state.options.connector())) },
                        label = { Text(if (kw == 0.0) "Çfarëdo" else "${kw.toInt()} kW+") },
                    )
                }
            }

            Text("Lidhësi", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Të dy", "CCS2", "Type 2").forEach { c ->
                    FilterChip(
                        selected = state.options.connector() == c,
                        onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), state.options.minPowerKw(), c)) },
                        label = { Text(c) },
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Vetëm 24/7", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = state.open24Only, onCheckedChange = vm::setOpen24Only)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Vetëm me status live (Fines)", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = state.activeOnly, onCheckedChange = vm::setActiveOnly)
            }

            Button(
                onClick = vm::runSearchFromDialog,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text(if (state.searchTab == SearchTab.ROUTE) "Shfaq rrugët dhe karikuesit ↗" else "Gjej karikues ↗", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SuggestionList(places: List<al.udhembare.auto.Repository.Place>, onPick: (al.udhembare.auto.Repository.Place) -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column {
            places.take(5).forEachIndexed { i, p ->
                Text(
                    p.label(),
                    modifier = Modifier.fillMaxWidth().clickable { onPick(p) }.padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (i < places.lastIndex && i < 4) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

// ============================================================
// #results-panel — Numbered list matching exact map pins!
// ============================================================
@Composable
private fun ResultsSheet(state: MainUiState, vm: MainViewModel, onError: (String) -> Unit, bottomPad: androidx.compose.ui.unit.Dp) {
    val context = LocalContext.current
    var visibleCount by remember { mutableIntStateOf(20) }
    SheetFrame(
        eyebrow = if (state.activeJourney != null) "NË RRUGË" else "KARIKUES NË HARTË",
        title = "${state.stations.size} karikues",
        onClose = { vm.openPanel(MapPanel.NONE) },
        bottomPad = bottomPad,
    ) {
        Text(state.stationNote.ifBlank { state.options.summary() }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        if (state.stations.isEmpty()) {
            Text("Nuk u gjetën karikues me këta filtra.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 24.dp))
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(state.stations.take(visibleCount), key = { _, s -> s.id() }) { idx, st ->
                    StationRowCard(idx + 1, st, st.id() in state.favoriteIds, state.navigationTarget.label,
                        onOpen = { vm.openStation(st) },
                        onToggleFav = { vm.toggleFavorite(st) },
                        onNav = { launchNav(context, state.navigationTarget, st, onError) },
                    )
                }
                if (state.stations.size > visibleCount) {
                    item {
                        OutlinedButton(onClick = { visibleCount += 20 }, modifier = Modifier.fillMaxWidth()) {
                            Text("Shfaq më shumë (${state.stations.size - visibleCount})")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StationRowCard(number: Int, s: Station, isFav: Boolean, navLabel: String, onOpen: () -> Unit, onToggleFav: () -> Unit, onNav: () -> Unit) {
    val tier = powerTierColor(s.power())
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(30.dp).background(tier, CircleShape), contentAlignment = Alignment.Center) {
                    Text("$number", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(s.name(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(s.summary(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onToggleFav) {
                    Icon(if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = "Favorit", tint = if (isFav) EvRed else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(s.tariff().ifBlank { if (s.hours().contains("Live:", true)) s.hours() else s.source() }, style = MaterialTheme.typography.labelSmall, color = if (s.hours().contains("Live:", true)) EvGreenDark else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = onNav, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                    Text(navLabel, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

// ============================================================
// #weather-panel — Exact Moti gjatë udhëtimit + RainViewer Radar!
// ============================================================
@Composable
private fun WeatherSheet(state: MainUiState, vm: MainViewModel, bottomPad: androidx.compose.ui.unit.Dp) {
    val w = state.weather
    SheetFrame(
        eyebrow = "NË RRUGË · PARASHIKIM",
        title = if (state.selectedRouteOption != null) "Moti gjatë udhëtimit" else "Moti pranë vendit",
        onClose = { vm.openPanel(MapPanel.NONE) },
        bottomPad = bottomPad,
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pikat në hartë", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(6.dp))
                    Switch(checked = state.showWeatherPins, onCheckedChange = vm::setShowWeatherPins)
                }
                FilledTonalButton(onClick = vm::refreshWeather, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Rifresko", style = MaterialTheme.typography.labelSmall)
                }
            }

            if (state.selectedRouteOption != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = state.weatherArrivalMode, onClick = { vm.setWeatherArrivalMode(true) }, label = { Text("Kur kalon në pikë") })
                    FilterChip(selected = !state.weatherArrivalMode, onClick = { vm.setWeatherArrivalMode(false) }, label = { Text("Ora e nisjes") })
                }
            }

            if (state.weatherLoading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Duke marrë parashikimin nga Open-Meteo…", style = MaterialTheme.typography.bodySmall)
                }
            } else if (w != null) {
                Text(
                    "${w.knownTempCount()}/${w.points.size} pika me temperaturë · ${w.hazardPoints().size} me sinjale · Open-Meteo",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                w.points.forEachIndexed { idx, p ->
                    val active = idx == state.selectedWeatherIndex
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = when {
                            p.advisories.any { it.isHigh } -> Color(0xFFFEE2E2)
                            p.advisories.isNotEmpty() -> Color(0xFFFFF7E2)
                            active -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.fillMaxWidth().clickable { vm.pickWeatherPoint(idx) },
                    ) {
                        Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p.icon, fontSize = 22.sp)
                                Spacer(Modifier.width(8.dp))
                                Text(p.temperatureC?.let { "${Math.round(it)}°" } ?: "—", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF152D46))
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(if (p.km == 0.0) "Nisja / vendi" else "${p.km.toInt()} km përgjatë rrugës", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF152D46))
                                    Text("${p.conditionName} · rreth ${fmtTime(p.targetEpochMs)}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF475569))
                                }
                            }
                            Text(
                                buildString {
                                    append("Reshje ${p.precipitationMm?.let { String.format(Locale.ROOT, "%.1f mm/h", it) } ?: "—"}")
                                    append(" · Mundësi ${p.probabilityPct?.let { "${it.toInt()}%" } ?: "—"}")
                                    append(" · Erë ${p.windKmh?.let { "${it.toInt()} km/h" } ?: "—"}")
                                    p.gustsStr().let { if (it.isNotEmpty()) append(" · $it") }
                                    if ((p.snowfallCm ?: 0.0) > 0) append(" · Borë ${String.format(Locale.ROOT, "%.1f cm/h", p.snowfallCm)}")
                                    if ((p.visibilityM ?: 99999.0) < 5000.0) append(" · Duksh. ${p.visibilityM!!.toInt()} m")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF475569),
                            )
                            p.advisories.forEach { adv ->
                                Text("△ ${adv.label}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (adv.isHigh) EvRed else Color(0xFF92400E))
                            }
                        }
                    }
                }
            }

            // === RainViewer precipitation radar section ===
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Radar i reshjeve (RainViewer)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(state.radarStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = state.radarEnabled, onCheckedChange = vm::toggleRadar)
            }
            if (state.radarEnabled && state.radarData != null) {
                val frameCount = state.radarData.frames.size
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = vm::toggleRadarPlay) {
                        Icon(if (state.radarPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Luaj radarin")
                    }
                    Slider(
                        value = state.radarFrameIndex.toFloat(),
                        onValueChange = { vm.setRadarFrame(it.toInt()) },
                        valueRange = 0f..(frameCount - 1).coerceAtLeast(1).toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text("Dukshmëria e radarit: ${(state.radarOpacity * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                Slider(value = state.radarOpacity, onValueChange = vm::setRadarOpacity, valueRange = 0.2f..0.9f)
            }
        }
    }
}

private fun al.udhembare.auto.ev.RouteWeatherPoint.gustsStr(): String =
    windGustsKmh?.let { "Rafale ${it.toInt()} km/h" }.orEmpty()

// ============================================================
// #terrain-panel — Exact Lartësia dhe terreni + live scrubber!
// ============================================================
@Composable
private fun TerrainSheet(state: MainUiState, vm: MainViewModel, bottomPad: androidx.compose.ui.unit.Dp) {
    val opt = state.selectedRouteOption
    val terrain = opt?.terrain
    SheetFrame(title = "Lartësia dhe terreni", onClose = { vm.openPanel(MapPanel.NONE) }, bottomPad = bottomPad) {
        if (terrain == null) {
            Text("Krijo një itinerar te 'Filtrat → Në rrugë' për të parë profilin e lartësisë.", style = MaterialTheme.typography.bodyMedium)
        } else {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = vm::startInAppNavigation, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("➤ Nis navigimin · 3D", fontWeight = FontWeight.Bold)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricBox("Ngjitje", "+${terrain.ascentM.toInt()} m", Modifier.weight(1f))
                    MetricBox("Zbritje", "-${terrain.descentM.toInt()} m", Modifier.weight(1f))
                    MetricBox("Maks", "${(terrain.maxM ?: 0.0).toInt()} m", Modifier.weight(1f))
                }
                InteractiveTerrainChart(
                    terrain = terrain,
                    selectedIndex = state.terrainCursorIndex,
                    onSelectIndex = vm::setTerrainCursorIndex,
                )
                Text(
                    "Lëviz treguesin më lart për të lëvizur pikën në hartë. Burimi: ${terrain.sources.joinToString(", ")}.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MetricBox(label: String, value: String, modifier: Modifier) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), modifier = modifier) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

// ============================================================
// #journey-panel — Exact Udhëtimi yt (ABRP multi-stop planner!)
// ============================================================
@Composable
private fun JourneySheet(state: MainUiState, vm: MainViewModel, onError: (String) -> Unit, bottomPad: androidx.compose.ui.unit.Dp) {
    val context = LocalContext.current
    val opt = state.selectedRouteOption
    SheetFrame(eyebrow = "NDALESA TË MENÇURA · ABRP", title = "Udhëtimi yt", onClose = { vm.openPanel(MapPanel.NONE) }, bottomPad = bottomPad) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { vm.openPanel(MapPanel.VEHICLE) }, modifier = Modifier.weight(1f)) {
                    Text("⚡ ${state.vehicle.brand} · ${state.vehicle.socPercent.toInt()}%", maxLines = 1)
                }
                OutlinedButton(onClick = { vm.setSearchTab(SearchTab.ROUTE); vm.openPanel(MapPanel.SEARCH) }) {
                    Text("Rruga")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PlanMode.entries.forEach { m ->
                    FilterChip(selected = state.planMode == m, onClick = { vm.setPlanMode(m) }, label = { Text(m.label, style = MaterialTheme.typography.labelSmall) })
                }
            }
            if (opt == null) {
                Text("Zgjidh një rrugë të shpejtë ose shkruaj destinacionin:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(
                    Triple("Shkup → Tiranë", EvRouteRepository.BALKAN_CITIES[0], EvRouteRepository.BALKAN_CITIES[1]),
                    Triple("Shkup → Prishtinë", EvRouteRepository.BALKAN_CITIES[0], EvRouteRepository.BALKAN_CITIES[2]),
                    Triple("Shkup → Selanik", EvRouteRepository.BALKAN_CITIES[0], EvRouteRepository.BALKAN_CITIES[16]),
                ).forEach { (label, orig, dest) ->
                    FilledTonalButton(onClick = { vm.useQuickRoute(orig, dest) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                }
            } else {
                ElevationAndSocChart(opt.journey, opt.terrain, state.vehicle.minReservePercent)
                JourneyTimeline(opt.journey, state.vehicle.minReservePercent, state.navigationTarget,
                    onOpenStop = { vm.openStation(it) },
                    onNavigateStop = { launchNav(context, state.navigationTarget, it, onError) },
                    onReplaceStop = { vm.excludeStopAndReplan(it.id()) },
                )
                Button(onClick = vm::startInAppNavigation, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) {
                    Text("➤ Nis navigimin · 3D", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ============================================================
// #station-panel — Exact Station Detail with OSRM travel time + operator links!
// ============================================================
@Composable
private fun StationSheet(station: Station, state: MainUiState, vm: MainViewModel, onRequestLocation: () -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val isFav = station.id() in state.favoriteIds
    val compat = remember(station, state.vehicle) { EnergyModel.compatiblePower(station, state.vehicle) }
    val tariff = remember(station) { EnergyModel.parseTariff(station.tariff()) }
    val op = remember(station) { matchOperator(station) }
    var targetSoc by remember { mutableIntStateOf(80) }

    Box(modifier = Modifier.fillMaxSize()) {
        Surface(
            shape = RoundedCornerShape(topStart = 27.dp, topEnd = 27.dp),
            shadowElevation = 14.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).heightIn(max = 560.dp),
        ) {
            Column(modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(44.dp).background(powerTierColor(station.power()).copy(alpha = 0.14f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                        Text(station.operatorInitials(), fontWeight = FontWeight.Bold, color = powerTierColor(station.power()))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(station.name(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(station.address().ifBlank { station.provider() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.toggleFavorite(station) }) {
                        Icon(if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = "Ruaj", tint = if (isFav) EvRed else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.openStation(null) }) { Icon(Icons.Rounded.Close, contentDescription = "Mbyll") }
                }

                // OSRM Drive Time card (#travel-card)
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        val travel = state.stationTravel
                        Text(
                            text = when {
                                state.stationTravelLoading -> "Duke llogaritur rrugën…"
                                travel != null -> String.format(Locale.ROOT, "%.1f km → %s", travel.distanceKm, fmtDur(travel.durationMin))
                                else -> "Largësia rrugore e padisponueshme"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text((travel?.originLabel ?: "OSRM") + " · pa trafik real-time", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onRequestLocation) { Text("◎ Nga GPS") }
                            TextButton(onClick = { vm.startPickOnMap("travel") }) { Text("⌖ Cakto nisjen") }
                        }
                    }
                }

                Text(station.details(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                if (op != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { openUrl(context, op.website) }) {
                            Icon(Icons.Rounded.Public, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(op.name.substringBefore(" ·"), style = MaterialTheme.typography.labelSmall)
                        }
                        if (op.phone.isNotBlank()) {
                            OutlinedButton(onClick = { openUrl(context, "tel:${op.phone}") }) {
                                Icon(Icons.Rounded.Phone, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Telefono", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                if (compat != null) {
                    val fromSoc = 20.0.coerceAtMost(targetSoc - 5.0).coerceAtLeast(5.0)
                    val estMin = EnergyModel.chargingMinutes(state.vehicle, compat, fromSoc, targetSoc.toDouble())
                    val gridKwh = state.vehicle.usableKwh * (targetSoc - fromSoc) / 100.0 / state.vehicle.efficiency
                    val cost = EnergyModel.sessionCost(tariff, gridKwh, estMin)
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.BatteryChargingFull, null, tint = EvGreen, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Kariko deri në % (${state.vehicle.brand})", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(60, 80, 90).forEach { pct -> FilterChip(selected = targetSoc == pct, onClick = { targetSoc = pct }, label = { Text("$pct%") }) }
                            }
                            Text("${fromSoc.toInt()}% → $targetSoc%: ~${fmtDur(estMin)} · ${String.format(Locale.ROOT, "%.1f kWh", gridKwh)}" + (cost?.let { " · ~${it.formatted()}" } ?: ""), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Button(onClick = { vm.openStation(null); vm.startInAppNavigation() }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(15.dp)) {
                    Text("Navigo në Udhëmbarë · 3D", fontWeight = FontWeight.Bold)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { shareStation(context, station) }, modifier = Modifier.weight(1.3f)) {
                        Icon(Icons.Rounded.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Dërgo te Audi ↗", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(onClick = { launchNav(context, NavigationTarget.WAZE, station, onError) }, modifier = Modifier.weight(1f)) {
                        Text("Waze ↗", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { launchNav(context, NavigationTarget.GOOGLE_MAPS, station, onError) }, modifier = Modifier.weight(1f)) { Text("Google Maps", style = MaterialTheme.typography.labelSmall) }
                    OutlinedButton(onClick = { launchNav(context, NavigationTarget.OSMAND, station, onError) }, modifier = Modifier.weight(1f)) { Text("OsmAnd", style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

// ============================================================
// #layers-dialog — Exact Harta & Shtresat dialog!
// ============================================================
@Composable
private fun LayersDialogOverlay(state: MainUiState, vm: MainViewModel) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable { vm.openPanel(MapPanel.NONE) }, contentAlignment = Alignment.BottomCenter) {
        Surface(
            shape = RoundedCornerShape(25.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().padding(14.dp).clickable(enabled = false) {},
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Harta", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { vm.openPanel(MapPanel.NONE) }) { Icon(Icons.Rounded.Close, contentDescription = "Mbyll") }
                }
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
                    Text("${state.options.radiusKm()} km · ${state.options.connector()} · ${state.options.minPowerKw().toInt()} kW+", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(10.dp))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { vm.openPanel(MapPanel.WEATHER) }, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Rounded.WbSunny, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Moti")
                    }
                    FilledTonalButton(onClick = { vm.openPanel(MapPanel.TERRAIN) }, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(15.dp)) {
                        Icon(Icons.Rounded.Terrain, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Profili")
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.fitFullView(); vm.openPanel(MapPanel.NONE) }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(15.dp)) { Text("⛶ Pamja e plotë", maxLines = 1) }
                    OutlinedButton(onClick = { vm.startPickOnMap("place") }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(15.dp)) { Text("⌖ Zgjidh në hartë", maxLines = 1) }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Ngjyros rrugën sipas pjerrësisë", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.elevationOverlay, onCheckedChange = vm::setElevationOverlay)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { vm.zoomBy(-1) }) { Text("−", fontSize = 20.sp) }
                    Text("Zmadhimi", style = MaterialTheme.typography.labelLarge)
                    FilledTonalButton(onClick = { vm.zoomBy(+1) }) { Text("+", fontSize = 20.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.themeMode == mode,
                            onClick = { vm.setThemeMode(mode) },
                            leadingIcon = {
                                if (mode == ThemeMode.DARK) Icon(Icons.Rounded.DarkMode, null, Modifier.size(15.dp))
                                else if (mode == ThemeMode.LIGHT) Icon(Icons.Rounded.LightMode, null, Modifier.size(15.dp))
                            },
                            label = { Text(mode.label) },
                        )
                    }
                }
                // EAFO/AFIR color legend
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LegendDot(EvAmber, "Ngadaltë")
                    LegendDot(EvGreen, "Mesatar")
                    LegendDot(BrandBlue, "Shpejtë")
                    LegendDot(EvPurple, "Ultra 150+")
                    LegendDot(Color(0xFF64748B), "Pa të dhëna")
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ============================================================
// #menu-dialog — Exact Mundësitë e tua!
// ============================================================
@Composable
private fun MenuDialogOverlay(state: MainUiState, vm: MainViewModel) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable { vm.openPanel(MapPanel.NONE) }, contentAlignment = Alignment.BottomCenter) {
        Surface(
            shape = RoundedCornerShape(25.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().padding(14.dp).clickable(enabled = false) {},
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("UDHËMBARË", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                        Text("Mundësitë e tua", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = { vm.openPanel(MapPanel.NONE) }) { Icon(Icons.Rounded.Close, contentDescription = "Mbyll") }
                }
                MenuActionRow(Icons.Rounded.FavoriteBorder, "Të ruajturat (${state.favorites.size})") { vm.openPanel(MapPanel.SAVED) }
                MenuActionRow(Icons.Rounded.DirectionsCar, "Modaliteti i vozitjes · Hartë e qetë", highlight = true) { vm.setDrivingMode(true) }
                MenuActionRow(Icons.Rounded.History, "Historiku i kërkimeve") { vm.openPanel(MapPanel.HISTORY) }
                MenuActionRow(Icons.Rounded.Bolt, "Profili i veturës (${state.vehicle.brand} · ${state.vehicle.socPercent.toInt()}%)") { vm.openPanel(MapPanel.VEHICLE) }
                MenuActionRow(Icons.Rounded.Storage, "Burimet e stacioneve (bazat e të dhënave)") { vm.openPanel(MapPanel.SOURCES) }
            }
        }
    }
}

@Composable
private fun MenuActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, highlight: Boolean = false, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (highlight) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = if (highlight) BrandBlue else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(label, fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium, color = if (highlight) BrandBlue else MaterialTheme.colorScheme.onSurface)
        }
    }
}

// ============================================================
// Secondary sheets: Vehicle, Saved, History, Sources, Driving Mode
// ============================================================
@Composable
private fun VehicleSheet(state: MainUiState, vm: MainViewModel, bottomPad: androidx.compose.ui.unit.Dp) {
    val v = state.vehicle
    SheetFrame(eyebrow = "PROFILI I VETURËS", title = v.name, onClose = { vm.openPanel(MapPanel.NONE) }, bottomPad = bottomPad) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(VehicleProfile.PRESETS, key = { it.id }) { p ->
                    FilterChip(selected = v.id == p.id, onClick = { vm.updateVehicle(p.copy(socPercent = v.socPercent)) }, label = { Text(p.name, maxLines = 1) })
                }
            }
            Text("Range mbi rezervë: ${v.estimatedRangeKm(true).toInt()} km · ${v.usableKwh} kWh · maks ${v.maxDcKw.toInt()} kW DC", style = MaterialTheme.typography.labelLarge, color = BrandBlue)
            ChargingCurveChart(v)
            LabeledSlider("Bateria aktuale (SoC)", "${v.socPercent.toInt()}%", v.socPercent.toFloat(), 10f..100f) { vm.updateVehicle(v.copy(socPercent = it.toDouble())) }
            LabeledSlider("Rezerva minimale", "${v.minReservePercent.toInt()}%", v.minReservePercent.toFloat(), 5f..40f) { vm.updateVehicle(v.copy(minReservePercent = it.toDouble())) }
            LabeledSlider("Konsumi (kWh/100km)", String.format(Locale.ROOT, "%.1f", v.consumptionKwhPer100Km), v.consumptionKwhPer100Km.toFloat(), 10f..35f) { vm.updateVehicle(v.copy(consumptionKwhPer100Km = it.toDouble())) }
            LabeledSlider("Fuqia max DC", "${v.maxDcKw.toInt()} kW", v.maxDcKw.toFloat(), 22f..350f) { vm.updateVehicle(v.copy(maxDcKw = it.toDouble())) }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, valText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(valText, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = BrandBlue)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SavedListSheet(state: MainUiState, vm: MainViewModel, onError: (String) -> Unit, bottomPad: androidx.compose.ui.unit.Dp) {
    val context = LocalContext.current
    SheetFrame(title = "Të ruajturat (${state.favorites.size})", onClose = { vm.openPanel(MapPanel.NONE) }, bottomPad = bottomPad) {
        if (state.favorites.isEmpty()) Text("Shtyp zemrën te çdo karikues për ta ruajtur këtu dhe në Android Auto.", style = MaterialTheme.typography.bodyMedium)
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(state.favorites, key = { _, s -> s.id() }) { idx, s ->
                StationRowCard(idx + 1, s, true, state.navigationTarget.label, { vm.openStation(s) }, { vm.toggleFavorite(s) }, { launchNav(context, state.navigationTarget, s, onError) })
            }
        }
    }
}

@Composable
private fun HistorySheet(state: MainUiState, vm: MainViewModel, bottomPad: androidx.compose.ui.unit.Dp) {
    SheetFrame(title = "Historiku i kërkimeve", onClose = { vm.openPanel(MapPanel.NONE) }, bottomPad = bottomPad) {
        if (state.history.isEmpty()) Text("Nuk ka ende itinerare të ruajtura.", style = MaterialTheme.typography.bodyMedium)
        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.history) { h ->
                    Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable { vm.loadHistoryEntry(h) }) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("${h.originLabel} → ${h.destinationLabel}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${h.mode.label} · ${h.summary}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            OutlinedButton(onClick = vm::clearHistory, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Fshi historikun")
            }
        }
    }
}

@Composable
private fun SourcesSheet(state: MainUiState, vm: MainViewModel, bottomPad: androidx.compose.ui.unit.Dp) {
    var ocmKey by remember(state.ocmApiKey) { mutableStateOf(state.ocmApiKey) }
    SheetFrame(title = "Burimet e stacioneve", onClose = { vm.openPanel(MapPanel.NONE) }, bottomPad = bottomPad) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChargerSourceId.entries.forEach { src ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(src.title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text(src.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = src in state.enabledSources, onCheckedChange = { vm.toggleChargerSource(src, it) })
                }
            }
            if (ChargerSourceId.OCM_LIVE in state.enabledSources) {
                OutlinedTextField(value = ocmKey, onValueChange = { ocmKey = it }, label = { Text("Çelësi falas Open Charge Map") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FilledTonalButton(onClick = { vm.saveOcmApiKey(ocmKey) }) { Text("Ruaj çelësin OCM") }
            }
            Text("Android Auto · ${state.favorites.size} të preferuara · ${state.activeJourney?.compactSummary() ?: "pa plan aktiv"}", style = MaterialTheme.typography.labelSmall, color = EvGreenDark)
        }
    }
}

@Composable
private fun JourneyTimeline(journey: PlannedJourney, minReserve: Double, navTarget: NavigationTarget, onOpenStop: (Station) -> Unit, onNavigateStop: (Station) -> Unit, onReplaceStop: (Station) -> Unit) {
    Column {
        journey.legs.forEachIndexed { i, leg ->
            Text(String.format(Locale.ROOT, "↳ %.0f km · %s · %d%% → %d%%", leg.distanceKm, fmtDur(leg.driveMinutes), leg.startSoc.toInt(), leg.endSoc.toInt()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
            if (i < journey.stops.size) {
                val st: PlannedStop = journey.stops[i]
                Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)), modifier = Modifier.fillMaxWidth().clickable { onOpenStop(st.station) }) {
                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(26.dp).background(BrandBlue, CircleShape), contentAlignment = Alignment.Center) { Text("${i + 1}", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(st.station.name(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${st.arrivalSoc.toInt()}% → ${st.targetSoc.toInt()}% · +${fmtDur(st.chargeMinutes)} · ${st.connection.powerKw.toInt()} kW", style = MaterialTheme.typography.labelSmall, color = socColor(st.arrivalSoc, minReserve))
                        }
                        TextButton(onClick = { onReplaceStop(st.station) }) { Text("Zëvendëso", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(onClick = { onNavigateStop(st.station) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) { Text(navTarget.label, style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrivingModeOverlay(state: MainUiState, vm: MainViewModel, onRequestLocation: () -> Unit, onExit: () -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    var idx by remember { mutableIntStateOf(0) }
    val station = state.stations.getOrNull(idx.coerceIn(0, (state.stations.size - 1).coerceAtLeast(0)))
    Surface(color = Color(0xFF0A1424), modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Udhëmbarë", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Modaliteti i vozitjes", color = Color(0xFF93C5FD), style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(onClick = onExit) { Text("Dil ×") }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DriveChip("◎ Pranë meje", BrandBlue, Modifier.weight(1f)) { onRequestLocation() }
                DriveChip("ϟ CCS i shpejtë", EvPurple, Modifier.weight(1f)) { vm.updateFilters(SearchOptions(15.0, 150.0, "CCS2")); vm.loadNearby(state.userLocation ?: state.mapCenter); idx = 0 }
                DriveChip("↝ Në rrugë", EvGreenDark, Modifier.weight(1f)) { onExit(); vm.setSearchTab(SearchTab.ROUTE); vm.openPanel(MapPanel.SEARCH) }
            }
            if (station != null) {
                Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF15243A)), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${station.connectors()} · ${station.power().toInt()} kW   (${idx + 1} / ${state.stations.size})", color = Color(0xFF93C5FD), style = MaterialTheme.typography.labelLarge)
                        Text(station.name(), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        Text(station.summary(), color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyLarge)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { if (state.selectedRouteOption != null) vm.startInAppNavigation() else launchNav(context, state.navigationTarget, station, onError) }, colors = ButtonDefaults.buttonColors(containerColor = EvGreenDark), modifier = Modifier.weight(1.4f).height(58.dp), shape = RoundedCornerShape(16.dp)) {
                                Text("Nisu · 3D ➤", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                            FilledTonalButton(onClick = { if (state.stations.isNotEmpty()) idx = (idx + 1) % state.stations.size }, modifier = Modifier.weight(1f).height(58.dp), shape = RoundedCornerShape(16.dp)) {
                                Text("Tjetri", fontSize = 17.sp); Icon(Icons.AutoMirrored.Rounded.ArrowForward, null)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { shareStation(context, station) }, modifier = Modifier.weight(1f)) { Text("Dërgo te Audi ↗", color = Color.White) }
                            OutlinedButton(onClick = { launchNav(context, NavigationTarget.WAZE, station, onError) }, modifier = Modifier.weight(1f)) { Text("Waze ↗", color = Color.White) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DriveChip(text: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = color, modifier = modifier.height(74.dp).clickable(onClick = onClick)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
            Text(text, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
        }
    }
}
