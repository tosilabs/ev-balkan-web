package al.udhembare.auto.ui

import al.udhembare.auto.Navigation
import al.udhembare.auto.NavigationTarget
import al.udhembare.auto.Repository
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import al.udhembare.auto.ev.CompatibleConnection
import al.udhembare.auto.ev.EnergyModel
import al.udhembare.auto.ev.EvRouteRepository
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.PlannedStop
import al.udhembare.auto.ev.ThemeMode
import al.udhembare.auto.ev.VehicleProfile
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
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
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.TripOrigin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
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
// 1. ABRP MAP + ROUTE PLANNER SCREEN
// ============================================================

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
    var sheetExpanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-screen MapLibre GL map
        UdhembareMapView(
            center = state.mapCenter,
            focusTick = state.mapFocusTick,
            isDark = isDark,
            stations = state.stations,
            journey = state.activeJourney,
            onStationSelected = { vm.openStation(it) },
            modifier = Modifier.fillMaxSize(),
        )

        // Top floating ABRP Route Input Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            RouteInputRow(
                                value = state.originText,
                                onValueChange = vm::updateOriginText,
                                placeholder = "Nisja (bosh = pozicioni im)",
                                icon = {
                                    Icon(
                                        Icons.Rounded.TripOrigin,
                                        contentDescription = "Nisja",
                                        tint = EvGreen,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClear = if (state.originText.isNotEmpty()) { { vm.updateOriginText("") } } else null,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            RouteInputRow(
                                value = state.destinationText,
                                onValueChange = vm::updateDestinationText,
                                placeholder = "Destinacioni (p.sh. Tiranë, Selanik)",
                                icon = {
                                    Icon(
                                        Icons.Rounded.Flag,
                                        contentDescription = "Destinacioni",
                                        tint = EvRed,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClear = if (state.destinationText.isNotEmpty()) { { vm.updateDestinationText("") } } else null,
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        FilledTonalIconButton(
                            onClick = vm::swapEndpoints,
                            modifier = Modifier.size(42.dp),
                        ) {
                            Icon(Icons.Rounded.SwapVert, contentDescription = "Ndërro nisjen dhe destinacionin")
                        }
                    }

                    // Inline autocomplete dropdowns (fixes sequential disambiguation bug!)
                    if (state.originSuggestions.isNotEmpty()) {
                        SuggestionDropdown(
                            places = state.originSuggestions,
                            onPick = vm::pickOrigin,
                        )
                    } else if (state.destSuggestions.isNotEmpty()) {
                        SuggestionDropdown(
                            places = state.destSuggestions,
                            onPick = vm::pickDestination,
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Vehicle & Plan mode bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.clickable { vm.selectTab(ActiveTab.VEHICLE) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "${state.vehicle.socPercent.toInt()}% · ${state.vehicle.brand}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }

                        PlanMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.planMode == mode,
                                onClick = { vm.setPlanMode(mode) },
                                label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { vm.planJourney() },
                            enabled = !state.loading,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(44.dp),
                        ) {
                            if (state.loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Icon(Icons.Rounded.Route, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (state.loading) "Duke llogaritur…" else "Planifiko udhëtimin")
                        }
                        if (state.activeJourney != null) {
                            IconButton(onClick = vm::clearActiveJourney) {
                                Icon(Icons.Rounded.Close, contentDescription = "Pastro planin")
                            }
                        }
                    }
                }
            }

            // Quick floating map controls row
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FloatingPillChip(
                        label = "CCS 150+",
                        selected = state.fastOnlyQuick,
                        onClick = vm::toggleFastOnlyQuick,
                    )
                    FloatingPillChip(
                        label = "Filtrat",
                        selected = false,
                        icon = { Icon(Icons.Rounded.FilterList, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        onClick = { vm.setShowFilterSheet(true) },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        shape = CircleShape,
                        shadowElevation = 4.dp,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(40.dp).clickable { vm.toggleThemeQuick() },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = "Ndërro temën",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        shadowElevation = 4.dp,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(40.dp).clickable { onRequestLocation() },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (state.locating) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.Rounded.MyLocation,
                                    contentDescription = "Vendndodhja ime",
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom ABRP Itinerary / Quick Routes Sheet
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            shadowElevation = 10.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .heightIn(max = if (sheetExpanded) 460.dp else 190.dp),
        ) {
            val journey = state.activeJourney
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                // Drag / expand handle bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { sheetExpanded = !sheetExpanded }
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (journey != null) "Plani ABRP · ${journey.mode.label}" else "Rrugë të shpejta",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Icon(
                        if (sheetExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                        contentDescription = if (sheetExpanded) "Zvogëlo" else "Zgjero",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (journey == null) {
                    Text(
                        text = "${state.stations.size} karikues të ngarkuar · Range i vlerësuar: ${state.vehicle.estimatedRangeKm(aboveReserve = true).toInt()} km mbi rezervë",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val routes = listOf(
                            Triple("Shkup → Tiranë", EvRouteRepository.BALKAN_CITIES[0], EvRouteRepository.BALKAN_CITIES[1]),
                            Triple("Shkup → Prishtinë", EvRouteRepository.BALKAN_CITIES[0], EvRouteRepository.BALKAN_CITIES[2]),
                            Triple("Tiranë → Prishtinë", EvRouteRepository.BALKAN_CITIES[1], EvRouteRepository.BALKAN_CITIES[2]),
                            Triple("Shkup → Selanik", EvRouteRepository.BALKAN_CITIES[0], EvRouteRepository.BALKAN_CITIES[16]),
                            Triple("Shkup → Beograd", EvRouteRepository.BALKAN_CITIES[0], EvRouteRepository.BALKAN_CITIES[21]),
                        )
                        items(routes) { (label, orig, dest) ->
                            FilledTonalButton(
                                onClick = {
                                    vm.useQuickRoute(orig, dest)
                                    sheetExpanded = true
                                },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text(label, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                } else {
                    // ABRP Trip Summary KPIs
                    JourneyKpiRow(journey, state.vehicle.minReservePercent)
                    AnimatedVisibility(visible = sheetExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            SocJourneyChart(
                                journey = journey,
                                minReservePercent = state.vehicle.minReservePercent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(12.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            JourneyTimeline(
                                journey = journey,
                                minReserve = state.vehicle.minReservePercent,
                                navTarget = state.navigationTarget,
                                onOpenStop = { vm.openStation(it) },
                                onNavigateStop = { launchNav(context, state.navigationTarget, it, onError) },
                                onReplaceStop = { vm.excludeStopAndReplan(it.id()) },
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = (if (journey.matrixEstimated) "Devijim i vlerësuar" else "Devijim rrugor OSRM") +
                                    " · ${journey.analyzedCandidates} stacione të analizuara · Sinkronizuar me Android Auto",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(16.dp))
                        }
                    }
                }
            }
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
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            focusedContainerColor = MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.fillMaxWidth().height(50.dp),
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun SuggestionDropdown(
    places: List<Repository.Place>,
    onPick: (Repository.Place) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) {
        Column(modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
            places.forEachIndexed { idx, place ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(place) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.EvStation,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        place.label(),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (idx < places.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun FloatingPillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 4.dp,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                icon()
                Spacer(Modifier.width(4.dp))
            }
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun JourneyKpiRow(journey: PlannedJourney, minReserve: Double) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        KpiTile(
            label = "Koha totale",
            value = formatDuration(journey.totalMinutes),
            sub = "${formatDuration(journey.totalChargeMinutes)} karik.",
            modifier = Modifier.weight(1f),
        )
        KpiTile(
            label = "Distanca",
            value = String.format(Locale.ROOT, "%.0f km", journey.totalDistanceKm),
            sub = "${journey.stops.size} ndalesa",
            modifier = Modifier.weight(1f),
        )
        KpiTile(
            label = "Mbërrin",
            value = "${journey.arrivalSoc.toInt()}%",
            sub = journey.totalCost?.formatted() ?: String.format(Locale.ROOT, "%.0f kWh", journey.totalEnergyUsedKwh),
            valueColor = socColor(journey.arrivalSoc, minReserve),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun KpiTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = valueColor)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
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
        // Start node
        TimelineEndpointRow(
            badgeColor = EvGreen,
            badgeText = "N",
            title = journey.originLabel,
            subtitle = "Nisja · ${journey.startSoc.toInt()}% SoC · ${journey.vehicleName}",
        )

        journey.legs.forEachIndexed { index, leg ->
            // Driving leg connector
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 13.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(26.dp)
                        .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)),
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = String.format(
                        Locale.ROOT,
                        "%.0f km · %s · -%.1f kWh (%d%% → %d%%)",
                        leg.distanceKm,
                        formatDuration(leg.driveMinutes),
                        leg.energyKwh,
                        leg.startSoc.toInt(),
                        leg.endSoc.toInt(),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (index < journey.stops.size) {
                val stop = journey.stops[index]
                ChargingStopCard(
                    number = index + 1,
                    stop = stop,
                    minReserve = minReserve,
                    navLabel = navTarget.label,
                    onClick = { onOpenStop(stop.station) },
                    onNavigate = { onNavigateStop(stop.station) },
                    onReplace = { onReplaceStop(stop.station) },
                )
            }
        }

        // Destination node
        Spacer(Modifier.height(4.dp))
        TimelineEndpointRow(
            badgeColor = socColor(journey.arrivalSoc, minReserve),
            badgeText = "D",
            title = journey.destinationLabel,
            subtitle = "Mbërrin me ${journey.arrivalSoc.toInt()}% SoC" +
                (journey.totalCost?.let { " · Kosto totale ~${it.formatted()}" } ?: ""),
        )
    }
}

@Composable
private fun TimelineEndpointRow(
    badgeColor: Color,
    badgeText: String,
    title: String,
    subtitle: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(30.dp).background(badgeColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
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
                Box(
                    modifier = Modifier.size(28.dp).background(BrandBlue, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$number", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stop.station.name(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${stop.connection.label} · ${stop.connection.powerKw.toInt()} kW · +${formatDuration(stop.chargeMinutes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = "${stop.arrivalSoc.toInt()}% → ${stop.targetSoc.toInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = socColor(stop.arrivalSoc, minReserve),
                )
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = String.format(Locale.ROOT, "+%.1f kWh", stop.gridEnergyKwh) +
                        (stop.cost?.let { " · ~${it.formatted()}" } ?: " · çmim i panjohur"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onReplace, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("Zëvendëso", style = MaterialTheme.typography.labelSmall)
                    }
                    FilledTonalButton(
                        onClick = onNavigate,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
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
fun StationsScreen(
    state: MainUiState,
    vm: MainViewModel,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    var visibleCount by remember { mutableIntStateOf(20) }
    val filtered = remember(state.stations, state.favoritesOnlyFilter, state.favoriteIds) {
        if (state.favoritesOnlyFilter) state.stations.filter { it.id() in state.favoriteIds } else state.stations
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Header
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Karikuesit", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "${filtered.size} stacione · ${state.options.summary()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row {
                    IconButton(onClick = { vm.loadNearby(state.mapCenter, focusMap = false) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Rifresko")
                    }
                    IconButton(onClick = { vm.setShowFilterSheet(true) }) {
                        Icon(Icons.Rounded.FilterList, contentDescription = "Filtrat")
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.options.connector() == "Të dy" && state.options.minPowerKw() == 0.0,
                    onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), 0.0, "Të dy"), false) },
                    label = { Text("Të gjithë") },
                )
                FilterChip(
                    selected = state.options.connector() == "CCS2" && state.options.minPowerKw() >= 150.0,
                    onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), 150.0, "CCS2")) },
                    label = { Text("Ultra 150+ kW") },
                )
                FilterChip(
                    selected = state.options.connector() == "CCS2" && state.options.minPowerKw() == 50.0,
                    onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), 50.0, "CCS2")) },
                    label = { Text("CCS2 50+ kW") },
                )
                FilterChip(
                    selected = state.options.connector() == "Type 2",
                    onClick = { vm.updateFilters(SearchOptions(state.options.radiusKm(), 0.0, "Type 2")) },
                    label = { Text("Type 2 AC") },
                )
                FilterChip(
                    selected = state.favoritesOnlyFilter,
                    onClick = { vm.updateFilters(state.options, !state.favoritesOnlyFilter) },
                    label = { Text("Të preferuarat") },
                )
            }
        }

        if (state.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (filtered.isEmpty() && !state.loading) {
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Nuk u gjetën stacione me këta filtra. Rrit rrezen ose çaktivizo filtrat.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(filtered.take(visibleCount), key = { _, s -> s.id() }) { idx, station ->
                    StationCard(
                        number = idx + 1,
                        station = station,
                        isFavorite = station.id() in state.favoriteIds,
                        navLabel = state.navigationTarget.label,
                        onOpen = { vm.openStation(station) },
                        onToggleFavorite = { vm.toggleFavorite(station) },
                        onNavigate = { launchNav(context, state.navigationTarget, station, onError) },
                    )
                }
                if (filtered.size > visibleCount) {
                    item {
                        OutlinedButton(
                            onClick = { visibleCount += 20 },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Shfaq më shumë (${filtered.size - visibleCount} të mbetur)")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StationCard(
    number: Int,
    station: Station,
    isFavorite: Boolean,
    navLabel: String,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onNavigate: () -> Unit,
) {
    val tierColor = powerTierColor(station.power())
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(42.dp).background(tierColor.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        station.operatorInitials(),
                        color = tierColor,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "$number. ${station.name()}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        station.address().ifBlank { station.provider() },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "Hiq nga të preferuarat" else "Shto te të preferuarat",
                        tint = if (isFavorite) EvRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BadgeChip(
                    text = if (station.power() > 0) "${station.power().toInt()} kW · ${powerTierLabel(station.power())}" else "kW ?",
                    color = tierColor,
                )
                BadgeChip(text = station.connectors(), color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (station.along()) {
                        String.format(Locale.ROOT, "%.0f km në rrugë", station.progressKm())
                    } else {
                        String.format(Locale.ROOT, "%.1f km", station.distanceKm())
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = station.tariff().ifBlank { "Status i pakonfirmuar · ${station.source()}" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                Button(
                    onClick = onNavigate,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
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
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

// ============================================================
// 3. VEHICLE GARAGE / ABRP PROFILE SCREEN
// ============================================================

@Composable
fun VehicleScreen(
    state: MainUiState,
    vm: MainViewModel,
) {
    val v = state.vehicle
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Vetura ime", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // Hero EV Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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

        // Presets picker (multi-brand!)
        Text("Modele të gatshme (EV)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(VehicleProfile.PRESETS, key = { it.id }) { preset ->
                FilterChip(
                    selected = v.id == preset.id,
                    onClick = { vm.updateVehicle(preset.copy(socPercent = v.socPercent, temperatureC = v.temperatureC)) },
                    label = { Text(preset.name, maxLines = 1) },
                )
            }
        }

        // Charging curve chart
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            ChargingCurveChart(profile = v, modifier = Modifier.padding(14.dp))
        }

        // Sliders card
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SliderRow("Bateria aktuale (SoC)", "${v.socPercent.toInt()}%", v.socPercent.toFloat(), 10f..100f) {
                    vm.updateVehicle(v.copy(socPercent = it.toDouble()))
                }
                SliderRow("Rezerva minimale në mbërritje", "${v.minReservePercent.toInt()}%", v.minReservePercent.toFloat(), 5f..40f) {
                    vm.updateVehicle(v.copy(minReservePercent = it.toDouble()))
                }
                SliderRow("Konsumi referues", String.format(Locale.ROOT, "%.1f kWh/100km", v.consumptionKwhPer100Km), v.consumptionKwhPer100Km.toFloat(), 10f..35f) {
                    vm.updateVehicle(v.copy(consumptionKwhPer100Km = it.toDouble()))
                }
                SliderRow("Fuqia maksimale DC", "${v.maxDcKw.toInt()} kW", v.maxDcKw.toFloat(), 22f..350f) {
                    vm.updateVehicle(v.copy(maxDcKw = it.toDouble()))
                }
                SliderRow("Fuqia maksimale AC", "${v.maxAcKw.toInt()} kW", v.maxAcKw.toFloat(), 3f..22f) {
                    vm.updateVehicle(v.copy(maxAcKw = it.toDouble()))
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                val tempEnabled = v.temperatureC != null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Korrigjim nga temperatura", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (tempEnabled) "Temperatura jashtë: ${v.temperatureC!!.toInt()} °C" else "I çaktivizuar (standard 20°C)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = tempEnabled,
                        onCheckedChange = { checked -> vm.updateVehicle(v.copy(temperatureC = if (checked) 5.0 else null)) },
                    )
                }
                if (tempEnabled) {
                    SliderRow("Temperatura", "${v.temperatureC!!.toInt()} °C", v.temperatureC.toFloat(), -15f..40f) {
                        vm.updateVehicle(v.copy(temperatureC = it.toDouble()))
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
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
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

// ============================================================
// 4. SAVED, HISTORY & ANDROID AUTO SETTINGS SCREEN
// ============================================================

@Composable
fun SavedScreen(
    state: MainUiState,
    vm: MainViewModel,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Të ruajturat & Cilësimet", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        // Android Auto Sync Status Card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Android Auto · Gati",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = buildString {
                            append("Plani aktiv: ")
                            append(state.activeJourney?.compactSummary() ?: "asnjë")
                            append("\nTë preferuarat në makinë: ${state.favorites.size}")
                            append("\nFiltrat: ${state.options.summary()}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        // Default Navigator & Theme
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Aplikacioni i navigimit", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NavigationTarget.entries.forEach { target ->
                            FilterChip(
                                selected = state.navigationTarget == target,
                                onClick = { vm.setNavigationTarget(target) },
                                label = { Text(target.label) },
                            )
                        }
                    }
                    Text("Tema e ekranit", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.themeMode == mode,
                                onClick = { vm.setThemeMode(mode) },
                                label = { Text(mode.label) },
                            )
                        }
                    }
                }
            }
        }

        // Favorites
        item {
            Text("Karikuesit e preferuar (${state.favorites.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (state.favorites.isEmpty()) {
            item {
                Text(
                    "Shtyp zemrën te çdo stacion për ta ruajtur këtu dhe për ta pasur direkt në Android Auto.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            itemsIndexed(state.favorites, key = { _, s -> "fav-${s.id()}" }) { idx, station ->
                StationCard(
                    number = idx + 1,
                    station = station,
                    isFavorite = true,
                    navLabel = state.navigationTarget.label,
                    onOpen = { vm.openStation(station) },
                    onToggleFavorite = { vm.toggleFavorite(station) },
                    onNavigate = { launchNav(context, state.navigationTarget, station, onError) },
                )
            }
        }

        // Trip History
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Historiku i udhëtimeve", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (state.history.isNotEmpty()) {
                    IconButton(onClick = vm::clearHistory) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Pastro historikun")
                    }
                }
            }
        }
        if (state.history.isEmpty()) {
            item {
                Text(
                    "Ende nuk ka udhëtime të planifikuara.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${entry.originLabel} → ${entry.destinationLabel}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${entry.mode.label} · ${entry.summary}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

// ============================================================
// 5. STATION DETAIL & FILTER MODAL SHEETS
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
    var targetSoc by remember { mutableIntStateOf(80) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(48.dp).background(powerTierColor(station.power()).copy(alpha = 0.14f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(station.operatorInitials(), fontWeight = FontWeight.Bold, color = powerTierColor(station.power()))
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(station.name(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(station.provider(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "Hiq" else "Ruaj",
                        tint = if (isFavorite) EvRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { shareStation(context, station) }) {
                    Icon(Icons.Rounded.Share, contentDescription = "Ndaj")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BadgeChip(
                    text = if (station.power() > 0) "${station.power().toInt()} kW · ${powerTierLabel(station.power())}" else "Fuqi e panjohur",
                    color = powerTierColor(station.power()),
                )
                BadgeChip(text = station.connectors(), color = MaterialTheme.colorScheme.primary)
            }

            Text(station.details(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            // Quick Charge Estimator (ABRP style)
            if (compat != null) {
                val fromSoc = 20.0.coerceAtMost(targetSoc - 5.0).coerceAtLeast(5.0)
                val estMin = EnergyModel.chargingMinutes(vehicle, compat, fromSoc, targetSoc.toDouble())
                val gridKwh = vehicle.usableKwh * (targetSoc - fromSoc) / 100.0 / vehicle.efficiency
                val estCost = EnergyModel.sessionCost(tariff, gridKwh, estMin)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = EvGreen, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Vlerësim karikimi (${vehicle.brand})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(60, 80, 90).forEach { pct ->
                                FilterChip(
                                    selected = targetSoc == pct,
                                    onClick = { targetSoc = pct },
                                    label = { Text("Deri $pct%") },
                                )
                            }
                        }
                        Text(
                            text = "${fromSoc.toInt()}% → $targetSoc%: ~${formatDuration(estMin)} · ${String.format(Locale.ROOT, "%.1f kWh", gridKwh)} · maks ${compat.powerKw.toInt()} kW" +
                                (estCost?.let { " · ~${it.formatted()}" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Navigation CTAs
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NavigationTarget.entries.forEach { target ->
                    if (target == defaultNav) {
                        Button(
                            onClick = { launchNav(context, target, station, onError) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        ) {
                            Text(target.label, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { launchNav(context, target, station, onError) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        ) {
                            Text(target.label, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(
    current: SearchOptions,
    favoritesOnly: Boolean,
    onApply: (SearchOptions, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var radius by remember { mutableStateOf(current.radiusKm().toFloat()) }
    var power by remember { mutableStateOf(current.minPowerKw().toFloat()) }
    var connector by remember { mutableStateOf(current.connector()) }
    var favOnly by remember { mutableStateOf(favoritesOnly) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Filtrat e karikuesve", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Lidhësi", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Të dy", "CCS2", "Type 2").forEach { c ->
                    FilterChip(selected = connector == c, onClick = { connector = c }, label = { Text(c) })
                }
            }
            SliderRow("Rrezja / korridori", String.format(Locale.ROOT, "%.1f km", radius), radius, 1f..100f) { radius = it }
            SliderRow("Fuqia minimale", "${power.toInt()} kW", power, 0f..300f) { power = it }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Vetëm të preferuarat", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = favOnly, onCheckedChange = { favOnly = it })
            }
            Button(
                onClick = { onApply(SearchOptions(radius.toDouble().coerceIn(0.3, 100.0), power.toDouble().coerceIn(0.0, 1000.0), connector), favOnly) },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("Apliko filtrat")
            }
        }
    }
}
