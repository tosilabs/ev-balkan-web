package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import org.json.JSONObject
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class NavTurn(
    val icon: String,
    val instruction: String,
    val road: String,
    val fullText: String,
    val type: String,
    val atKm: Double,
    val point: Geo.Point,
)

data class NavRoute(
    val summary: String,
    val line: List<Geo.Point>,
    val measuresKm: DoubleArray,
    val turns: List<NavTurn>,
    val totalKm: Double,
    val durationSeconds: Double,
)

data class NavProgress(
    val progressKm: Double,
    val offsetKm: Double,
    val nextTurn: NavTurn,
    val distanceToTurnKm: Double,
    val remainingKm: Double,
    val remainingSeconds: Double,
    val bearingDeg: Double,
    val arrived: Boolean,
    val offRoute: Boolean,
)

/** Port of dist/navigation-core.mjs: Albanian turn instructions, OSRM steps parsing, progress & camera. */
object NavigationCore {
    fun turnInstruction(maneuver: JSONObject, roadName: String): Triple<String, String, String> {
        val type = maneuver.optString("type", "")
        val modifier = maneuver.optString("modifier", "")
        val road = roadName.trim().take(100)
        val direction = when {
            modifier.contains("left") -> "majtas"
            modifier.contains("right") -> "djathtas"
            else -> ""
        }
        val (icon, text) = when {
            type == "arrive" -> "⚑" to "Mbërrin në destinacion"
            type == "depart" -> "↑" to "Nisu në rrugë"
            type in listOf("roundabout", "rotary", "roundabout turn") -> {
                val exit = maneuver.optInt("exit", 0)
                "⟳" to ("Në rrethrrotullim" + if (exit > 0) ", merr daljen $exit" else "")
            }
            type == "exit roundabout" || type == "exit rotary" -> "↗" to "Dil nga rrethrrotullimi"
            modifier == "uturn" -> "↶" to "Kthehu në drejtimin e kundërt"
            type == "merge" -> (if (direction == "majtas") "↖" else "↗") to
                ("Bashkohu me rrugën" + if (direction.isNotEmpty()) " $direction" else "")
            type == "fork" -> (if (direction == "majtas") "↖" else "↗") to
                (if (direction.isNotEmpty()) "Mbaju $direction" else "Vazhdo në degëzim")
            type == "off ramp" -> (if (direction == "majtas") "↖" else "↗") to
                ("Merr daljen" + if (direction.isNotEmpty()) " $direction" else "")
            direction.isNotEmpty() -> {
                val prefix = when {
                    modifier.contains("slight") -> "Mbaju "
                    modifier.contains("sharp") -> "Kthehu fort "
                    else -> "Kthehu "
                }
                (if (direction == "majtas") "↰" else "↱") to "$prefix$direction"
            }
            else -> "↑" to "Vazhdo drejt"
        }
        val displayRoad = if (type == "arrive") "" else road
        val full = if (displayRoad.isNotEmpty()) "$text · $displayRoad" else text
        return Triple(icon, text, full)
    }

    fun parseRoute(routeJson: JSONObject): NavRoute {
        val distanceM = routeJson.getDouble("distance")
        val durationS = routeJson.getDouble("duration")
        val legs = routeJson.optJSONArray("legs") ?: error("Mungojnë segmentet e rrugës.")
        val line = mutableListOf<Geo.Point>()
        val measures = mutableListOf<Double>()
        val turns = mutableListOf<NavTurn>()
        var km = 0.0

        for (li in 0 until legs.length()) {
            val steps = legs.getJSONObject(li).optJSONArray("steps") ?: continue
            for (si in 0 until steps.length()) {
                val step = steps.getJSONObject(si)
                val maneuver = step.optJSONObject("maneuver") ?: continue
                val geom = step.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                if (geom.length() == 0) continue
                val atKm = km
                val startPt = Geo.Point(geom.getJSONArray(0).getDouble(1), geom.getJSONArray(0).getDouble(0))
                for (ci in 0 until geom.length()) {
                    val pair = geom.getJSONArray(ci)
                    val pt = Geo.Point(pair.getDouble(1), pair.getDouble(0))
                    if (line.isNotEmpty()) {
                        val d = Geo.distance(line.last(), pt)
                        if (d < 0.000001) continue
                        km += d
                    }
                    line.add(pt)
                    measures.add(km)
                }
                val type = maneuver.optString("type", "")
                if (type != "depart") {
                    val road = step.optString("name").ifBlank { step.optString("ref", "") }
                    val (icon, instr, full) = turnInstruction(maneuver, road)
                    turns.add(NavTurn(icon, instr, road, full, type, atKm, startPt))
                }
            }
        }
        if (line.size < 2) {
            // Fallback geometry if steps were missing
            val geom = routeJson.getJSONObject("geometry").getJSONArray("coordinates")
            km = 0.0
            for (i in 0 until geom.length()) {
                val pair = geom.getJSONArray(i)
                val pt = Geo.Point(pair.getDouble(1), pair.getDouble(0))
                if (line.isNotEmpty()) km += Geo.distance(line.last(), pt)
                line.add(pt)
                measures.add(km)
            }
        }
        if (turns.isEmpty() && line.isNotEmpty()) {
            turns.add(NavTurn("⚑", "Mbërrin në destinacion", "", "Mbërrin në destinacion", "arrive", km, line.last()))
        }
        val summary = legs.optJSONObject(0)?.optString("summary", "").orEmpty().ifBlank { "Itinerar" }
        return NavRoute(
            summary = summary,
            line = line,
            measuresKm = measures.toDoubleArray(),
            turns = turns,
            totalKm = if (km > 0) km else distanceM / 1000.0,
            durationSeconds = durationS,
        )
    }

    fun courseDegrees(a: Geo.Point, b: Geo.Point): Double {
        val rad = Math.PI / 180.0
        val dLon = (b.lon() - a.lon()) * rad
        val x = sin(dLon) * cos(b.lat() * rad)
        val y = cos(a.lat() * rad) * sin(b.lat() * rad) -
            sin(a.lat() * rad) * cos(b.lat() * rad) * cos(dLon)
        return (Math.toDegrees(atan2(x, y)) + 360.0) % 360.0
    }

    fun shortestBearing(previous: Double?, next: Double): Double {
        if (previous == null || !previous.isFinite()) return next
        return previous + (((next - previous + 540.0) % 360.0) + 360.0) % 360.0 - 180.0
    }

    fun progress(
        route: NavRoute,
        position: Geo.Point,
        speedMps: Double = 0.0,
        headingDeg: Double? = null,
        previousKm: Double = 0.0,
    ): NavProgress {
        var bestDist = Double.POSITIVE_INFINITY
        var bestAlong = 0.0
        var bestSeg = 0
        for (i in 1 until route.line.size) {
            if (route.measuresKm[i] < previousKm - 0.2 || route.measuresKm[i - 1] > previousKm + 3.0) continue
            val proj = Geo.project(position, listOf(route.line[i - 1], route.line[i]))
            if (proj.offsetKm() < bestDist) {
                bestDist = proj.offsetKm()
                bestAlong = route.measuresKm[i - 1] + proj.alongKm()
                bestSeg = i - 1
            }
        }
        if (!bestDist.isFinite()) {
            val fullProj = Geo.project(position, route.line)
            bestDist = fullProj.offsetKm()
            bestAlong = fullProj.alongKm()
        }
        val progressKm = bestAlong.coerceIn(0.0, route.totalKm)
        val nextTurn = route.turns.firstOrNull { it.atKm >= progressKm - 0.015 } ?: route.turns.last()
        val frac = (1.0 - progressKm / route.totalKm.coerceAtLeast(0.001)).coerceIn(0.0, 1.0)
        val bearing = if (headingDeg != null && headingDeg.isFinite() && speedMps >= 2.0) {
            headingDeg
        } else {
            courseDegrees(route.line[bestSeg], route.line[min(bestSeg + 1, route.line.lastIndex)])
        }
        val arrived = (route.totalKm - progressKm) < 0.08 && Geo.distance(position, route.line.last()) < 0.12
        return NavProgress(
            progressKm = progressKm,
            offsetKm = bestDist,
            nextTurn = nextTurn,
            distanceToTurnKm = max(0.0, nextTurn.atKm - progressKm),
            remainingKm = route.totalKm * frac,
            remainingSeconds = route.durationSeconds * frac,
            bearingDeg = bearing,
            arrived = arrived,
            offRoute = bestDist > 0.09,
        )
    }

    fun formatManeuverDistance(km: Double): String = if (km < 1.0) {
        val m = max(0, ((km * 1000.0) / 10.0).roundToInt() * 10)
        "$m m"
    } else {
        String.format(Locale.ROOT, "%.1f km", km)
    }

    fun cameraZoom(speedMps: Double, distanceToTurnKm: Double): Double {
        val kmh = max(0.0, speedMps * 3.6)
        val near = ((0.35 - distanceToTurnKm) / 0.35).coerceIn(0.0, 1.0)
        return max(15.2, 17.1 - min(1.5, kmh / 85.0) + near * 0.55)
    }
}
