package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import al.udhembare.auto.RegistryClient
import al.udhembare.auto.Repository
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import android.content.Context
import android.location.Geocoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** One Google Maps-style selectable route option with EV plan, elevation & weather. */
data class RouteOption(
    val id: String,
    val label: String,
    val roadSummary: String,
    val navRoute: NavRoute,
    val journey: PlannedJourney,
    val terrain: TerrainProfile?,
    val weather: RouteWeatherSummary?,
    val corridorStations: List<Station>,
    val note: String,
)

data class AlternativesResult(
    val options: List<RouteOption>,
    val corridorStations: List<Station>,
    val note: String,
)

/** Network + planning facade combining multi-source chargers, OSRM alternatives, elevation, weather & turn-by-turn nav. */
class EvRouteRepository(private val context: Context) {
    private val store = AppStore(context)
    private val multiSource = MultiSourceChargerClient(context, store)
    private val osrmHosts = listOf(
        "https://router.project-osrm.org",
        "https://routing.openstreetmap.de/routed-car",
    )

    suspend fun searchNearby(
        center: Geo.Point,
        options: SearchOptions,
    ): Repository.Result = withContext(Dispatchers.IO) {
        val latPad = options.radiusKm() / 110.0
        val lonPad = options.radiusKm() / (110.0 * kotlin.math.cos(Math.toRadians(center.lat())).coerceAtLeast(0.1))
        val box = doubleArrayOf(center.lat() - latPad, center.lon() - lonPad, center.lat() + latPad, center.lon() + lonPad)
        val outcome = multiSource.load(box, center, null, options)
        Repository.Result(outcome.stations, outcome.note)
    }

    suspend fun searchPlaces(query: String, allowGeocoder: Boolean = true): List<Repository.Place> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext BALKAN_CITIES.take(8)

            if (trimmed.matches(Regex("[-+0-9.]+\\s*,\\s*[-+0-9.]+"))) {
                val parts = trimmed.split(",")
                val lat = parts[0].trim().toDoubleOrNull()
                val lon = parts[1].trim().toDoubleOrNull()
                if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    return@withContext listOf(Repository.Place(trimmed, Geo.Point(lat, lon)))
                }
            }

            val norm = normalize(trimmed)
            val localMatches = BALKAN_CITIES.filter { normalize(it.label()).contains(norm) }

            if (!allowGeocoder || trimmed.length < 3 || !Geocoder.isPresent()) {
                return@withContext localMatches.ifEmpty { BALKAN_CITIES.take(6) }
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
        searchPlaces(query, allowGeocoder = true).firstOrNull()
            ?: throw IOException("Vendi '$query' nuk u gjet. Provo qytet dhe shtet ose koordinata.")
    }

    /** Google Maps-style route alternatives (up to 3) with EV stops, road elevation & weather! */
    suspend fun planRouteAlternatives(
        originLabel: String,
        destinationLabel: String,
        origin: Geo.Point,
        destination: Geo.Point,
        profile: VehicleProfile,
        corridorKm: Double,
        mode: PlanMode,
        excludedStationIds: Set<String> = emptySet(),
    ): AlternativesResult = withContext(Dispatchers.IO) {
        val coords = "${origin.lon()},${origin.lat()};${destination.lon()},${destination.lat()}"
        var reply: JSONObject? = null
        var usedHost = osrmHosts.first()
        for (host in osrmHosts) {
            try {
                val raw = RegistryClient.http(
                    "$host/route/v1/driving/$coords?overview=full&geometries=geojson&steps=true&alternatives=3",
                    AtomicLong(),
                )
                val obj = JSONObject(raw)
                if (obj.optString("code") == "Ok") {
                    reply = obj
                    usedHost = host
                    break
                }
            } catch (_: Exception) {
                RegistryClient.checkCancelled()
            }
        }
        val routesJson = reply?.optJSONArray("routes")
            ?: throw IOException("Itinerari nuk u llogarit. Kontrollo internetin dhe provo përsëri.")

        val navRoutes = buildList {
            for (i in 0 until minOf(routesJson.length(), 3)) {
                val r = routesJson.optJSONObject(i) ?: continue
                val dist = r.optDouble("distance", 0.0)
                if (!dist.isFinite() || dist <= 0.0 || dist > 1_500_000.0) continue
                runCatching { NavigationCore.parseRoute(r) }.getOrNull()?.let { add(it) }
            }
        }
        if (navRoutes.isEmpty()) {
            throw IOException("Zgjidh itinerar automobilistik deri në 1500 km.")
        }

        // Single bounding box spanning ALL alternatives so we hit the charger registry only once!
        val allPts = navRoutes.flatMap { it.line }
        val clampedCorridor = corridorKm.coerceIn(1.0, 40.0)
        val south = allPts.minOf { it.lat() }
        val north = allPts.maxOf { it.lat() }
        val west = allPts.minOf { it.lon() }
        val east = allPts.maxOf { it.lon() }
        val latPad = clampedCorridor / 110.0
        val lonPad = clampedCorridor / (110.0 * kotlin.math.cos(Math.toRadians(north + latPad)).coerceAtLeast(0.1))

        val outcome = multiSource.load(
            box = doubleArrayOf(south - latPad, west - lonPad, north + latPad, east + lonPad),
            center = origin,
            line = null,
            options = SearchOptions(100.0, 0.0, "Të dy"),
        )
        // Wait: multiSource with line=null filtered by 100 km around origin! We must filter per-route properly.
        // Fetch raw pool using box across entire route instead:
        val rawPool = loadBoxStations(
            doubleArrayOf(south - latPad, west - lonPad, north + latPad, east + lonPad),
            origin,
        ).ifEmpty { outcome.stations }

        val shortestDist = navRoutes.minOf { it.totalKm }
        val fastestDur = navRoutes.minOf { it.durationSeconds }

        val options = coroutineScope {
            navRoutes.mapIndexed { idx, nav ->
                async {
                    val projected = rawPool.mapNotNull { s ->
                        val proj = Geo.project(s.point(), nav.line)
                        if (proj.offsetKm() <= clampedCorridor) {
                            Station(
                                s.id(), s.name(), s.point(), s.address(), s.connectors(), s.power(),
                                s.tariff(), s.provider(), s.hours(), s.source(), s.updated(),
                                proj.offsetKm(), proj.alongKm(), true, s.maxDcKw(), s.maxAcKw(),
                            )
                        } else null
                    }.sortedWith(compareBy<Station> { it.progressKm() }.thenBy { it.distanceKm() })

                    val candidates = JourneyPlanner.planningCandidates(
                        stations = projected,
                        profile = profile,
                        limit = 14,
                        excludedIds = excludedStationIds,
                    )
                    var estimated = false
                    val matrix = if (idx == 0 && candidates.isNotEmpty()) {
                        fetchMatrix(usedHost, origin, destination, candidates) ?: run {
                            estimated = true
                            JourneyPlanner.estimateMatrix(nav.totalKm, nav.durationSeconds / 60.0, candidates)
                        }
                    } else {
                        estimated = true
                        JourneyPlanner.estimateMatrix(nav.totalKm, nav.durationSeconds / 60.0, candidates)
                    }

                    val journey = runCatching {
                        JourneyPlanner.optimize(
                            originLabel = originLabel,
                            destinationLabel = destinationLabel,
                            origin = origin,
                            destination = destination,
                            profile = profile,
                            candidates = candidates,
                            matrix = matrix,
                            routeKm = nav.totalKm,
                            mode = mode,
                            line = nav.line,
                            matrixEstimated = estimated,
                        )
                    }.getOrElse {
                        // Graceful direct-estimate fallback so user still sees the route option even if reserve is violated
                        val estUsed = EnergyModel.energyForKm(nav.totalKm, profile)
                        val arrSoc = (profile.socPercent - estUsed / profile.usableKwh * 100.0).coerceAtLeast(0.0)
                        PlannedJourney(
                            originLabel = originLabel,
                            destinationLabel = destinationLabel,
                            origin = origin,
                            destination = destination,
                            startSoc = profile.socPercent,
                            arrivalSoc = arrSoc,
                            totalMinutes = nav.durationSeconds / 60.0,
                            totalChargeMinutes = 0.0,
                            totalDistanceKm = nav.totalKm,
                            totalEnergyUsedKwh = estUsed,
                            totalGridEnergyKwh = 0.0,
                            totalCost = null,
                            stops = emptyList(),
                            legs = listOf(
                                JourneyLeg(nav.totalKm, nav.durationSeconds / 60.0, estUsed, profile.socPercent, arrSoc, 0.0, nav.totalKm)
                            ),
                            mode = mode,
                            vehicleName = profile.name,
                            analyzedCandidates = candidates.size,
                            line = nav.line,
                            matrixEstimated = true,
                        )
                    }

                    val terrainDeferred = async { TerrainService.loadTerrain(nav.line) }
                    val weatherDeferred = async { WeatherService.loadRouteWeather(nav.line, nav.durationSeconds / 60.0) }
                    val terrain = terrainDeferred.await()
                    val weather = weatherDeferred.await()

                    val label = when {
                        navRoutes.size == 1 -> "Rruga kryesore"
                        nav.durationSeconds <= fastestDur + 5.0 -> "Më e shpejta"
                        nav.totalKm <= shortestDist + 0.5 -> "Më e shkurtra"
                        else -> "Alternativa ${idx + 1}"
                    }
                    RouteOption(
                        id = "route-$idx",
                        label = label,
                        roadSummary = nav.summary,
                        navRoute = nav,
                        journey = journey,
                        terrain = terrain,
                        weather = weather,
                        corridorStations = projected,
                        note = outcome.note,
                    )
                }
            }.awaitAll()
        }

        val combinedStations = options.flatMap { it.corridorStations }.distinctBy { it.id() }
        AlternativesResult(options, combinedStations, outcome.note)
    }

    /** Recompute turn-by-turn route for off-route rerouting during active 3D navigation. */
    suspend fun fetchDirectNavRoute(origin: Geo.Point, destination: Geo.Point): NavRoute =
        withContext(Dispatchers.IO) {
            val coords = "${origin.lon()},${origin.lat()};${destination.lon()},${destination.lat()}"
            for (host in osrmHosts) {
                try {
                    val raw = RegistryClient.http(
                        "$host/route/v1/driving/$coords?overview=full&geometries=geojson&steps=true&alternatives=false",
                        AtomicLong(),
                    )
                    val obj = JSONObject(raw)
                    if (obj.optString("code") == "Ok") {
                        return@withContext NavigationCore.parseRoute(obj.getJSONArray("routes").getJSONObject(0))
                    }
                } catch (_: Exception) {
                    RegistryClient.checkCancelled()
                }
            }
            throw IOException("Rillogaritja e rrugës dështoi.")
        }

    private fun loadBoxStations(box: DoubleArray, anchor: Geo.Point): List<Station> {
        val enabled = store.enabledSources()
        val results = mutableListOf<Station>()
        if (ChargerSourceId.REGISTRY in enabled) {
            runCatching {
                val snap = RegistryClient(context).load(box)
                val opts = SearchOptions(100.0, 0.0, "Të dy")
                val arr = snap.elements()
                val parsed = mutableListOf<Station>()
                val seen = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    val el = arr.optJSONObject(i) ?: continue
                    val p = el.optJSONObject("center") ?: el
                    if (!p.has("lat") || !p.has("lon")) continue
                    val lat = p.optDouble("lat")
                    val lon = p.optDouble("lon")
                    if (!lat.isFinite() || !lon.isFinite()) continue
                    if (lat < box[0] || lat > box[2] || lon < box[1] || lon > box[3]) continue
                    val t = el.optJSONObject("tags") ?: JSONObject()
                    if (t.optString("access") in setOf("private", "no") || t.optString("operational_status") == "closed") continue
                    val id = "${el.optString("type")}/${el.optString("id")}"
                    if (!seen.add(id)) continue
                    var maxDc = 0.0
                    var maxAc = 0.0
                    val conns = el.optJSONArray("connections")
                    if (conns != null) {
                        for (j in 0 until conns.length()) {
                            val c = conns.optJSONObject(j) ?: continue
                            val kw = c.optDouble("power", 0.0).takeIf { it.isFinite() && it > 0 } ?: 0.0
                            when (c.optString("label")) {
                                "CCS2" -> maxDc = maxOf(maxDc, kw)
                                "Type 2" -> maxAc = maxOf(maxAc, kw)
                            }
                        }
                    }
                    val labels = buildList {
                        if (maxDc > 0 || t.optString("socket:type2_combo").let { it.isNotBlank() && it != "0" && it != "no" }) add("CCS2")
                        if (maxAc > 0 || t.optString("socket:type2").let { it.isNotBlank() && it != "0" && it != "no" }) add("Type 2")
                    }
                    if (labels.isEmpty()) continue
                    val maxP = maxOf(maxDc, maxAc)
                    val src = when (el.optString("type")) {
                        "ocm" -> "Open Charge Map"
                        "fines" -> "Fines Charging"
                        "myfah" -> "MYFAH"
                        "zagreb" -> "Qyteti i Zagrebit"
                        "community" -> "Komuniteti Udhëmbarë"
                        else -> "OpenStreetMap"
                    }
                    parsed.add(
                        Station(
                            id,
                            t.optString("name", t.optString("operator", "Stacion karikimi")),
                            Geo.Point(lat, lon),
                            "${t.optString("addr:street")} ${t.optString("addr:city")}".trim(),
                            labels.joinToString(" / "),
                            maxP,
                            t.optString("charge", ""),
                            t.optString("operator", t.optString("brand", "I panjohur")),
                            t.optString("opening_hours", ""),
                            src,
                            el.optString("sourceUpdatedAt", "i panjohur"),
                            Geo.distance(anchor, Geo.Point(lat, lon)),
                            0.0,
                            false,
                            maxDc,
                            maxAc,
                        )
                    )
                }
                val _unused = opts
                results.addAll(parsed)
            }
        }
        return results
    }

    private fun fetchMatrix(
        host: String,
        origin: Geo.Point,
        destination: Geo.Point,
        candidates: List<Station>,
    ): RoadMatrix? = runCatching {
        val points = listOf(origin) + candidates.map { it.point() } + listOf(destination)
        val coordStr = points.joinToString(";") { "${it.lon()},${it.lat()}" }
        val raw = RegistryClient.http("$host/table/v1/driving/$coordStr?annotations=distance,duration", AtomicLong())
        val json = JSONObject(raw)
        if (json.optString("code") != "Ok") return@runCatching null
        val distArr = json.getJSONArray("distances")
        val durArr = json.getJSONArray("durations")
        val n = points.size
        val dist = Array(n) { i -> DoubleArray(n) { j -> distArr.getJSONArray(i).optDouble(j, Double.NaN) } }
        val dur = Array(n) { i -> DoubleArray(n) { j -> durArr.getJSONArray(i).optDouble(j, Double.NaN) } }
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
