package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import al.udhembare.auto.RegistryClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

enum class TerrainGrade(val colorHex: String, val label: String) {
    HIGH("#C34839", "Ngjitje e fortë · konsum i lartë"),
    UP("#D38B24", "Ngjitje e lehtë · konsum më i lartë"),
    LEVEL("#298264", "Rrafsh · ndikim i vogël"),
    DOWN("#347DB0", "Zbritje · rigjenerim"),
    UNKNOWN("#7F8790", "Pa të dhëna lartësie");

    companion object {
        fun classify(gradePercent: Double?): TerrainGrade = when {
            gradePercent == null || !gradePercent.isFinite() -> UNKNOWN
            gradePercent >= 4.0 -> HIGH
            gradePercent >= 1.5 -> UP
            gradePercent <= -1.5 -> DOWN
            else -> LEVEL
        }
    }
}

data class ElevationPoint(
    val point: Geo.Point,
    val km: Double,
    val elevationM: Double?,
)

data class TerrainSegment(
    val grade: TerrainGrade,
    val gradePercent: Double?,
    val startKm: Double,
    val endKm: Double,
)

data class TerrainProfile(
    val points: List<ElevationPoint>,
    val segments: List<TerrainSegment>,
    val totalKm: Double,
    val ascentM: Double,
    val descentM: Double,
    val minM: Double?,
    val maxM: Double?,
    val coverage: Double,
    val sources: List<String>,
) {
    fun between(fromKm: Double, toKm: Double): Pair<Double, Double> {
        var asc = 0.0
        var desc = 0.0
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val overlap = max(0.0, min(toKm, b.km) - max(fromKm, a.km))
            if (overlap <= 0.0 || b.km <= a.km) continue
            val ea = a.elevationM ?: continue
            val eb = b.elevationM ?: continue
            val delta = (eb - ea) * overlap / (b.km - a.km)
            if (delta > 0) asc += delta else desc -= delta
        }
        return asc to desc
    }
}

/** Port of dist/terrain.mjs: Open-Meteo elevation with Open Topo Data SRTM90m fallback. */
object TerrainService {
    fun lineDistances(line: List<Geo.Point>): DoubleArray {
        val km = DoubleArray(line.size)
        for (i in 1 until line.size) {
            km[i] = km[i - 1] + Geo.distance(line[i - 1], line[i])
        }
        return km
    }

    fun sampleRoute(line: List<Geo.Point>, spacingKm: Double = 0.6, maxPoints: Int = 180): List<Pair<Geo.Point, Double>> {
        if (line.size < 2) return emptyList()
        val km = lineDistances(line)
        val total = km.last()
        if (total < 0.01) return emptyList()
        val count = min(max(2, maxPoints), max(2, ceil(total / spacingKm).toInt() + 1))
        return List(count) { i ->
            val target = total * i / (count - 1)
            var lo = 0
            var hi = km.lastIndex
            while (lo + 1 < hi) {
                val mid = (lo + hi) ushr 1
                if (km[mid] <= target) lo = mid else hi = mid
            }
            val d = km[lo + 1] - km[lo]
            val t = if (d > 0) ((target - km[lo]) / d).coerceIn(0.0, 1.0) else 0.0
            val lat = line[lo].lat() + (line[lo + 1].lat() - line[lo].lat()) * t
            val lon = line[lo].lon() + (line[lo + 1].lon() - line[lo].lon()) * t
            Geo.Point(lat, lon) to target
        }
    }

    fun makeProfile(
        samples: List<Pair<Geo.Point, Double>>,
        rawElevations: List<Double?>,
        sources: List<String>,
    ): TerrainProfile {
        val valid = rawElevations.map { z -> if (z != null && z.isFinite() && z in -500.0..9000.0) z else null }
        // 3-sample median smoothing removes DEM spikes while preserving gaps
        val smoothed = valid.mapIndexed { i, z ->
            if (z == null) null
            else if (i > 0 && i < valid.lastIndex && valid[i - 1] != null && valid[i + 1] != null) {
                listOf(valid[i - 1]!!, z, valid[i + 1]!!).sorted()[1]
            } else z
        }
        val points = samples.mapIndexed { i, (pt, km) -> ElevationPoint(pt, km, smoothed[i]) }
        val segments = mutableListOf<TerrainSegment>()
        var ascent = 0.0
        var descent = 0.0
        var coveredKm = 0.0
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val segKm = b.km - a.km
            val ea = a.elevationM
            val eb = b.elevationM
            val gradePct = if (ea != null && eb != null && segKm > 0.0) (eb - ea) / (segKm * 10.0) else null
            if (ea != null && eb != null && segKm > 0.0) {
                coveredKm += segKm
                val delta = eb - ea
                if (delta >= 3.0) ascent += delta
                else if (delta <= -3.0) descent -= delta
            }
            segments.add(TerrainSegment(TerrainGrade.classify(gradePct), gradePct, a.km, b.km))
        }
        val known = smoothed.filterNotNull()
        val totalKm = points.lastOrNull()?.km ?: 0.0
        return TerrainProfile(
            points = points,
            segments = segments,
            totalKm = totalKm,
            ascentM = ascent,
            descentM = descent,
            minM = known.minOrNull(),
            maxM = known.maxOrNull(),
            coverage = if (totalKm > 0.0) coveredKm / totalKm else 0.0,
            sources = sources,
        )
    }

    suspend fun loadTerrain(line: List<Geo.Point>): TerrainProfile? = withContext(Dispatchers.IO) {
        val samples = sampleRoute(line, spacingKm = 1.2, maxPoints = 100)
        if (samples.size < 2) return@withContext null
        val elevations = MutableList<Double?>(samples.size) { null }
        val sources = mutableSetOf<String>()
        var primaryDown = false
        var fallbackDown = false
        var lastFallbackMs = 0L

        for (offset in samples.indices step 100) {
            val batch = samples.subList(offset, min(samples.size, offset + 100))
            var values: List<Double?>? = null
            if (!primaryDown) {
                values = runCatching {
                    val lats = batch.joinToString(",") { String.format(Locale.ROOT, "%.5f", it.first.lat()) }
                    val lons = batch.joinToString(",") { String.format(Locale.ROOT, "%.5f", it.first.lon()) }
                    val raw = RegistryClient.http(
                        "https://api.open-meteo.com/v1/elevation?latitude=$lats&longitude=$lons",
                        AtomicLong(),
                    )
                    val arr = JSONObject(raw).getJSONArray("elevation")
                    if (arr.length() != batch.size) error("Incomplete elevation")
                    sources.add("Open-Meteo")
                    List(arr.length()) { i -> if (arr.isNull(i)) null else arr.optDouble(i) }
                }.getOrNull()
                if (values == null) primaryDown = true
            }
            if (values == null && !fallbackDown) {
                val wait = 1100L - (System.currentTimeMillis() - lastFallbackMs)
                if (wait > 0) delay(wait)
                lastFallbackMs = System.currentTimeMillis()
                values = runCatching {
                    val locs = batch.joinToString("|") {
                        String.format(Locale.ROOT, "%.5f,%.5f", it.first.lat(), it.first.lon())
                    }
                    val raw = RegistryClient.http(
                        "https://api.opentopodata.org/v1/srtm90m?locations=$locs",
                        AtomicLong(),
                    )
                    val obj = JSONObject(raw)
                    if (obj.optString("status") != "OK") error("Fallback status")
                    val results = obj.getJSONArray("results")
                    sources.add("SRTM90m")
                    List(results.length()) { i ->
                        val r = results.getJSONObject(i)
                        if (r.isNull("elevation")) null else r.optDouble("elevation")
                    }
                }.getOrNull()
                if (values == null) fallbackDown = true
            }
            if (values != null) {
                values.forEachIndexed { i, v -> elevations[offset + i] = v }
            }
            if (primaryDown && fallbackDown) break
        }
        val profile = makeProfile(samples, elevations, sources.toList())
        if (profile.coverage > 0.05) profile else null
    }
}
