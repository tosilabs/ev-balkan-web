package al.udhembare.auto

import al.udhembare.auto.ui.ActiveTab
import al.udhembare.auto.ui.FilterSheet
import al.udhembare.auto.ui.MainViewModel
import al.udhembare.auto.ui.MapPlannerScreen
import al.udhembare.auto.ui.SavedScreen
import al.udhembare.auto.ui.StationDetailSheet
import al.udhembare.auto.ui.StationsScreen
import al.udhembare.auto.ui.UdhembareTheme
import al.udhembare.auto.ui.VehicleScreen
import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** ABRP-inspired native Android phone UI; shares state directly with Android Auto EvCarService. */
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
                val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                    result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                if (granted) {
                    vm.requestCurrentLocation(focusAndSearch = true)
                }
            }

            val requestLocation: () -> Unit = {
                locationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    )
                )
            }

            LaunchedEffect(state.errorMessage, state.statusMessage) {
                val msg = state.errorMessage ?: state.statusMessage
                if (!msg.isNullOrBlank()) {
                    snackbars.showSnackbar(msg)
                    vm.clearMessages()
                }
            }

            UdhembareTheme(themeMode = state.themeMode) {
                Scaffold(
                    snackbarHost = { SnackbarHost(snackbars) },
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = state.tab == ActiveTab.MAP,
                                onClick = { vm.selectTab(ActiveTab.MAP) },
                                icon = { Icon(Icons.Rounded.Map, contentDescription = "Harta") },
                                label = { Text("Harta") },
                            )
                            NavigationBarItem(
                                selected = state.tab == ActiveTab.STATIONS,
                                onClick = { vm.selectTab(ActiveTab.STATIONS) },
                                icon = { Icon(Icons.Rounded.EvStation, contentDescription = "Karikuesit") },
                                label = { Text("Karikuesit") },
                            )
                            NavigationBarItem(
                                selected = state.tab == ActiveTab.VEHICLE,
                                onClick = { vm.selectTab(ActiveTab.VEHICLE) },
                                icon = { Icon(Icons.Rounded.DirectionsCar, contentDescription = "Vetura") },
                                label = { Text("Vetura") },
                            )
                            NavigationBarItem(
                                selected = state.tab == ActiveTab.SAVED,
                                onClick = { vm.selectTab(ActiveTab.SAVED) },
                                icon = { Icon(Icons.Rounded.Bookmark, contentDescription = "Të ruajturat") },
                                label = { Text("Të ruajturat") },
                            )
                        }
                    },
                ) { padding ->
                    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                        when (state.tab) {
                            ActiveTab.MAP -> MapPlannerScreen(
                                state = state,
                                vm = vm,
                                onRequestLocation = requestLocation,
                                onError = { err -> vm.openStation(null); android.widget.Toast.makeText(this@MainActivity, err, android.widget.Toast.LENGTH_LONG).show() },
                            )
                            ActiveTab.STATIONS -> StationsScreen(
                                state = state,
                                vm = vm,
                                onError = { err -> android.widget.Toast.makeText(this@MainActivity, err, android.widget.Toast.LENGTH_LONG).show() },
                            )
                            ActiveTab.VEHICLE -> VehicleScreen(state = state, vm = vm)
                            ActiveTab.SAVED -> SavedScreen(
                                state = state,
                                vm = vm,
                                onError = { err -> android.widget.Toast.makeText(this@MainActivity, err, android.widget.Toast.LENGTH_LONG).show() },
                            )
                        }
                    }
                }

                state.selectedStation?.let { station ->
                    StationDetailSheet(
                        station = station,
                        vehicle = state.vehicle,
                        isFavorite = station.id() in state.favoriteIds,
                        defaultNav = state.navigationTarget,
                        onToggleFavorite = { vm.toggleFavorite(station) },
                        onDismiss = { vm.openStation(null) },
                        onError = { err -> android.widget.Toast.makeText(this@MainActivity, err, android.widget.Toast.LENGTH_LONG).show() },
                    )
                }

                if (state.showFilterSheet) {
                    FilterSheet(
                        current = state.options,
                        favoritesOnly = state.favoritesOnlyFilter,
                        onApply = { opts, favOnly -> vm.updateFilters(opts, favOnly) },
                        onDismiss = { vm.setShowFilterSheet(false) },
                    )
                }
            }
        }
    }
}
