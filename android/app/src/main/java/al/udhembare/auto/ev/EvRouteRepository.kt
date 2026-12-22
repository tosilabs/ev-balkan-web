package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import al.udhembare.auto.RegistryClient
import al.udhembare.auto.RegistryParser
import al.udhembare.auto.Repository
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import android.content.Context
import android.location.Geocoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class JourneyResult(
    val journey: PlannedJourney,
    val corridorStations: List<Station>,
    val note: String,
)

/** Network + planning facade combining RegistryClient, OSRM /route + /table, and JourneyPlanner. */
class EvRouteRepository(private val context: Context) {
    private val baseRepo = Repository(context)
    private val osrmHosts = listOf(
        "https://router.project-osrm.org",
        "https://routing.openstreetmap.de/routed-car",
    )

    suspend fun searchNearby(
        center: Geo.Point,
        options: SearchOptions,
    ): Repository.Result = withContext(Dispatchers.IO) {
        baseRepo.nearby(center, options.radiusKm(), options.minPowerKw(), options.connector())
    }

    suspend fun searchPlaces(query: String, allowGeocoder: Boolean = true): List<Repository.Place> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext BALKAN_CITIES.take(8)

            // Coordinates direct parse
            if (trimmed.matches(Regex("[-+0-9.]+\\s*,\\s*[-+0-9.]+"))) {
                val parts = trimmed.split(",")
                val lat = parts[0].trim().toDoubleOrNull()
                val lon = parts[1].trim().toDoubleOrNull()
                if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    return@withContext listOf(Repository.Place(trimmed, Geo.Point(lat, lon)))
                }
            }

            // Instant local Balkan city matches (works offline & with zero latency)
            val norm = normalize(trimmed)
            val localMatches = BALKAN_CITIES.filter { normalize(it.label()).contains(norm) }

            if (!allowGeocoder || trimmed.length < 3 || !Geocoder.isPresent()) {
                return@withContext localMatches.ifEmpty { BALKAN_CITIES.take(5) }
            }

            val remote = runCatching {
                @Suppress("DEPRECATION")
                Geocoder(context, Locale.getDefault()).getFromLocationName(trimmed, 5)
                    .orEmpty()
                    .mapNotNull { addr ->
                        if (addr.hasLatitude() && addr.hasLongitude()) {
                            Repository.Place(
                                addr.getAddressLine(0) ?: trimmed,
                                Geo.Point(addr.latitude, addr.longitude),
                            )
                        } else null
                    }
            }.getOrDefault(emptyList())

            val seen = mutableSetOf<String>()
            buildList {
                for (place in localMatches + remote) {
                    val key = "${place.point().lat().format2()},${place.point().lon().format2()}"
                    if (seen.add(key)) add(place)
                }
            }.take(7)
        }

    suspend fun resolvePlace(query: String): Repository.Place = withContext(Dispatchers.IO) {
        val matches = searchPlaces(query, allowGeocoder = true)
        matches.firstOrNull()
            ?: throw IOException("Vendi '$query' nuk u gjet. Provo qytet dhe shtet ose koordinata.")
    }

    suspend fun planJourney(
        originLabel: String,
        destinationLabel: String,
        origin: Geo.Point,
        destination: Geo.Point,
        profile: VehicleProfile,
        corridorKm: Double,
        mode: PlanMode,
        excludedStationIds: Set<String> = emptySet(),
    ): JourneyResult = withContext(Dispatchers.IO) {
        val coords = "${origin.lon()},${origin.lat()};${destination.lon()},${destination.lat()}"
        var routeReply: JSONObject? = null
        var usedHost = osrmHosts.first()
        for (host in osrmHosts) {
            try {
                val raw = RegistryClient.http(
                    "$host/route/v1/driving/$coords?overview=full&geometries=geojson",
                    AtomicLong(),
                )
                val obj = JSONObject(raw)
                if (obj.optString("code") == "Ok") {
                    routeReply = obj
                    usedHost = host
                    break
                }
            } catch (_: Exception) {
                RegistryClient.checkCancelled()
            }
        }
        val reply = routeReply ?: throw IOException("Itinerari nuk u llogarit. Kontrollo internetin dhe provo përsëri.")
        val route = reply.getJSONArray("routes").getJSONObject(0)
        val distanceMeters = route.getDouble("distance")
        val durationSeconds = route.getDouble("duration")
        if (!distanceMeters.isFinite() || distanceMeters <= 0.0 || distanceMeters > 1_500_000.0) {
            throw IOException("Zgjidh itinerar deri në 1500 km.")
        }
        val routeKm = distanceMeters / 1000.0
        val routeMinutes = durationSeconds / 60.0
        val geomCoords = route.getJSONObject("geometry").getJSONArray("coordinates")
        val line = buildList {
            for (i in 0 until geomCoords.length()) {
                val p = geomCoords.getJSONArray(i)
                add(Geo.Point(p.getDouble(1), p.getDouble(0)))
            }
        }

        // Load corridor stations matching vehicle connectors
        val south = line.minOf { it.lat() }
        val north = line.maxOf { it.lat() }
        val west = line.minOf { it.lon() }
        val east = line.maxOf { it.lon() }
        val clampedCorridor = corridorKm.coerceIn(1.0, 40.0)
        val latPad = clampedCorridor / 110.0
        val lonPad = clampedCorridor / (110.0 * kotlin.math.cos(Math.toRadians(north + latPad)).coerceAtLeast(0.1))

        val snapshot = RegistryClient(context).load(doubleArrayOf(south - latPad, west - lonPad, north + latPad, east + lonPad))
        val corridorOptions = SearchOptions(clampedCorridor, 0.0, "Të dy")
        val corridorStations = RegistryParser.parse(snapshot.elements(), origin, line, corridorOptions)

        val candidates = JourneyPlanner.planningCandidates(
            stations = corridorStations,
            profile = profile,
            limit = 14,
            excludedIds = excludedStationIds,
        )

        // Try real OSRM /table matrix; fall back gracefully to corridor estimate if unavailable
        var matrixEstimated = false
        val matrix = if (candidates.isEmpty()) {
            JourneyPlanner.estimateMatrix(routeKm, routeMinutes, candidates)
        } else {
            fetchMatrix(usedHost, origin, destination, candidates) ?: run {
                matrixEstimated = true
                JourneyPlanner.estimateMatrix(routeKm, routeMinutes, candidates)
            }
        }

        val journey = JourneyPlanner.optimize(
            originLabel = originLabel,
            destinationLabel = destinationLabel,
            origin = origin,
            destination = destination,
            profile = profile,
            candidates = candidates,
            matrix = matrix,
            routeKm = routeKm,
            mode = mode,
            line = line,
            matrixEstimated = matrixEstimated,
        )
        val note = "Regjistri: ${snapshot.fetchedAt()}" +
            (if (snapshot.cached()) " · kopje e ruajtur" else "") +
            (if (matrixEstimated) " · devijim i vlerësuar" else " · devijim rrugor OSRM")
        JourneyResult(journey, corridorStations, note)
    }

    private fun fetchMatrix(
        host: String,
        origin: Geo.Point,
        destination: Geo.Point,
        candidates: List<Station>,
    ): RoadMatrix? = runCatching {
        val points = listOf(origin) + candidates.map { it.point() } + listOf(destination)
        val coordStr = points.joinToString(";") { "${it.lon()},${it.lat()}" }
        val raw = RegistryClient.http(
            "$host/table/v1/driving/$coordStr?annotations=distance,duration",
            AtomicLong(),
        )
        val json = JSONObject(raw)
        if (json.optString("code") != "Ok") return@runCatching null
        val distArr = json.getJSONArray("distances")
        val durArr = json.getJSONArray("durations")
        val n = points.size
        val dist = Array(n) { i ->
            val row = distArr.getJSONArray(i)
            DoubleArray(n) { j -> row.optDouble(j, Double.NaN) }
        }
        val dur = Array(n) { i ->
            val row = durArr.getJSONArray(i)
            DoubleArray(n) { j -> row.optDouble(j, Double.NaN) }
        }
        RoadMatrix(dist, dur)
    }.getOrNull()

    private fun Double.format2(): String = String.format(Locale.ROOT, "%.2f", this)

    private fun normalize(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")

    companion object {
        val BALKAN_CITIES: List<Repository.Place> = listOf(
            Repository.Place("Shkup, Maqedoni e Veriut", Geo.Point(41.9981, 21.4254)),
            Repository.Place("Tiranë, Shqipëri", Geo.Point(41.3275, 19.8187)),
            Repository.Place("Prishtinë, Kosovë", Geo.Point(42.6629, 21.1655)),
            Repository.Place("Durrës, Shqipëri", Geo.Point(41.3246, 19.4565)),
            Repository.Place("Vlorë, Shqipëri", Geo.Point(40.4661, 19.4914)),
            Repository.Place("Shkodër, Shqipëri", Geo.Point(42.0693, 19.5033)),
            Repository.Place("Elbasan, Shqipëri", Geo.Point(41.1125, 20.0822)),
            Repository.Place("Korçë, Shqipëri", Geo.Point(40.6186, 20.7808)),
            Repository.Place("Sarandë, Shqipëri", Geo.Point(39.8756, 20.0053)),
            Repository.Place("Prizren, Kosovë", Geo.Point(42.2139, 20.7397)),
            Repository.Place("Pejë, Kosovë", Geo.Point(42.6593, 20.2887)),
            Repository.Place("Tetovë, Maqedoni e Veriut", Geo.Point(42.0069, 20.9716)),
            Repository.Place("Ohër, Maqedoni e Veriut", Geo.Point(41.1231, 20.8016)),
            Repository.Place("Manastir, Maqedoni e Veriut", Geo.Point(41.0297, 21.3292)),
            Repository.Place("Gostivar, Maqedoni e Veriut", Geo.Point(41.7960, 20.9082)),
            Repository.Place("Strugë, Maqedoni e Veriut", Geo.Point(41.1779, 20.6778)),
            Repository.Place("Selanik, Greqi", Geo.Point(40.6401, 22.9444)),
            Repository.Place("Athinë, Greqi", Geo.Point(37.9838, 23.7275)),
            Repository.Place("Janinë, Greqi", Geo.Point(39.6650, 20.8537)),
            Repository.Place("Sofje, Bullgari", Geo.Point(42.6977, 23.3219)),
            Repository.Place("Plovdiv, Bullgari", Geo.Point(42.1354, 24.7453)),
            Repository.Place("Beograd, Serbi", Geo.Point(44.7866, 20.4489)),
            Repository.Place("Nish, Serbi", Geo.Point(43.3209, 21.8958)),
            Repository.Place("Podgoricë, Mali i Zi", Geo.Point(42.4304, 19.2594)),
            Repository.Place("Budva, Mali i Zi", Geo.Point(42.2911, 18.8403)),
            Repository.Place("Ulqin, Mali i Zi", Geo.Point(41.9294, 19.2244)),
            Repository.Place("Sarajevë, Bosnjë", Geo.Point(43.8563, 18.4131)),
            Repository.Place("Zagreb, Kroaci", Geo.Point(45.8150, 15.9819)),
            Repository.Place("Split, Kroaci", Geo.Point(43.5081, 16.4402)),
            Repository.Place("Dubrovnik, Kroaci", Geo.Point(42.6507, 18.0944)),
            Repository.Place("Lubjanë, Slloveni", Geo.Point(46.0569, 14.5058)),
            Repository.Place("Bukuresht, Rumani", Geo.Point(44.4268, 26.1025)),
        )
    }
}
