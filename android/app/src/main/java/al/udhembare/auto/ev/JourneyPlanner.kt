package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import al.udhembare.auto.Station
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

enum class PlanMode(val id: String, val label: String) {
    TIME("time", "Më shpejt"),
    COST("cost", "Më lirë"),
    RESERVE("reserve", "Më sigurt");

    companion object {
        fun fromId(id: String?): PlanMode = entries.firstOrNull { it.id == id } ?: TIME
    }
}

data class RoadMatrix(
    val distancesMeters: Array<DoubleArray>,
    val durationsSeconds: Array<DoubleArray>,
)

data class PlannedStop(
    val station: Station,
    val arrivalSoc: Double,
    val targetSoc: Double,
    val chargeMinutes: Double,
    val gridEnergyKwh: Double,
    val cost: SessionCost?,
    val connection: CompatibleConnection,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("station", stationToJson(station))
        put("arrivalSoc", arrivalSoc)
        put("targetSoc", targetSoc)
        put("chargeMinutes", chargeMinutes)
        put("gridEnergyKwh", gridEnergyKwh)
        if (cost != null) {
            put("costAmount", cost.amount)
            put("costCurrency", cost.currency)
            put("costComplete", cost.complete)
        }
        put("connPowerKw", connection.powerKw)
        put("connIsDc", connection.isDc)
        put("connLabel", connection.label)
    }

    companion object {
        fun fromJson(json: JSONObject): PlannedStop {
            val cost = if (json.has("costAmount") && json.has("costCurrency")) {
                SessionCost(
                    amount = json.optDouble("costAmount"),
                    currency = json.optString("costCurrency"),
                    complete = json.optBoolean("costComplete", false),
                )
            } else null
            return PlannedStop(
                station = stationFromJson(json.getJSONObject("station")),
                arrivalSoc = json.getDouble("arrivalSoc"),
                targetSoc = json.getDouble("targetSoc"),
                chargeMinutes = json.getDouble("chargeMinutes"),
                gridEnergyKwh = json.getDouble("gridEnergyKwh"),
                cost = cost,
                connection = CompatibleConnection(
                    powerKw = json.optDouble("connPowerKw", 50.0),
                    isDc = json.optBoolean("connIsDc", true),
                    label = json.optString("connLabel", "CCS2"),
                ),
            )
        }
    }
}

data class JourneyLeg(
    val distanceKm: Double,
    val driveMinutes: Double,
    val energyKwh: Double,
    val startSoc: Double,
    val endSoc: Double,
    val startKm: Double,
    val endKm: Double,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("distanceKm", distanceKm)
        put("driveMinutes", driveMinutes)
        put("energyKwh", energyKwh)
        put("startSoc", startSoc)
        put("endSoc", endSoc)
        put("startKm", startKm)
        put("endKm", endKm)
    }

    companion object {
        fun fromJson(json: JSONObject): JourneyLeg = JourneyLeg(
            distanceKm = json.getDouble("distanceKm"),
            driveMinutes = json.getDouble("driveMinutes"),
            energyKwh = json.getDouble("energyKwh"),
            startSoc = json.getDouble("startSoc"),
            endSoc = json.getDouble("endSoc"),
            startKm = json.getDouble("startKm"),
            endKm = json.getDouble("endKm"),
        )
    }
}

data class SocChartPoint(val km: Double, val socPercent: Double, val isChargingStop: Boolean = false)

data class PlannedJourney(
    val originLabel: String,
    val destinationLabel: String,
    val origin: Geo.Point,
    val destination: Geo.Point,
    val startSoc: Double,
    val arrivalSoc: Double,
    val totalMinutes: Double,
    val totalChargeMinutes: Double,
    val totalDistanceKm: Double,
    val totalEnergyUsedKwh: Double,
    val totalGridEnergyKwh: Double,
    val totalCost: SessionCost?,
    val stops: List<PlannedStop>,
    val legs: List<JourneyLeg>,
    val mode: PlanMode,
    val vehicleName: String,
    val analyzedCandidates: Int,
    val line: List<Geo.Point> = emptyList(),
    val matrixEstimated: Boolean = false,
) {
    val totalDriveMinutes: Double get() = (totalMinutes - totalChargeMinutes - stops.size * 4.0).coerceAtLeast(0.0)

    /** Builds ABRP-style (km, SoC%) curve points with vertical jumps at each charging stop. */
    fun socCurve(): List<SocChartPoint> {
        val pts = mutableListOf<SocChartPoint>()
        if (legs.isEmpty()) {
            pts.add(SocChartPoint(0.0, startSoc))
            pts.add(SocChartPoint(totalDistanceKm.coerceAtLeast(1.0), arrivalSoc))
            return pts
        }
        var cumKm = 0.0
        for ((index, leg) in legs.withIndex()) {
            if (index == 0) pts.add(SocChartPoint(0.0, leg.startSoc))
            cumKm += leg.distanceKm
            pts.add(SocChartPoint(cumKm, leg.endSoc))
            if (index < stops.size) {
                pts.add(SocChartPoint(cumKm, stops[index].targetSoc, isChargingStop = true))
            }
        }
        return pts
    }

    fun compactSummary(): String {
        val h = (totalMinutes / 60.0).toInt()
        val m = (totalMinutes % 60.0).toInt()
        val dur = if (h > 0) "${h}h ${m}m" else "${m}m"
        val stopsTxt = when (stops.size) {
            0 -> "Pa ndalesa"
            1 -> "1 ndalesë"
            else -> "${stops.size} ndalesa"
        }
        return "$stopsTxt · $dur · Mbërrin ${arrivalSoc.toInt()}%"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("originLabel", originLabel)
        put("destinationLabel", destinationLabel)
        put("originLat", origin.lat())
        put("originLon", origin.lon())
        put("destLat", destination.lat())
        put("destLon", destination.lon())
        put("startSoc", startSoc)
        put("arrivalSoc", arrivalSoc)
        put("totalMinutes", totalMinutes)
        put("totalChargeMinutes", totalChargeMinutes)
        put("totalDistanceKm", totalDistanceKm)
        put("totalEnergyUsedKwh", totalEnergyUsedKwh)
        put("totalGridEnergyKwh", totalGridEnergyKwh)
        if (totalCost != null) {
            put("costAmount", totalCost.amount)
            put("costCurrency", totalCost.currency)
            put("costComplete", totalCost.complete)
        }
        put("stops", JSONArray().apply { stops.forEach { put(it.toJson()) } })
        put("legs", JSONArray().apply { legs.forEach { put(it.toJson()) } })
        put("mode", mode.id)
        put("vehicleName", vehicleName)
        put("analyzedCandidates", analyzedCandidates)
        put("matrixEstimated", matrixEstimated)
        // Downsample polyline for SharedPreferences compactness (max 160 points)
        val sampled = downsample(line, 160)
        put("line", JSONArray().apply {
            sampled.forEach { p -> put(JSONArray().put(p.lat()).put(p.lon())) }
        })
    }

    companion object {
        fun fromJson(json: JSONObject): PlannedJourney {
            val stopsArr = json.optJSONArray("stops") ?: JSONArray()
            val stops = List(stopsArr.length()) { PlannedStop.fromJson(stopsArr.getJSONObject(it)) }
            val legsArr = json.optJSONArray("legs") ?: JSONArray()
            val legs = List(legsArr.length()) { JourneyLeg.fromJson(legsArr.getJSONObject(it)) }
            val lineArr = json.optJSONArray("line") ?: JSONArray()
            val line = buildList {
                for (i in 0 until lineArr.length()) {
                    val pair = lineArr.optJSONArray(i) ?: continue
                    if (pair.length() >= 2) {
                        add(Geo.Point(pair.getDouble(0), pair.getDouble(1)))
                    }
                }
            }
            val cost = if (json.has("costAmount") && json.has("costCurrency")) {
                SessionCost(
                    amount = json.optDouble("costAmount"),
                    currency = json.optString("costCurrency"),
                    complete = json.optBoolean("costComplete", false),
                )
            } else null
            return PlannedJourney(
                originLabel = json.optString("originLabel", "Nisja"),
                destinationLabel = json.optString("destinationLabel", "Destinacioni"),
                origin = Geo.Point(json.getDouble("originLat"), json.getDouble("originLon")),
                destination = Geo.Point(json.getDouble("destLat"), json.getDouble("destLon")),
                startSoc = json.getDouble("startSoc"),
                arrivalSoc = json.getDouble("arrivalSoc"),
                totalMinutes = json.getDouble("totalMinutes"),
                totalChargeMinutes = json.getDouble("totalChargeMinutes"),
                totalDistanceKm = json.getDouble("totalDistanceKm"),
                totalEnergyUsedKwh = json.getDouble("totalEnergyUsedKwh"),
                totalGridEnergyKwh = json.getDouble("totalGridEnergyKwh"),
                totalCost = cost,
                stops = stops,
                legs = legs,
                mode = PlanMode.fromId(json.optString("mode")),
                vehicleName = json.optString("vehicleName", "Vetura ime"),
                analyzedCandidates = json.optInt("analyzedCandidates", 0),
                line = line,
                matrixEstimated = json.optBoolean("matrixEstimated", false),
            )
        }

        private fun downsample(line: List<Geo.Point>, maxPoints: Int): List<Geo.Point> {
            if (line.size <= maxPoints || maxPoints < 2) return line
            val step = (line.size - 1).toDouble() / (maxPoints - 1)
            return (0 until maxPoints).map { i -> line[(i * step).toInt().coerceIn(0, line.lastIndex)] }
        }
    }
}

/** Exact DP multi-stop EV route optimizer ported from dist/planner.mjs. */
object JourneyPlanner {
    private const val PLUG_IN_OVERHEAD_MIN = 4.0

    fun planningCandidates(
        stations: List<Station>,
        profile: VehicleProfile,
        limit: Int = 16,
        excludedIds: Set<String> = emptySet(),
    ): List<Station> {
        val usable = stations
            .filter { it.id() !in excludedIds && it.along() && EnergyModel.compatiblePower(it, profile) != null }
            .sortedBy { it.progressKm() }
        if (usable.size <= limit) return usable

        val total = max(1.0, usable.last().progressKm())
        val bins = Array(limit) { mutableListOf<Station>() }
        for (s in usable) {
            val idx = min(limit - 1, floor(s.progressKm() / total * limit).toInt())
            bins[idx].add(s)
        }
        val chosen = mutableListOf<Station>()
        for (bin in bins) {
            if (bin.isEmpty()) continue
            val best = bin.sortedWith(
                compareByDescending<Station> { EnergyModel.compatiblePower(it, profile)?.powerKw ?: 0.0 }
                    .thenBy { it.distanceKm() }
            ).first()
            chosen.add(best)
        }
        val chosenIds = chosen.map { it.id() }.toMutableSet()
        for (s in usable) {
            if (chosen.size >= limit) break
            if (chosenIds.add(s.id())) chosen.add(s)
        }
        return chosen.sortedBy { it.progressKm() }
    }

    /** Fallback matrix when OSRM /table is unavailable: uses route progress + detour factor. */
    fun estimateMatrix(
        routeKm: Double,
        routeMinutes: Double,
        candidates: List<Station>,
    ): RoadMatrix {
        val n = candidates.size + 2
        val dist = Array(n) { DoubleArray(n) }
        val dur = Array(n) { DoubleArray(n) }
        val avgSpeedKmPerMin = if (routeMinutes > 0) (routeKm / routeMinutes).coerceIn(0.4, 2.2) else 1.25
        val progress: (Int) -> Double = { i ->
            when (i) {
                0 -> 0.0
                n - 1 -> routeKm
                else -> candidates[i - 1].progressKm()
            }
        }
        val detour: (Int) -> Double = { i ->
            if (i == 0 || i == n - 1) 0.0 else candidates[i - 1].distanceKm() * 1.35
        }
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val baseKm = max(0.1, progress(j) - progress(i))
                val totalKm = baseKm + detour(i) + detour(j)
                val sec = (totalKm / avgSpeedKmPerMin) * 60.0 + (if (i != 0) 60.0 else 0.0)
                dist[i][j] = totalKm * 1000.0
                dur[i][j] = sec
            }
        }
        return RoadMatrix(dist, dur)
    }

    private data class Label(
        val soc: Double,
        val minutes: Double,
        val cost: Double,
        val costKnown: Boolean,
        val currency: String?,
        val distanceKm: Double,
        val energyUsedKwh: Double,
        val gridEnergyKwh: Double,
        val chargeMinutes: Double,
        val stops: List<PlannedStop>,
        val legs: List<JourneyLeg>,
    )

    fun optimize(
        originLabel: String,
        destinationLabel: String,
        origin: Geo.Point,
        destination: Geo.Point,
        profile: VehicleProfile,
        candidates: List<Station>,
        matrix: RoadMatrix,
        routeKm: Double,
        mode: PlanMode = PlanMode.TIME,
        line: List<Geo.Point> = emptyList(),
        matrixEstimated: Boolean = false,
        budget: Double? = null,
        terrain: TerrainProfile? = null,
        weather: RouteWeatherSummary? = null,
    ): PlannedJourney {
        if (profile.socPercent < profile.minReservePercent) {
            throw IllegalArgumentException(
                "Bateria aktuale (${profile.socPercent.toInt()}%) është nën rezervën (${profile.minReservePercent.toInt()}%). Ul rezervën ose rrit SoC."
            )
        }
        val n = candidates.size + 2
        val tariffs = candidates.map { EnergyModel.parseTariff(it.tariff()) }
        val currencies = tariffs.filter { it?.complete == true }.mapNotNull { it?.currency }.toSet()
        if ((mode == PlanMode.COST || budget != null) && currencies.size > 1) {
            throw IllegalArgumentException("Tarifat kanë valuta të ndryshme. Zgjidh 'Më shpejt' ose 'Më sigurt'.")
        }

        val labels = Array(n) { mutableListOf<Label>() }
        labels[0].add(
            Label(
                soc = profile.socPercent,
                minutes = 0.0,
                cost = 0.0,
                costKnown = true,
                currency = null,
                distanceKm = 0.0,
                energyUsedKwh = 0.0,
                gridEnergyKwh = 0.0,
                chargeMinutes = 0.0,
                stops = emptyList(),
                legs = emptyList(),
            )
        )
        var best: Label? = null

        val progress: (Int) -> Double = { i ->
            when (i) {
                0 -> 0.0
                n - 1 -> routeKm
                else -> candidates[i - 1].progressKm()
            }
        }

        fun weatherTempBetween(fromKm: Double, toKm: Double): Double? {
            if (profile.temperatureC != null) return profile.temperatureC
            val known = weather?.points?.filter { it.temperatureC != null }.orEmpty()
            if (known.isEmpty()) return null
            val inside = known.filter { it.km in fromKm..toKm }
            val samples = inside.ifEmpty {
                listOf(
                    known.minBy { kotlin.math.abs(it.km - fromKm) },
                    known.minBy { kotlin.math.abs(it.km - toKm) },
                )
            }
            return samples.mapNotNull { it.temperatureC }.average()
        }

        fun score(x: Label): Double = when (mode) {
            PlanMode.COST -> if (x.costKnown) x.cost else Double.POSITIVE_INFINITY
            PlanMode.RESERVE -> x.minutes + max(0.0, 30.0 - x.soc) * 3.0
            PlanMode.TIME -> x.minutes
        }

        fun push(index: Int, label: Label) {
            val list = labels[index]
            val dominated = list.any { x ->
                x.soc + 1e-6 >= label.soc &&
                    x.minutes <= label.minutes &&
                    (!label.costKnown || (x.costKnown && x.currency == label.currency && x.cost <= label.cost))
            }
            if (dominated) return
            list.add(label)
            list.sortBy { score(it) }
            if (list.size > 180) {
                list.subList(180, list.size).clear()
            }
        }

        for (i in 0 until n - 1) {
            val snapshot = labels[i].toList()
            for (current in snapshot) {
                for (j in i + 1 until n) {
                    val meters = matrix.distancesMeters[i][j]
                    val seconds = matrix.durationsSeconds[i][j]
                    if (!meters.isFinite() || meters < 0 || !seconds.isFinite() || seconds < 0) continue

                    val legKm = meters / 1000.0
                    val fromKm = progress(i)
                    val toKm = progress(j)
                    val (ascM, descM) = terrain?.between(fromKm, toKm) ?: (0.0 to 0.0)
                    val segTemp = weatherTempBetween(fromKm, toKm)
                    val used = EnergyModel.energyForKm(
                        km = legKm,
                        profile = profile,
                        ascentM = ascM,
                        descentM = descM,
                        temperatureC = segTemp,
                    )
                    val arrivalSoc = current.soc - used / profile.usableKwh * 100.0
                    if (arrivalSoc + 1e-6 < profile.minReservePercent) continue

                    val leg = JourneyLeg(
                        distanceKm = legKm,
                        driveMinutes = seconds / 60.0,
                        energyKwh = used,
                        startSoc = current.soc,
                        endSoc = arrivalSoc,
                        startKm = progress(i),
                        endKm = progress(j),
                    )
                    val nextDist = current.distanceKm + legKm
                    val nextMin = current.minutes + seconds / 60.0
                    val nextEnergy = current.energyUsedKwh + used
                    val nextLegs = current.legs + leg

                    if (j == n - 1) {
                        val finish = current.copy(
                            soc = arrivalSoc,
                            minutes = nextMin,
                            distanceKm = nextDist,
                            energyUsedKwh = nextEnergy,
                            legs = nextLegs,
                        )
                        if (mode == PlanMode.COST && !finish.costKnown) continue
                        if (best == null || score(finish) < score(best!!)) best = finish
                        continue
                    }

                    val station = candidates[j - 1]
                    val conn = EnergyModel.compatiblePower(station, profile) ?: continue
                    val tariff = tariffs[j - 1]
                    val targets = linkedSetOf<Double>()
                    targets.add(ceil(arrivalSoc))
                    var t = max(5.0, ceil(arrivalSoc / 5.0) * 5.0)
                    while (t <= 95.0) {
                        targets.add(t)
                        t += 5.0
                    }
                    targets.add(80.0); targets.add(90.0); targets.add(95.0)

                    for (target in targets.sorted()) {
                        if (target <= arrivalSoc + 0.01 || target > 95.0) continue
                        val cMin = EnergyModel.chargingMinutes(profile, conn, arrivalSoc, target)
                        val gridKwh = profile.usableKwh * (target - arrivalSoc) / 100.0 / profile.efficiency
                        val price = EnergyModel.sessionCost(tariff, gridKwh, cMin)
                        val costKnown = current.costKnown && (price?.complete == true) &&
                            (current.currency == null || price.currency == current.currency)
                        val totalCost = current.cost + (price?.amount ?: 0.0)
                        if (mode == PlanMode.COST && !costKnown) continue
                        if (budget != null && (!costKnown || totalCost > budget)) continue

                        val stop = PlannedStop(
                            station = station,
                            arrivalSoc = arrivalSoc,
                            targetSoc = target,
                            chargeMinutes = cMin,
                            gridEnergyKwh = gridKwh,
                            cost = price,
                            connection = conn,
                        )
                        push(
                            j,
                            Label(
                                soc = target,
                                minutes = nextMin + cMin + PLUG_IN_OVERHEAD_MIN,
                                cost = totalCost,
                                costKnown = costKnown,
                                currency = current.currency ?: price?.currency,
                                distanceKm = nextDist,
                                energyUsedKwh = nextEnergy,
                                gridEnergyKwh = current.gridEnergyKwh + gridKwh,
                                chargeMinutes = current.chargeMinutes + cMin,
                                stops = current.stops + stop,
                                legs = nextLegs,
                            ),
                        )
                    }
                }
            }
        }

        val winner = best ?: throw IllegalStateException(
            if (mode == PlanMode.COST) {
                "Nuk u gjet plan me tarifa të krahasueshme. Provo 'Më shpejt'."
            } else {
                "Nuk u gjet plan me këta karikues dhe rezervë ${profile.minReservePercent.toInt()}%. Zgjero korridorin ose rrit SoC."
            }
        )

        val totalCost = if (winner.costKnown && winner.currency != null && winner.stops.isNotEmpty()) {
            SessionCost(winner.cost, winner.currency, true)
        } else null

        return PlannedJourney(
            originLabel = originLabel,
            destinationLabel = destinationLabel,
            origin = origin,
            destination = destination,
            startSoc = profile.socPercent,
            arrivalSoc = winner.soc,
            totalMinutes = winner.minutes,
            totalChargeMinutes = winner.chargeMinutes,
            totalDistanceKm = winner.distanceKm,
            totalEnergyUsedKwh = winner.energyUsedKwh,
            totalGridEnergyKwh = winner.gridEnergyKwh,
            totalCost = totalCost,
            stops = winner.stops,
            legs = winner.legs,
            mode = mode,
            vehicleName = profile.name,
            analyzedCandidates = candidates.size,
            line = line,
            matrixEstimated = matrixEstimated,
        )
    }
}

fun stationToJson(s: Station): JSONObject = JSONObject().apply {
    put("id", s.id())
    put("name", s.name())
    put("lat", s.point().lat())
    put("lon", s.point().lon())
    put("address", s.address())
    put("connectors", s.connectors())
    put("power", s.power())
    put("tariff", s.tariff())
    put("provider", s.provider())
    put("hours", s.hours())
    put("source", s.source())
    put("updated", s.updated())
    put("distanceKm", s.distanceKm())
    put("progressKm", s.progressKm())
    put("along", s.along())
    put("maxDcKw", s.maxDcKw())
    put("maxAcKw", s.maxAcKw())
}

fun stationFromJson(j: JSONObject): Station = Station(
    j.getString("id"),
    j.optString("name", "Stacion karikimi"),
    Geo.Point(j.getDouble("lat"), j.getDouble("lon")),
    j.optString("address", ""),
    j.optString("connectors", "CCS2"),
    j.optDouble("power", 0.0),
    j.optString("tariff", ""),
    j.optString("provider", "I panjohur"),
    j.optString("hours", ""),
    j.optString("source", "OpenStreetMap"),
    j.optString("updated", "i panjohur"),
    j.optDouble("distanceKm", 0.0),
    j.optDouble("progressKm", 0.0),
    j.optBoolean("along", false),
    j.optDouble("maxDcKw", 0.0),
    j.optDouble("maxAcKw", 0.0),
)
