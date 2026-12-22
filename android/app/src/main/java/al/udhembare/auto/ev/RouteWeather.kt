package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import al.udhembare.auto.RegistryClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

data class WeatherAdvisory(
    val key: String,
    val label: String,
    val isHigh: Boolean,
)

data class RouteWeatherPoint(
    val point: Geo.Point,
    val km: Double,
    val temperatureC: Double?,
    val precipitationMm: Double?,
    val visibilityM: Double?,
    val windGustsKmh: Double?,
    val weatherCode: Int?,
    val icon: String,
    val conditionName: String,
    val advisories: List<WeatherAdvisory>,
)

data class RouteWeatherSummary(
    val points: List<RouteWeatherPoint>,
    val avgTempC: Double?,
    val advisories: List<WeatherAdvisory>,
) {
    fun hazardCount(): Int = advisories.size
}

/** Port of dist/weather.mjs: Open-Meteo arrival-time forecast & road hazards along route. */
object WeatherService {
    private fun weatherKind(code: Int?): Pair<String, String> = when (code) {
        0 -> "☀" to "Kthjellët"
        1, 2 -> "⛅" to "Pjesërisht me re"
        3 -> "☁" to "Me re"
        45, 48 -> "≋" to "Mjegull"
        56, 57, 66, 67 -> "❄" to "Reshje të ngrira"
        71, 73, 75, 77, 85, 86 -> "❄" to "Borë"
        95, 96, 99 -> "ϟ" to "Stuhi"
        51, 53, 55, 61, 63, 65, 80, 81, 82 -> "☂" to "Shi"
        else -> "·" to "Pa të dhëna"
    }

    private fun advisoriesFor(
        code: Int?,
        temp: Double?,
        precip: Double?,
        snow: Double?,
        visibility: Double?,
        gusts: Double?,
    ): List<WeatherAdvisory> = buildList {
        if (code in listOf(95, 96, 99)) add(WeatherAdvisory("storm", "Stuhi e parashikuar", true))
        if (gusts != null && gusts >= 60.0) {
            add(WeatherAdvisory("wind", "Rafale: ${gusts.roundToInt()} km/h", gusts >= 80.0))
        }
        if ((snow != null && snow >= 0.2) || code in listOf(71, 73, 75, 77, 85, 86)) {
            add(WeatherAdvisory("snow", "Borë e parashikuar", (snow ?: 0.0) >= 1.0))
        }
        if (code in listOf(56, 57, 66, 67)) {
            add(WeatherAdvisory("freezing", "Reshje të ngrira", true))
        } else if (temp != null && temp <= 2.0 && precip != null && precip > 0.1) {
            add(WeatherAdvisory("ice", "Rrezik ngrice (${temp.roundToInt()}°C)", false))
        }
        if (visibility != null && visibility < 1000.0) {
            add(WeatherAdvisory("visibility", "Dukshmëri e ulët: ${visibility.roundToInt()} m", visibility < 200.0))
        }
        if (precip != null && precip >= 5.0) {
            add(
                WeatherAdvisory(
                    "rain",
                    String.format(Locale.ROOT, "Shi i dendur: %.1f mm/h", precip),
                    precip >= 10.0,
                )
            )
        }
    }

    suspend fun loadRouteWeather(
        line: List<Geo.Point>,
        durationMinutes: Double,
    ): RouteWeatherSummary? = withContext(Dispatchers.IO) {
        val samples = TerrainService.sampleRoute(line, spacingKm = 30.0, maxPoints = 10)
        if (samples.isEmpty()) return@withContext null
        runCatching {
            val lats = samples.joinToString(",") { String.format(Locale.ROOT, "%.4f", it.first.lat()) }
            val lons = samples.joinToString(",") { String.format(Locale.ROOT, "%.4f", it.first.lon()) }
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lats&longitude=$lons" +
                "&hourly=temperature_2m,precipitation,snowfall,weather_code,visibility,wind_gusts_10m" +
                "&temperature_unit=celsius&wind_speed_unit=kmh&precipitation_unit=mm&timezone=GMT&timeformat=unixtime&forecast_days=2"
            val raw = RegistryClient.http(url, AtomicLong()).trim()
            val locations: List<JSONObject> = if (raw.startsWith("[")) {
                val arr = JSONArray(raw)
                List(arr.length()) { arr.getJSONObject(it) }
            } else {
                listOf(JSONObject(raw))
            }
            if (locations.size != samples.size) return@runCatching null

            val totalKm = samples.last().second.coerceAtLeast(1.0)
            val nowMs = System.currentTimeMillis()
            val points = samples.mapIndexed { i, (pt, km) ->
                val targetSec = (nowMs + (durationMinutes * 60_000.0 * km / totalKm)).toLong() / 1000L
                val hourly = locations[i].optJSONObject("hourly")
                val times = hourly?.optJSONArray("time")
                var idx = 0
                if (times != null) {
                    for (t in 0 until times.length()) {
                        val tv = times.optLong(t, 0L)
                        if (tv >= targetSec) {
                            idx = t
                            break
                        }
                    }
                }
                fun optD(key: String): Double? {
                    val arr = hourly?.optJSONArray(key) ?: return null
                    if (idx >= arr.length() || arr.isNull(idx)) return null
                    return arr.optDouble(idx).takeIf { it.isFinite() }
                }
                val code = optD("weather_code")?.toInt()
                val temp = optD("temperature_2m")
                val precip = optD("precipitation")
                val snow = optD("snowfall")
                val vis = optD("visibility")
                val gusts = optD("wind_gusts_10m")
                val (icon, name) = weatherKind(code)
                val adv = advisoriesFor(code, temp, precip, snow, vis, gusts)
                RouteWeatherPoint(pt, km, temp, precip, vis, gusts, code, icon, name, adv)
            }
            val temps = points.mapNotNull { it.temperatureC }
            val uniqueAdv = points.flatMap { it.advisories }.distinctBy { it.key }
            RouteWeatherSummary(points, temps.takeIf { it.isNotEmpty() }?.average(), uniqueAdv)
        }.getOrNull()
    }
}
