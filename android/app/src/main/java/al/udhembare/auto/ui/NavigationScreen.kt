package al.udhembare.auto.ui

import al.udhembare.auto.Geo
import al.udhembare.auto.Navigation
import al.udhembare.auto.NavigationTarget
import al.udhembare.auto.Station
import al.udhembare.auto.ev.AdaptivePlanner
import al.udhembare.auto.ev.EnergyModel
import al.udhembare.auto.ev.NavRoute
import al.udhembare.auto.ev.NavigationCore
import al.udhembare.auto.ev.RouteOption
import al.udhembare.auto.ev.VehicleProfile
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Full-screen calm 2D/3D navigation with Audi e-tron-style live reachability & automatic charger proposal. */
@SuppressLint("MissingPermission")
@Composable
fun InAppNavigationScreen(
    routeOption: RouteOption,
    filteredStations: List<Station> = routeOption.corridorStations,
    vehicle: VehicleProfile,
    liveSocPercent: Double = vehicle.socPercent,
    liveConsumptionKwhPer100Km: Double = vehicle.consumptionKwhPer100Km,
    telemetrySourceLabel: String = "Vlerësim",
    showElevationOverlay: Boolean = true,
    isDark: Boolean,
    voiceEnabledInitial: Boolean,
    onVoiceToggled: (Boolean) -> Unit,
    onLiveSocChanged: (Double) -> Unit = {},
    onLiveConsumptionChanged: (Double) -> Unit = {},
    onRerouteRequested: (Geo.Point) -> Unit,
    onAddWaypointToRoute: (Station) -> Unit = {},
    onNavigateToStation: (Station) -> Unit = {},
    onExit: () -> Unit,
    onStationSelected: (Station) -> Unit,
) {
    val context = LocalContext.current
    val route: NavRoute = routeOption.navRoute

    var currentPos by remember { mutableStateOf(route.line.first()) }
    var speedMps by remember { mutableDoubleStateOf(0.0) }
    var headingDeg by remember { mutableStateOf<Double?>(null) }
    var progressKm by remember { mutableDoubleStateOf(0.0) }
    var tilt3d by remember { mutableStateOf(false) }
    var followUser by remember { mutableStateOf(false) }
    var fitTick by remember { mutableIntStateOf(1) }
    var voiceEnabled by remember { mutableStateOf(voiceEnabledInitial) }
    var simulating by remember { mutableStateOf(false) }
    var simIndex by remember { mutableIntStateOf(0) }
    var lastSpokenTurnKey by remember { mutableStateOf("") }
    var lastRerouteMs by remember { mutableStateOf(0L) }
    var selectedStation by remember { mutableStateOf<Station?>(null) }

    // Android TextToSpeech (tries Albanian, falls back gracefully to default locale)
    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val sq = Locale("sq", "AL")
                val res = instance?.setLanguage(sq)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    instance?.setLanguage(Locale.getDefault())
                }
            }
        }
        instance
    }

    DisposableEffect(Unit) {
        onDispose {
            tts.stop()
            tts.shutdown()
        }
    }

    // Live GPS subscription
    DisposableEffect(context, simulating) {
        if (simulating) {
            onDispose {}
        } else {
            val hasPerm = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    currentPos = Geo.Point(loc.latitude, loc.longitude)
                    if (loc.hasSpeed()) speedMps = loc.speed.toDouble()
                    if (loc.hasBearing()) headingDeg = loc.bearing.toDouble()
                }
                @Deprecated("Unused") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            if (hasPerm) {
                runCatching {
                    if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 2f, listener, Looper.getMainLooper())
                    }
                    if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 5f, listener, Looper.getMainLooper())
                    }
                }
            }
            onDispose {
                runCatching { lm.removeUpdates(listener) }
            }
        }
    }

    // Optional Drive Simulation preview so user can test 3D nav & voice indoors!
    LaunchedEffect(simulating, route) {
        if (!simulating) return@LaunchedEffect
        val step = (route.line.size / 120).coerceAtLeast(1)
        while (simulating && simIndex < route.line.lastIndex) {
            val nextIdx = (simIndex + step).coerceAtMost(route.line.lastIndex)
            val prev = route.line[simIndex]
            val next = route.line[nextIdx]
            headingDeg = NavigationCore.courseDegrees(prev, next)
            speedMps = 22.0 // ~79 km/h preview
            currentPos = next
            simIndex = nextIdx
            delay(500L)
        }
        if (simIndex >= route.line.lastIndex) simulating = false
    }

    val navProgress = remember(currentPos, route) {
        NavigationCore.progress(route, currentPos, speedMps, headingDeg, progressKm)
    }

    LaunchedEffect(navProgress) {
        progressKm = navProgress.progressKm
        // Speak turn instruction approaching turn
        val turn = navProgress.nextTurn
        val key = "${turn.type}:${turn.atKm.toInt()}:${if (navProgress.distanceToTurnKm < 0.25) "now" else "soon"}"
        if (voiceEnabled && key != lastSpokenTurnKey && (navProgress.distanceToTurnKm < 0.8 || turn.type == "arrive")) {
            lastSpokenTurnKey = key
            val distSpoken = if (navProgress.distanceToTurnKm < 0.15) "" else "Pas ${NavigationCore.formatManeuverDistance(navProgress.distanceToTurnKm)}, "
            tts.speak(distSpoken + turn.instruction, TextToSpeech.QUEUE_FLUSH, null, key)
        }
        // Automatic off-route rerouting (debounced 15s)
        if (!simulating && navProgress.offRoute && System.currentTimeMillis() - lastRerouteMs > 15_000L) {
            lastRerouteMs = System.currentTimeMillis()
            onRerouteRequested(currentPos)
        }
    }

    val etaTime = remember(navProgress.remainingSeconds) {
        SimpleDateFormat("HH:mm", Locale.getDefault())
            .format(Date(System.currentTimeMillis() + (navProgress.remainingSeconds * 1000.0).toLong()))
    }
    val remainingMin = (navProgress.remainingSeconds / 60.0).toInt().coerceAtLeast(1)
    val reachability = remember(navProgress.progressKm, liveSocPercent, liveConsumptionKwhPer100Km, filteredStations, routeOption) {
        AdaptivePlanner.evaluate(
            progressKm = navProgress.progressKm,
            totalRouteKm = route.totalKm,
            journey = routeOption.journey,
            corridorStations = filteredStations.ifEmpty { routeOption.corridorStations },
            vehicle = vehicle,
            liveSocPercent = liveSocPercent,
            liveConsumptionKwhPer100Km = liveConsumptionKwhPer100Km,
            ambientTempC = routeOption.weather?.avgTempC,
        )
    }
    val estArrSoc = reachability.predictedArrivalSoc
    val camZoom = NavigationCore.cameraZoom(speedMps, navProgress.distanceToTurnKm)

    Box(modifier = Modifier.fillMaxSize()) {
        UdhembareMapView(
            center = currentPos,
            focusTick = 0,
            fitTick = fitTick,
            isDark = isDark,
            stations = filteredStations,
            routeOptions = listOf(routeOption),
            selectedRouteIndex = 0,
            hideUnselectedRoutes = true,
            showElevationOverlay = showElevationOverlay,
            activeJourney = routeOption.journey,
            userLocation = currentPos,
            navMode = true,
            navBearing = navProgress.bearingDeg,
            navZoom = camZoom,
            navTilt3d = tilt3d,
            followUser = followUser,
            onStationSelected = {
                selectedStation = it
                onStationSelected(it)
            },
            onUserDragged = { followUser = false },
            modifier = Modifier.fillMaxSize(),
        )

        // Top calm, high-contrast turn maneuver banner (Google Maps / Waze style)
        Surface(
            shape = RoundedCornerShape(22.dp),
            shadowElevation = 8.dp,
            color = Color(0xFF0A3A8A),
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(54.dp).background(Color.White.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(navProgress.nextTurn.icon, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = NavigationCore.formatManeuverDistance(navProgress.distanceToTurnKm),
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = navProgress.nextTurn.fullText,
                        color = Color.White.copy(alpha = 0.92f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Right floating quick controls (3D/2D, Voice, Simulate, Re-center)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NavCircleButton(
                onClick = {
                    voiceEnabled = !voiceEnabled
                    onVoiceToggled(voiceEnabled)
                },
                active = voiceEnabled,
            ) {
                Icon(
                    if (voiceEnabled) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                    contentDescription = "Zëri",
                    tint = if (voiceEnabled) Color.White else MaterialTheme.colorScheme.onSurface,
                )
            }
            NavCircleButton(
                onClick = {
                    val next = !tilt3d
                    tilt3d = next
                    if (next) followUser = true else { followUser = false; fitTick += 1 }
                },
                active = tilt3d,
            ) {
                Text(if (tilt3d) "3D" else "2D", fontWeight = FontWeight.Bold, color = if (tilt3d) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            }
            NavCircleButton(
                onClick = {
                    if (!simulating) {
                        simIndex = 0
                        simulating = true
                        followUser = true
                    } else {
                        simulating = false
                    }
                },
                active = simulating,
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Simulo vozitjen", tint = if (simulating) Color.White else MaterialTheme.colorScheme.onSurface)
            }
            if (!followUser) {
                NavCircleButton(onClick = { followUser = true }, active = true) {
                    Icon(Icons.Rounded.MyLocation, contentDescription = "Qendro", tint = Color.White)
                }
            }
        }

        // Audi e-tron-style Real-Time Reachability Alert & Replacement Charger Proposal!
        if (!reachability.reachable && selectedStation == null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                shadowElevation = 10.dp,
                color = Color(0xFFFEF2F2),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 10.dp, vertical = 126.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("⚠", fontSize = 18.sp)
                    Text(
                        text = reachability.message,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF991B1B),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    reachability.suggestedReplacement?.let { replacement ->
                        Button(
                            onClick = { onAddWaypointToRoute(replacement) },
                            colors = ButtonDefaults.buttonColors(containerColor = EvRed),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text("+ Shto", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Floating selected charger popup card (when tapping any pin directly on the route!)
        selectedStation?.let { st ->
            Surface(
                shape = RoundedCornerShape(18.dp),
                shadowElevation = 12.dp,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 10.dp, vertical = 126.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = (if (st.along()) "km ${st.progressKm().roundToInt()} · " else "") + st.name(),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(st.summary(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(onClick = { selectedStation = null }, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(34.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Mbyll", modifier = Modifier.size(16.dp))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { selectedStation = null; onAddWaypointToRoute(st) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1.15f).height(36.dp),
                        ) {
                            Text("+ Shto", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { selectedStation = null; onNavigateToStation(st) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).height(36.dp),
                        ) {
                            Icon(Icons.Rounded.Navigation, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Zëvendëso", fontSize = 11.sp, maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { runCatching { Navigation.phone(context, NavigationTarget.WAZE, st.point()) } },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(0.75f).height(36.dp),
                        ) { Text("Waze", fontSize = 11.sp, maxLines = 1) }
                    }
                }
            }
        }

        // Compact one-handed bottom driver HUD bar with live SoC% & consumption calibration
        Surface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            shadowElevation = 12.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = if (remainingMin >= 60) "${remainingMin / 60}h ${remainingMin % 60}m" else "$remainingMin min",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = EvGreenDark,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = String.format(Locale.ROOT, "%.0f km · %s", navProgress.remainingKm, etaTime),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "${(speedMps * 3.6).toInt()} km/h · Mbërrin ~${estArrSoc.roundToInt()}% · ⚡ ${filteredStations.size}",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = socColor(estArrSoc, vehicle.minReservePercent),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(
                            onClick = { runCatching { Navigation.phone(context, NavigationTarget.WAZE, routeOption.journey.destination) } },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(36.dp),
                        ) { Text("Waze", fontSize = 11.5.sp) }
                        FilledTonalButton(
                            onClick = onExit,
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = EvRed.copy(alpha = 0.14f), contentColor = EvRed),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.height(36.dp),
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Ndalo", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("Ndalo", fontSize = 11.5.sp)
                        }
                    }
                }
                // Compact live vehicle telemetry strip (manual +/- calibration or live OBD-II!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "$telemetrySourceLabel:",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TelemetryStepper(
                        label = "${liveSocPercent.roundToInt()}%",
                        onMinus = { onLiveSocChanged((liveSocPercent - 5.0).coerceAtLeast(5.0)) },
                        onPlus = { onLiveSocChanged((liveSocPercent + 5.0).coerceAtMost(100.0)) },
                    )
                    TelemetryStepper(
                        label = String.format(Locale.ROOT, "%.1f kWh/100", liveConsumptionKwhPer100Km),
                        onMinus = { onLiveConsumptionChanged((liveConsumptionKwhPer100Km - 1.0).coerceAtLeast(10.0)) },
                        onPlus = { onLiveConsumptionChanged((liveConsumptionKwhPer100Km + 1.0).coerceAtMost(45.0)) },
                    )
                }
                if (navProgress.arrived) {
                    Text("⚑ Mbërrite në destinacion!", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = EvGreenDark)
                }
            }
        }
    }
}

@Composable
private fun NavCircleButton(
    onClick: () -> Unit,
    active: Boolean,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = CircleShape,
        shadowElevation = 6.dp,
        color = if (active) BrandBlue else MaterialTheme.colorScheme.surface,
        modifier = Modifier.size(42.dp).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun TelemetryStepper(
    label: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    Row(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(99.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier.size(24.dp).background(MaterialTheme.colorScheme.surface, CircleShape).clickable(onClick = onMinus),
            contentAlignment = Alignment.Center,
        ) { Text("−", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Box(
            modifier = Modifier.size(24.dp).background(MaterialTheme.colorScheme.surface, CircleShape).clickable(onClick = onPlus),
            contentAlignment = Alignment.Center,
        ) { Text("+", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
    }
}
