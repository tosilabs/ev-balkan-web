package al.udhembare.auto

import al.udhembare.auto.ev.AlternativesResult
import al.udhembare.auto.ev.AppStore
import al.udhembare.auto.ev.EvRouteRepository
import al.udhembare.auto.ev.NavRoute
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
import android.content.Context
import kotlinx.coroutines.runBlocking

/** Synchronous bridge for Java CarAppService background executors to call EvRouteRepository. */
object CarDataBridge {
    @JvmStatic
    fun searchPlaces(context: Context, query: String): List<Repository.Place> = runBlocking {
        EvRouteRepository(context).searchPlaces(query, allowGeocoder = true)
    }

    @JvmStatic
    fun searchNearby(context: Context, center: Geo.Point, options: SearchOptions): Repository.Result = runBlocking {
        EvRouteRepository(context).searchNearby(center, options)
    }

    @JvmStatic
    fun planAlternatives(
        context: Context,
        originLabel: String,
        destinationLabel: String,
        origin: Geo.Point,
        destination: Geo.Point,
        corridorKm: Double,
    ): AlternativesResult = runBlocking {
        val store = AppStore(context)
        val profile = store.vehicleProfile()
        EvRouteRepository(context).planRouteAlternatives(
            originLabel = originLabel,
            destinationLabel = destinationLabel,
            origin = origin,
            destination = destination,
            profile = profile,
            corridorKm = corridorKm.coerceIn(5.0, 25.0),
            mode = PlanMode.TIME,
        )
    }

    @JvmStatic
    fun fetchDirectRoute(context: Context, origin: Geo.Point, destination: Geo.Point): NavRoute = runBlocking {
        EvRouteRepository(context).fetchDirectNavRoute(origin, destination)
    }

    @JvmStatic
    fun saveActiveJourney(context: Context, journey: PlannedJourney?) {
        AppStore(context).saveActiveJourney(journey)
    }

    @JvmStatic
    fun loadActiveJourney(context: Context): PlannedJourney? = AppStore(context).activeJourney()

    @JvmStatic
    fun loadFavorites(context: Context): List<Station> = AppStore(context).favorites()

    @JvmStatic
    fun loadLastCenter(context: Context): Geo.Point = AppStore(context).lastCenter()

    @JvmStatic
    fun saveLastCenter(context: Context, point: Geo.Point) {
        AppStore(context).saveLastCenter(point)
    }
}
