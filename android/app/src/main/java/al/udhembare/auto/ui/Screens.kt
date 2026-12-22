package al.udhembare.auto.ui

import al.udhembare.auto.Navigation
import al.udhembare.auto.NavigationTarget
import al.udhembare.auto.Repository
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
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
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
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Terrain
import androidx.compose.material.icons.rounded.TripOrigin
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import java.util.Locale

private fun formatDuration(minutes: Double): String {
    val total = minutes.toInt().coerceAtLeast(0)
    val h = total / 60
    val m = total % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

private fun launchNav(context: Context, target: NavigationTarget, station: Station, onError: (String) -> Unit) {
    try {
        Navigation.phone(context, target, station.point())
    } catch (_: ActivityNotFoundException) {
        onError("${target.label} nuk është i instaluar. Zgjidh një aplikacion tjetër te 'Të ruajturat'.")
    } catch (_: SecurityException) {
        onError("Nuk u hap ${target.label}.")
    }
}

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

private fun shareStation(context: Context, station: Station) {
    val text = buildString {
        append(station.name())
        if (station.address().isNotBlank()) append("\n").append(station.address())
        append("\n").append(station.connectors())
        if (station.power() > 0) append(" · deri ${station.power().toInt()} kW")
        append("\nhttps://maps.google.com/?q=${station.point().lat()},${station.point().lon()}")
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, station.name())
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "Ndaj stacionin"))
}

// ============================================================
// 1. CALM, DRIVER-FIRST MAP + ROUTE ALTERNATIVES PICKER
// ============================================================

private enum class RouteSheetState { MINIMIZED, ALTERNATIVES, DETAILS }

@Composable
fun MapPlannerScreen(
    state: MainUiState,
    vm: MainViewModel,
    onRequestLocation: () -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val isDark = when (state.themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    var sheetMode by remember { mutableStateOf(RouteSheetState.ALTERNATIVES) }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-screen calm MapLibre GL map
        UdhembareMapView(
            center = state.mapCenter,
            focusTick = state.mapFocusTick,
            isDark = isDark,
            stations = state.stations,
            routeOptions = state.routeOptions,
            selectedRouteIndex = state.selectedRouteIndex,
            showElevationOverlay = state.elevationOverlay,
            activeJourney = state.activeJourney,
            userLocation = state.userLocation,
            onStationSelected = { vm.openStation(it) },
            onRouteOptionSelected = { vm.selectRouteOption(it) },
            modifier = Modifier.fillMaxSize(),
        )

        // When NOT in search overlay: single calm floating bar (Google Maps style!)
        if (!state.searchExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    shadowElevation = 6.dp,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clickable { vm.setSearchExpanded(true) },
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "Kërko", tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = state.destinationText.ifBlank { "Ku dëshiron të shkosh?" },
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (state.destinationText.isBlank()) FontWeight.Normal else FontWeight.SemiBold,
                            color = if (state.destinationText.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.loading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else if (state.routeOptions.isNotEmpty()) {
                            IconButton(onClick = vm::clearActiveJourney, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "Pastro rrugën", modifier = Modifier.size(18.dp))
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.clickable { vm.selectTab(ActiveTab.VEHICLE) },
                            ) {
                                Text(
                                    text = "${state.vehicle.socPercent.toInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Minimal right-side floating buttons (only Layers & My Location!)
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SmallCircleAction(onClick = { vm.setShowLayersSheet(true) }) {
                    Icon(Icons.Rounded.Layers, contentDescription = "Shtresat e hartës", modifier = Modifier.size(21.dp))
                }
                SmallCircleAction(onClick = onRequestLocation) {
                    if (state.locating) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.MyLocation, contentDescription = "Vendndodhja ime", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
                    }
                }
            }
        }

        // Focused Search Overlay (opens ONLY when tapping the single search bar!)
        if (state.searchExpanded) {
            SearchDestinationOverlay(
                state = state,
                vm = vm,
                onClose = { vm.setSearchExpanded(false) },
            )
        }

        // Bottom: Calm Quick Action Pill (idle) OR Google Maps-style Route Alternatives Picker!
        if (!state.searchExpanded) {
            val selectedOpt = state.selectedRouteOption
            if (selectedOpt == null) {
                // Idle calm floating action row (super clean for driving!)
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        shadowElevation = 6.dp,
                        color = if (state.fastOnlyQuick) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        modifier = Modifier.weight(1f).height(48.dp).clickable { vm.toggleFastOnlyQuick() },
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = if (state.fastOnlyQuick) Color.White else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "CCS 150+",
                                fontWeight = FontWeight.Bold,
                                color = if (state.fastOnlyQuick) Color.White else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        shadowElevation = 6.dp,
                        color = BrandBlue,
                        modifier = Modifier.weight(1f).height(48.dp).clickable { vm.setDrivingMode(true) },
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Vozitje", fontWeight = FontWeight.Bold, color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            } else {
                // 3-State Google Maps-style Route Panel: MINIMIZED -> ALTERNATIVES -> DETAILS
                val detailsExpanded = sheetMode == RouteSheetState.DETAILS
                if (sheetMode == RouteSheetState.MINIMIZED) {
                    // Ultra-compact calm pill keeping 90% of the map unobstructed!
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        shadowElevation = 8.dp,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 14.dp, vertical = 14.dp)
                            .clickable { sheetMode = RouteSheetState.ALTERNATIVES },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.ExpandLess, contentDescription = "Shfaq alternativat", tint = BrandBlue)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${selectedOpt.label} · ${formatDuration(selectedOpt.journey.totalMinutes)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = String.format(
                                        Locale.ROOT,
                                        "%.0f km · %d%% mbërr.",
                                        selectedOpt.journey.totalDistanceKm,
                                        selectedOpt.journey.arrivalSoc.toInt(),
                                    ) + if (selectedOpt.reserveViolated) " · ⚠️ rezervë" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selectedOpt.reserveViolated) EvRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            Button(
                                onClick = vm::startInAppNavigation,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.height(38.dp),
                            ) {
                                Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Nisu", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        shadowElevation = 12.dp,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .heightIn(max = if (detailsExpanded) 490.dp else 264.dp),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            // Header row with explicit Minimizo & expand buttons
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            sheetMode = if (detailsExpanded) RouteSheetState.ALTERNATIVES else RouteSheetState.DETAILS
                                        },
                                ) {
                                    Text(
                                        text = "${state.routeOptions.size} opcione rruge · ${selectedOpt.label}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "Prek rrugën në hartë ose kartë për të ndryshuar",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = { sheetMode = RouteSheetState.MINIMIZED },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Icon(Icons.Rounded.ExpandMore, contentDescription = "Minimizo panelin", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(2.dp))
                                    Text("Minimizo", style = MaterialTheme.typography.labelSmall)
                                }
                            }

                            // Horizontal Google Maps-style Alternative Route Cards!
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(state.routeOptions) { idx, opt ->
                                    RouteOptionCard(
                                        option = opt,
                                        selected = idx == state.selectedRouteIndex,
                                        minReserve = state.vehicle.minReservePercent,
                                        onClick = { vm.selectRouteOption(idx) },
                                    )
                                }
                            }

                            Spacer(Modifier.height(8.dp))

                            // Reserve violation warning (strict web-app safety parity!)
                            if (selectedOpt.reserveViolated) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(EvRed.copy(alpha = 0.14f))
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = EvRed, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Cenon rezervën (${state.vehicle.minReservePercent.toInt()}%). Zgjero korridorin ose rrit SoC.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EvRed,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                            }

                            // Weather hazard alert pill (if any!)
                            val advisories = selectedOpt.weather?.advisories.orEmpty()
                            if (advisories.isNotEmpty() && !detailsExpanded) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(EvAmber.copy(alpha = 0.14f))
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = EvAmber, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = advisories.joinToString(" · ") { it.label },
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                            }

                            // Primary CTA: In-App 3D Turn-by-Turn Navigation!
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = vm::startInAppNavigation,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                                    modifier = Modifier.weight(1.4f).height(46.dp),
                                ) {
                                    Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("NISU · 3D", fontWeight = FontWeight.Bold)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        sheetMode = if (detailsExpanded) RouteSheetState.ALTERNATIVES else RouteSheetState.DETAILS
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f).height(46.dp),
                                ) {
                                    Icon(Icons.Rounded.Terrain, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (detailsExpanded) "Mbyll" else "Lartësia & EV", maxLines = 1)
                                }
                            }

                            // Expanded Elevation Profile + Weather + ABRP Charging Stops Timeline
                            AnimatedVisibility(visible = detailsExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                // Combined Elevation + SoC% chart!
                                ElevationAndSocChart(
                                    journey = selectedOpt.journey,
                                    terrain = selectedOpt.terrain,
                                    minReservePercent = state.vehicle.minReservePercent,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                        .padding(12.dp),
                                )

                                // Route Weather strip
                                selectedOpt.weather?.let { w ->
                                    if (w.points.isNotEmpty()) {
                                        Column {
                                            Text(
                                                text = "Moti gjatë rrugës" + (w.avgTempC?.let { " · mes. ${it.toInt()}°C" } ?: ""),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                items(w.points) { wp ->
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = if (wp.advisories.isNotEmpty()) EvAmber.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                                    ) {
                                                        Column(
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                            horizontalAlignment = Alignment.CenterHorizontally,
                                                        ) {
                                                            Text("${wp.icon} ${wp.temperatureC?.toInt()?.let { "$it°" } ?: "?"}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                                            Text("${wp.km.toInt()} km", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Plan optimization mode selector
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PlanMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = state.planMode == mode,
                                            onClick = { vm.setPlanMode(mode) },
                                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                        )
                                    }
                                }

                                // Vertical charging stops timeline
                                JourneyTimeline(
                                    journey = selectedOpt.journey,
                                    minReserve = state.vehicle.minReservePercent,
                                    navTarget = state.navigationTarget,
                                    onOpenStop = { vm.openStation(it) },
                                    onNavigateStop = { launchNav(context, state.navigationTarget, it, onError) },
                                    onReplaceStop = { vm.excludeStopAndReplan(it.id()) },
                                )
                                Text(
                                    text = selectedOpt.note + " · Sinkronizuar me Android Auto",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
                }
            }
        }

        // Dedicated Calm Oversized Driving Mode Overlay
        if (state.drivingMode) {
            DrivingModeOverlay(
                state = state,
                vm = vm,
                onRequestLocation = onRequestLocation,
                onExit = { vm.setDrivingMode(false) },
                onError = onError,
            )
        }
    }
}

@Composable
private fun SmallCircleAction(onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        shape = CircleShape,
        shadowElevation = 5.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.size(44.dp).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun RouteOptionCard(
    option: RouteOption,
    selected: Boolean,
    minReserve: Double,
    onClick: () -> Unit,
) {
    val j = option.journey
    val border = if (selected) BorderStroke(2.dp, BrandBlue) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface
    Card(
        shape = RoundedCornerShape(16.dp),
        border = border,
        colors = CardDefaults.cardColors(containerColor = bg),
        modifier = Modifier.width(196.dp).clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(option.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (selected) BrandBlue else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    (if (option.reserveViolated) "⚠️ " else "") + "${j.arrivalSoc.toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (option.reserveViolated) EvRed else socColor(j.arrivalSoc, minReserve),
                )
            }
            Text(formatDuration(j.totalMinutes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
            Text(
                text = String.format(Locale.ROOT, "%.0f km · %d ndalesa", j.totalDistanceKm, j.stops.size) +
                    (option.terrain?.let { " · ↑${it.ascentM.toInt()}m" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(option.roadSummary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SearchDestinationOverlay(
    state: MainUiState,
    vm: MainViewModel,
    onClose: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Mbrapa")
                }
                Text("Zgjidh destinacionin", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RouteInputRow(
                        value = state.originText,
                        onValueChange = vm::updateOriginText,
                        placeholder = "Nisja (bosh = pozicioni im)",
                        icon = { Icon(Icons.Rounded.TripOrigin, contentDescription = null, tint = EvGreen, modifier = Modifier.size(18.dp)) },
                        onClear = if (state.originText.isNotEmpty()) { { vm.updateOriginText("") } } else null,
                    )
                    RouteInputRow(
                        value = state.destinationText,
                        onValueChange = vm::updateDestinationText,
                        placeholder = "Destinacioni (p.sh. Tiranë, Selanik)",
                        icon = { Icon(Icons.Rounded.Flag, contentDescription = null, tint = EvRed, modifier = Modifier.size(18.dp)) },
                        onClear = if (state.destinationText.isNotEmpty()) { { vm.updateDestinationText("") } } else null,
                    )
                }
                Spacer(Modifier.width(6.dp))
                FilledTonalIconButton(onClick = vm::swapEndpoints) {
                    Icon(Icons.Rounded.SwapVert, contentDescription = "Ndërro")
                }
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { vm.planJourney() },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("Shfaq opcionet e rrugës", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))

            val list = when {
                state.originSuggestions.isNotEmpty() -> state.originSuggestions to true
                state.destSuggestions.isNotEmpty() -> state.destSuggestions to false
                else -> EvRouteRepository.BALKAN_CITIES.take(10) to false
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    Text(
                        if (state.originSuggestions.isNotEmpty()) "Zgjidh nisjen" else "Qytete të shpejta",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                items(list.first) { place ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { if (list.second) vm.pickOrigin(place) else vm.pickDestination(place) }
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.EvStation, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(place.label(), style = MaterialTheme.typography.bodyLarge)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun DrivingModeOverlay(
    state: MainUiState,
    vm: MainViewModel,
    onRequestLocation: () -> Unit,
    onExit: () -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    var idx by remember { mutableIntStateOf(0) }
    val station = state.stations.getOrNull(idx.coerceIn(0, (state.stations.size - 1).coerceAtLeast(0)))

    Surface(
        color = Color(0xFF0A1424),
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Modaliteti i vozitjes", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                FilledTonalButton(onClick = onExit, shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Dil")
                    Spacer(Modifier.width(4.dp))
                    Text("Dil")
                }
            }

            // Oversized one-tap driving buttons
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigDriveTile("◎\nPranë meje", Color(0xFF1D4ED8), Modifier.weight(1f)) { onRequestLocation() }
                BigDriveTile("⚡\nCCS 150+", Color(0xFF7C3AED), Modifier.weight(1f)) {
                    if (!state.fastOnlyQuick) vm.toggleFastOnlyQuick()
                    idx = 0
                }
                BigDriveTile("➤\nNisu 3D", EvGreenDark, Modifier.weight(1f)) {
                    if (state.selectedRouteOption != null) vm.startInAppNavigation()
                    else { onExit(); vm.setSearchExpanded(true) }
                }
            }

            // Large single-station card pager
            if (station != null) {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF15243A)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "${idx + 1} / ${state.stations.size}",
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(station.name(), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        Text(station.summary(), color = Color(0xFF93C5FD), style = MaterialTheme.typography.titleMedium)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = { launchNav(context, state.navigationTarget, station, onError) },
                                colors = ButtonDefaults.buttonColors(containerColor = EvGreenDark),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.weight(1.4f).height(60.dp),
                            ) {
                                Text("Navigo · ${state.navigationTarget.label}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                            FilledTonalButton(
                                onClick = { if (state.stations.isNotEmpty()) idx = (idx + 1) % state.stations.size },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.weight(1f).height(60.dp),
                            ) {
                                Text("Tjetri", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null)
                            }
                        }
                    }
                }
            } else {
                Text("Asnjë stacion i ngarkuar ende.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun BigDriveTile(text: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = color,
        modifier = modifier.height(104.dp).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(8.dp)) {
            Text(text, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 22.sp)
        }
    }
}

@Composable
private fun RouteInputRow(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    icon: @Composable () -> Unit,
    onClear: (() -> Unit)?,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = icon,
        trailingIcon = if (onClear != null) {
            {
                IconButton(onClick = onClear, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Pastro", modifier = Modifier.size(16.dp))
                }
            }
        } else null,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun JourneyTimeline(
    journey: PlannedJourney,
    minReserve: Double,
    navTarget: NavigationTarget,
    onOpenStop: (Station) -> Unit,
    onNavigateStop: (Station) -> Unit,
    onReplaceStop: (Station) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        TimelineEndpointRow(EvGreen, "N", journey.originLabel, "Nisja · ${journey.startSoc.toInt()}% SoC · ${journey.vehicleName}")
        journey.legs.forEachIndexed { index, leg ->
            Row(modifier = Modifier.fillMaxWidth().padding(start = 13.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.width(3.dp).height(24.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(16.dp))
                Text(
                    String.format(Locale.ROOT, "%.0f km · %s · -%.1f kWh (%d%% → %d%%)", leg.distanceKm, formatDuration(leg.driveMinutes), leg.energyKwh, leg.startSoc.toInt(), leg.endSoc.toInt()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (index < journey.stops.size) {
                ChargingStopCard(index + 1, journey.stops[index], minReserve, navTarget.label,
                    onClick = { onOpenStop(journey.stops[index].station) },
                    onNavigate = { onNavigateStop(journey.stops[index].station) },
                    onReplace = { onReplaceStop(journey.stops[index].station) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        TimelineEndpointRow(
            socColor(journey.arrivalSoc, minReserve), "D", journey.destinationLabel,
            "Mbërrin me ${journey.arrivalSoc.toInt()}% SoC" + (journey.totalCost?.let { " · ~${it.formatted()}" } ?: ""),
        )
    }
}

@Composable
private fun TimelineEndpointRow(badgeColor: Color, badgeText: String, title: String, subtitle: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(30.dp).background(badgeColor, CircleShape), contentAlignment = Alignment.Center) {
            Text(badgeText, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChargingStopCard(
    number: Int,
    stop: PlannedStop,
    minReserve: Double,
    navLabel: String,
    onClick: () -> Unit,
    onNavigate: () -> Unit,
    onReplace: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(28.dp).background(BrandBlue, CircleShape), contentAlignment = Alignment.Center) {
                    Text("$number", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(stop.station.name(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${stop.connection.label} · ${stop.connection.powerKw.toInt()} kW · +${formatDuration(stop.chargeMinutes)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                Text("${stop.arrivalSoc.toInt()}% → ${stop.targetSoc.toInt()}%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = socColor(stop.arrivalSoc, minReserve))
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(String.format(Locale.ROOT, "+%.1f kWh", stop.gridEnergyKwh) + (stop.cost?.let { " · ~${it.formatted()}" } ?: ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onReplace, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("Zëvendëso", style = MaterialTheme.typography.labelSmall) }
                    FilledTonalButton(onClick = onNavigate, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                        Text(navLabel, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

// ============================================================
// 2. STATIONS LIST SCREEN
// ============================================================

@Composable
fun StationsScreen(state: MainUiState, vm: MainViewModel, onError: (String) -> Unit) {
    val context = LocalContext.current
    var visibleCount by remember { mutableIntStateOf(20) }
    val filtered = remember(state.stations, state.favoritesOnlyFilter, state.favoriteIds) {
        if (state.favoritesOnlyFilter) state.stations.filter { it.id() in state.favoriteIds } else state.stations
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Karikuesit", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("${filtered.size} stacione · ${state.stationNote.ifBlank { state.options.summary() }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row {
                    IconButton(onClick = { vm.loadNearby(state.mapCenter, focusMap = false) }) { Icon(Icons.Rounded.Refresh, contentDescription = "Rifresko") }
                    IconButton(onClick = { vm.setShowFilterSheet(true) }) { Icon(Icons.Rounded.FilterList, contentDescription = "Filtrat") }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = state.options.connector() == "Të dy" && state.options.minPowerKw() == 0.0, onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), 0.0, "Të dy"), false) }, label = { Text("Të gjithë") })
                FilterChip(selected = state.options.connector() == "CCS2" && state.options.minPowerKw() >= 150.0, onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), 150.0, "CCS2")) }, label = { Text("Ultra 150+ kW") })
                FilterChip(selected = state.options.connector() == "CCS2" && state.options.minPowerKw() == 50.0, onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), 50.0, "CCS2")) }, label = { Text("CCS2 50+ kW") })
                FilterChip(selected = state.options.connector() == "Type 2", onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), 0.0, "Type 2")) }, label = { Text("Type 2 AC") })
                FilterChip(selected = state.favoritesOnlyFilter, onClick = { vm.updateFilters(state.options, !state.favoritesOnlyFilter) }, label = { Text("Të preferuarat") })
            }
        }
        if (state.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (filtered.isEmpty() && !state.loading) {
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("Nuk u gjetën stacione me këta filtra.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(filtered.take(visibleCount), key = { _, s -> s.id() }) { idx, station ->
                    StationCard(idx + 1, station, station.id() in state.favoriteIds, state.navigationTarget.label,
                        onOpen = { vm.openStation(station) },
                        onToggleFavorite = { vm.toggleFavorite(station) },
                        onNavigate = { launchNav(context, state.navigationTarget, station, onError) },
                    )
                }
                if (filtered.size > visibleCount) {
                    item {
                        OutlinedButton(onClick = { visibleCount += 20 }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), shape = RoundedCornerShape(12.dp)) {
                            Text("Shfaq më shumë (${filtered.size - visibleCount} të mbetur)")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StationCard(number: Int, station: Station, isFavorite: Boolean, navLabel: String, onOpen: () -> Unit, onToggleFavorite: () -> Unit, onNavigate: () -> Unit) {
    val tierColor = powerTierColor(station.power())
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(42.dp).background(tierColor.copy(alpha = 0.14f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    Text(station.operatorInitials(), color = tierColor, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("$number. ${station.name()}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(station.address().ifBlank { station.provider() }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = "Favorit", tint = if (isFavorite) EvRed else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                BadgeChip(if (station.power() > 0) "${station.power().toInt()} kW · ${powerTierLabel(station.power())}" else "kW ?", tierColor)
                BadgeChip(station.connectors(), MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                Text(if (station.along()) String.format(Locale.ROOT, "%.0f km në rrugë", station.progressKm()) else String.format(Locale.ROOT, "%.1f km", station.distanceKm()), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(station.tariff().ifBlank { station.source() }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
                Button(onClick = onNavigate, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), modifier = Modifier.height(34.dp)) {
                    Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(navLabel, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun BadgeChip(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.12f)) {
        Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

// ============================================================
// 3. VEHICLE GARAGE SCREEN
// ============================================================

@Composable
fun VehicleScreen(state: MainUiState, vm: MainViewModel) {
    val v = state.vehicle
    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Vetura ime", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(v.brand.uppercase(Locale.ROOT), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f))
                        Text(v.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    HeroStat("SoC aktual", "${v.socPercent.toInt()}%")
                    HeroStat("Range mbi rez.", "${v.estimatedRangeKm(aboveReserve = true).toInt()} km")
                    HeroStat("Bateria", String.format(Locale.ROOT, "%.1f kWh", v.usableKwh))
                    HeroStat("Maks DC", "${v.maxDcKw.toInt()} kW")
                }
            }
        }
        Text("Modele të gatshme (EV)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(VehicleProfile.PRESETS, key = { it.id }) { preset ->
                FilterChip(selected = v.id == preset.id, onClick = { vm.updateVehicle(preset.copy(socPercent = v.socPercent, temperatureC = v.temperatureC)) }, label = { Text(preset.name, maxLines = 1) })
            }
        }
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            ChargingCurveChart(profile = v, modifier = Modifier.padding(14.dp))
        }
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SliderRow("Bateria aktuale (SoC)", "${v.socPercent.toInt()}%", v.socPercent.toFloat(), 10f..100f) { vm.updateVehicle(v.copy(socPercent = it.toDouble())) }
                SliderRow("Rezerva minimale", "${v.minReservePercent.toInt()}%", v.minReservePercent.toFloat(), 5f..40f) { vm.updateVehicle(v.copy(minReservePercent = it.toDouble())) }
                SliderRow("Konsumi referues", String.format(Locale.ROOT, "%.1f kWh/100km", v.consumptionKwhPer100Km), v.consumptionKwhPer100Km.toFloat(), 10f..35f) { vm.updateVehicle(v.copy(consumptionKwhPer100Km = it.toDouble())) }
                SliderRow("Fuqia max DC", "${v.maxDcKw.toInt()} kW", v.maxDcKw.toFloat(), 22f..350f) { vm.updateVehicle(v.copy(maxDcKw = it.toDouble())) }
                SliderRow("Fuqia max AC", "${v.maxAcKw.toInt()} kW", v.maxAcKw.toFloat(), 3f..22f) { vm.updateVehicle(v.copy(maxAcKw = it.toDouble())) }
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.78f))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

@Composable
private fun SliderRow(label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

// ============================================================
// 4. SAVED, CHARGER DATABASES & SETTINGS SCREEN
// ============================================================

@Composable
fun SavedScreen(state: MainUiState, vm: MainViewModel, onError: (String) -> Unit) {
    val context = LocalContext.current
    var ocmKeyDraft by remember(state.ocmApiKey) { mutableStateOf(state.ocmApiKey) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text("Të ruajturat & Burimet", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }

        // Pluggable Charger Databases Card (user request!)
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Bazat e të dhënave të karikuesve", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    ChargerSourceId.entries.forEach { src ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(src.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(src.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = src in state.enabledSources, onCheckedChange = { vm.toggleChargerSource(src, it) })
                        }
                    }
                    if (ChargerSourceId.OCM_LIVE in state.enabledSources) {
                        OutlinedTextField(
                            value = ocmKeyDraft,
                            onValueChange = { ocmKeyDraft = it },
                            label = { Text("Çelësi API i Open Charge Map (falas)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        )
                        FilledTonalButton(onClick = { vm.saveOcmApiKey(ocmKeyDraft) }, shape = RoundedCornerShape(10.dp)) {
                            Text("Ruaj çelësin OCM")
                        }
                    }
                }
            }
        }

        // Android Auto Sync Card
        item {
            Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        Spacer(Modifier.width(8.dp))
                        Text("Android Auto · Gati", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Plani aktiv: ${state.activeJourney?.compactSummary() ?: "asnjë"}\nTë preferuarat: ${state.favorites.size} · Filtrat: ${state.options.summary()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        // Navigator & Theme
        item {
            Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Aplikacioni rezervë i navigimit", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NavigationTarget.entries.forEach { target ->
                            FilterChip(selected = state.navigationTarget == target, onClick = { vm.setNavigationTarget(target) }, label = { Text(target.label) })
                        }
                    }
                    Text("Tema e ekranit", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(selected = state.themeMode == mode, onClick = { vm.setThemeMode(mode) }, label = { Text(mode.label) })
                        }
                    }
                }
            }
        }

        item { Text("Karikuesit e preferuar (${state.favorites.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        if (state.favorites.isEmpty()) {
            item { Text("Shtyp zemrën te çdo stacion për ta ruajtur dhe sinkronizuar me Android Auto.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            itemsIndexed(state.favorites, key = { _, s -> "fav-${s.id()}" }) { idx, station ->
                StationCard(idx + 1, station, true, state.navigationTarget.label,
                    onOpen = { vm.openStation(station) },
                    onToggleFavorite = { vm.toggleFavorite(station) },
                    onNavigate = { launchNav(context, state.navigationTarget, station, onError) },
                )
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Historiku", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (state.history.isNotEmpty()) IconButton(onClick = vm::clearHistory) { Icon(Icons.Rounded.DeleteOutline, contentDescription = "Pastro") }
            }
        }
        items(state.history) { entry ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().clickable { vm.loadHistoryEntry(entry) },
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("${entry.originLabel} → ${entry.destinationLabel}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${entry.mode.label} · ${entry.summary}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

// ============================================================
// 5. SHEETS: STATION DETAIL (with operator links!), FILTERS, LAYERS
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StationDetailSheet(
    station: Station,
    vehicle: VehicleProfile,
    isFavorite: Boolean,
    defaultNav: NavigationTarget,
    onToggleFavorite: () -> Unit,
    onDismiss: () -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val compat = remember(station, vehicle) { EnergyModel.compatiblePower(station, vehicle) }
    val tariff = remember(station) { EnergyModel.parseTariff(station.tariff()) }
    val operator = remember(station) { matchOperator(station) }
    var targetSoc by remember { mutableIntStateOf(80) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(48.dp).background(powerTierColor(station.power()).copy(alpha = 0.14f), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    Text(station.operatorInitials(), fontWeight = FontWeight.Bold, color = powerTierColor(station.power()))
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(station.name(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(station.provider(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = "Favorit", tint = if (isFavorite) EvRed else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { shareStation(context, station) }) {
                    Icon(Icons.Rounded.Share, contentDescription = "Ndaj")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BadgeChip(if (station.power() > 0) "${station.power().toInt()} kW · ${powerTierLabel(station.power())}" else "Fuqi ?", powerTierColor(station.power()))
                BadgeChip(station.connectors(), MaterialTheme.colorScheme.primary)
            }
            Text(station.details(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            // Direct Operator links (ported from dist/providers.json!)
            if (operator != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { openUrl(context, operator.website) }, shape = RoundedCornerShape(10.dp)) {
                        Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(operator.name.substringBefore(" ·"), style = MaterialTheme.typography.labelSmall)
                    }
                    if (operator.phone.isNotBlank()) {
                        OutlinedButton(onClick = { openUrl(context, "tel:${operator.phone}") }, shape = RoundedCornerShape(10.dp)) {
                            Icon(Icons.Rounded.Phone, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Telefono", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            if (compat != null) {
                val fromSoc = 20.0.coerceAtMost(targetSoc - 5.0).coerceAtLeast(5.0)
                val estMin = EnergyModel.chargingMinutes(vehicle, compat, fromSoc, targetSoc.toDouble())
                val gridKwh = vehicle.usableKwh * (targetSoc - fromSoc) / 100.0 / vehicle.efficiency
                val estCost = EnergyModel.sessionCost(tariff, gridKwh, estMin)
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = EvGreen, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Vlerësim karikimi (${vehicle.brand})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(60, 80, 90).forEach { pct ->
                                FilterChip(selected = targetSoc == pct, onClick = { targetSoc = pct }, label = { Text("Deri $pct%") })
                            }
                        }
                        Text("${fromSoc.toInt()}% → $targetSoc%: ~${formatDuration(estMin)} · ${String.format(Locale.ROOT, "%.1f kWh", gridKwh)}" + (estCost?.let { " · ~${it.formatted()}" } ?: ""), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NavigationTarget.entries.forEach { target ->
                    if (target == defaultNav) {
                        Button(onClick = { launchNav(context, target, station, onError) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text(target.label, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                    } else {
                        OutlinedButton(onClick = { launchNav(context, target, station, onError) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text(target.label, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayersSheet(
    themeMode: ThemeMode,
    elevationOverlay: Boolean,
    onToggleTheme: (ThemeMode) -> Unit,
    onToggleElevation: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Shtresat e hartës", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Ngjyros rrugën sipas pjerrësisë", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text("E kuqe = ngjitje · E gjelbër = rrafsh · Blu = zbritje", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = elevationOverlay, onCheckedChange = onToggleElevation)
            }
            Text("Pamja e hartës", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = themeMode == mode,
                        onClick = { onToggleTheme(mode) },
                        leadingIcon = {
                            if (mode == ThemeMode.DARK) Icon(Icons.Rounded.DarkMode, null, Modifier.size(16.dp))
                            else if (mode == ThemeMode.LIGHT) Icon(Icons.Rounded.LightMode, null, Modifier.size(16.dp))
                        },
                        label = { Text(mode.label) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(current: SearchOptions, favoritesOnly: Boolean, onApply: (SearchOptions, Boolean) -> Unit, onDismiss: () -> Unit) {
    var radius by remember { mutableStateOf(current.radiusKm().toFloat()) }
    var power by remember { mutableStateOf(current.minPowerKw().toFloat()) }
    var connector by remember { mutableStateOf(current.connector()) }
    var favOnly by remember { mutableStateOf(favoritesOnly) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Filtrat e karikuesve", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Të dy", "CCS2", "Type 2").forEach { c ->
                    FilterChip(selected = connector == c, onClick = { connector = c }, label = { Text(c) })
                }
            }
            SliderRow("Rrezja / korridori", String.format(Locale.ROOT, "%.1f km", radius), radius, 1f..100f) { radius = it }
            SliderRow("Fuqia minimale", "${power.toInt()} kW", power, 0f..300f) { power = it }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Vetëm të preferuarat", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = favOnly, onCheckedChange = { favOnly = it })
            }
            Button(
                onClick = { onApply(SearchOptions(radius.toDouble().coerceIn(0.3, 100.0), power.toDouble().coerceIn(0.0, 1000.0), connector), favOnly) },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) { Text("Apliko filtrat") }
        }
    }
}
