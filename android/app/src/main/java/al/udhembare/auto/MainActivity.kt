package al.udhembare.auto

import al.udhembare.auto.ev.ThemeMode
import al.udhembare.auto.ui.InAppNavigationScreen
import al.udhembare.auto.ui.MainViewModel
import al.udhembare.auto.ui.UdhembareMainScreen
import al.udhembare.auto.ui.UdhembareTheme
import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Native Android companion faithfully mirroring Udhëmbarë v3.6.1 main display + Android Auto. */
class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            val snackbars = remember { SnackbarHostState() }

            val locationLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { result ->
                if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                    result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                ) {
                    vm.requestCurrentLocation(focusAndSearch = true)
                }
            }
            val requestLocation: () -> Unit = {
                locationLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }

            LaunchedEffect(state.snackMessage) {
                state.snackMessage?.let { msg ->
                    snackbars.showSnackbar(msg)
                    vm.clearSnack()
                }
            }

            UdhembareTheme(themeMode = state.themeMode) {
                val isDark = when (state.themeMode) {
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                }

                val navOpt = state.selectedRouteOption
                if (state.navActive && navOpt != null) {
                    InAppNavigationScreen(
                        routeOption = navOpt,
                        filteredStations = state.stations,
                        vehicle = state.vehicle,
                        liveSocPercent = state.telemetry.socPercent,
                        liveConsumptionKwhPer100Km = state.telemetry.liveConsumptionKwhPer100Km,
                        telemetrySourceLabel = state.telemetry.source.label,
                        showElevationOverlay = state.elevationOverlay,
                        isDark = isDark,
                        voiceEnabledInitial = state.voiceGuidance,
                        onVoiceToggled = vm::setVoiceGuidance,
                        onLiveSocChanged = vm::updateLiveSoc,
                        onLiveConsumptionChanged = vm::updateLiveConsumption,
                        onRerouteRequested = vm::rerouteFrom,
                        onAddWaypointToRoute = vm::addWaypointToRoute,
                        onNavigateToStation = vm::navigateDirectlyToStation,
                        onExit = vm::stopInAppNavigation,
                        onStationSelected = { vm.openStation(it) },
                    )
                } else {
                    Scaffold(snackbarHost = { SnackbarHost(snackbars) }) { innerPadding ->
                        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                            UdhembareMainScreen(
                                state = state,
                                vm = vm,
                                onRequestLocation = requestLocation,
                                onError = { err -> android.widget.Toast.makeText(this@MainActivity, err, android.widget.Toast.LENGTH_LONG).show() },
                            )
                        }
                    }
                }
            }
        }
    }
}
