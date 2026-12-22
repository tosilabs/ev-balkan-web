package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import al.udhembare.auto.RegistryClient
import al.udhembare.auto.RegistryParser
import al.udhembare.auto.SearchOptions
import al.udhembare.auto.Station
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** Provider links ported from dist/providers.json for quick activation / operator lookup. */
data class OperatorInfo(
    val id: String,
    val name: String,
    val website: String,
    val phone: String = "",
    val appUrl: String = "",
    val region: String = "Ballkan",
)

val BALKAN_OPERATORS: List<OperatorInfo> = listOf(
    OperatorInfo("evn-mk", "EVN · Maqedonia e Veriut", "https://emobility.evn.mk/", appUrl = "https://emobility.evn.mk/Directpay.aspx?lang=en", region = "MK"),
    OperatorInfo("fines", "Fines Charging", "https://finescharging.com/", "+359 2 493 0212", "https://play.google.com/store/apps/details?id=io.cordova.finescharging", "BG"),
    OperatorInfo("eldrive", "Eldrive", "https://www.eldrive.eu/", appUrl = "https://play.google.com/store/apps/details?id=com.fortum.eldrive", region = "BG/RO"),
    OperatorInfo("chargego", "charge&GO", "https://chargego.rs/", "+381 66 803 17 00", "https://play.google.com/store/apps/details?id=com.charge_and_go_mobile", "RS"),
    OperatorInfo("tesla", "Tesla Supercharger", "https://www.tesla.com/findus", appUrl = "https://www.tesla.com/app/landing", region = "EU"),
    OperatorInfo("onecharge", "OneCharge · Petrol", "https://onecharge.eu/", appUrl = "https://go.petrol.si/mobilnost/onecharge", region = "SI/HR"),
    OperatorInfo("elen", "ELEN · HEP", "https://elen.hep.hr/", region = "HR"),
    OperatorInfo("elpe", "ElpeFuture · EKO", "https://elpefuture.gr/", region = "GR"),
)

fun matchOperator(station: Station): OperatorInfo? {
    val hay = "${station.provider()} ${station.name()}".lowercase(Locale.ROOT)
    return BALKAN_OPERATORS.firstOrNull { op ->
        when (op.id) {
            "evn-mk" -> hay.contains("evn")
            "fines" -> hay.contains("fines")
            "eldrive" -> hay.contains("eldrive")
            "chargego" -> hay.contains("charge&go") || hay.contains("chargego")
            "tesla" -> hay.contains("tesla")
            "onecharge" -> hay.contains("onecharge") || hay.contains("petrol")
            "elen" -> hay.contains("elen") || hay.contains("hep")
            "elpe" -> hay.contains("elpe") || hay.contains("eko")
            else -> false
        }
    }
}

/** Pluggable charger database descriptor shown in Settings -> Burimet e karikuesve. */
enum class ChargerSourceId(val title: String, val subtitle: String, val needsKey: Boolean = false) {
    REGISTRY("Regjistri Udhëmbarë", "27k+ pika: OSM, OCM, MYFAH (GR), Fines (BG), Zagreb"),
    OVERPASS("OpenStreetMap Live (Overpass)", "Kërkim rezervë direkt nga OSM nëse mungon në regjistër"),
    OCM_LIVE("Open Charge Map API v3", "Të dhëna live komunitare & komente (kërkon çelës falas)", needsKey = true),
    FINES_LIVE("Fines Charging Live (BG)", "Status real-time i disponueshmërisë për Bullgarinë"),
}

interface ChargerSource {
    val id: ChargerSourceId
    fun fetch(box: DoubleArray, center: Geo.Point, line: List<Geo.Point>?, options: SearchOptions): List<Station>
}

/** Live OpenStreetMap / Overpass fallback (same endpoints as dist/services.mjs). */
class OverpassChargerSource : ChargerSource {
    override val id = ChargerSourceId.OVERPASS

    override fun fetch(box: DoubleArray, center: Geo.Point, line: List<Geo.Point>?, options: SearchOptions): List<Station> {
        val query = String.format(
            Locale.ROOT,
            "[out:json][timeout:12][maxsize:12000000];nwr[\"amenity\"=\"charging_station\"](%.4f,%.4f,%.4f,%.4f);out tags center;",
            box[0], box[1], box[2], box[3],
        )
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        for (endpoint in listOf("https://overpass.private.coffee/api/interpreter", "https://overpass-api.de/api/interpreter")) {
            val res = runCatching {
                val raw = RegistryClient.http("$endpoint?data=$encoded", AtomicLong())
                val json = JSONObject(raw)
                if (json.has("remark")) error("Overpass remark")
                val arr = json.optJSONArray("elements") ?: return@runCatching emptyList()
                RegistryParser.parse(arr, center, line, options)
            }.getOrNull()
            if (res != null && res.isNotEmpty()) return res
        }
        return emptyList()
    }
}

/** Live Open Charge Map v3 API (free key at openchargemap.org/site/develop/api). */
class OcmLiveChargerSource(private val apiKey: String) : ChargerSource {
    override val id = ChargerSourceId.OCM_LIVE

    override fun fetch(box: DoubleArray, center: Geo.Point, line: List<Geo.Point>?, options: SearchOptions): List<Station> {
        if (apiKey.isBlank()) return emptyList()
        val dist = options.radiusKm().coerceIn(1.0, 100.0)
        val url = String.format(
            Locale.ROOT,
            "https://api.openchargemap.io/v3/poi/?output=json&latitude=%.5f&longitude=%.5f&distance=%.1f&distanceunit=KM&maxresults=100&compact=true&verbose=false&key=%s",
            center.lat(), center.lon(), dist, URLEncoder.encode(apiKey.trim(), StandardCharsets.UTF_8.name()),
        )
        return runCatching {
            val raw = RegistryClient.http(url, AtomicLong())
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val addr = obj.optJSONObject("AddressInfo") ?: continue
                    val lat = addr.optDouble("Latitude")
                    val lon = addr.optDouble("Longitude")
                    if (!lat.isFinite() || !lon.isFinite()) continue
                    val pt = Geo.Point(lat, lon)
                    val proj = if (line != null) Geo.project(pt, line) else null
                    val dKm = proj?.offsetKm() ?: Geo.distance(center, pt)
                    if (dKm > options.radiusKm()) continue
                    val conns = obj.optJSONArray("Connections")
                    var maxDc = 0.0
                    var maxAc = 0.0
                    if (conns != null) {
                        for (c in 0 until conns.length()) {
                            val co = conns.optJSONObject(c) ?: continue
                            val kw = co.optDouble("PowerKW", 0.0).takeIf { it.isFinite() && it > 0 } ?: 0.0
                            when (co.optInt("ConnectionTypeID")) {
                                33 -> maxDc = maxOf(maxDc, kw)
                                25, 103 -> maxAc = maxOf(maxAc, kw)
                            }
                        }
                    }
                    val labels = buildList {
                        if (maxDc > 0) add("CCS2")
                        if (maxAc > 0) add("Type 2")
                    }
                    if (labels.isEmpty()) continue
                    if (options.connector() == "CCS2" && maxDc <= 0) continue
                    if (options.connector() == "Type 2" && maxAc <= 0) continue
                    val maxP = maxOf(maxDc, maxAc)
                    if (maxP < options.minPowerKw()) continue
                    add(
                        Station(
                            "ocm/${obj.optLong("ID")}",
                            addr.optString("Title", "Stacion OCM"),
                            pt,
                            listOfNotNull(addr.optString("AddressLine1").ifBlank { null }, addr.optString("Town").ifBlank { null }).joinToString(", "),
                            labels.joinToString(" / "),
                            maxP,
                            obj.optString("UsageCost", ""),
                            "Open Charge Map",
                            "",
                            "OCM Live API",
                            obj.optString("DateLastStatusUpdate", "live"),
                            dKm,
                            proj?.alongKm() ?: 0.0,
                            line != null,
                            maxDc,
                            maxAc,
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}

/** Anonymous live Fines Charging Public API (Bulgaria): real-time plug availability. */
class FinesLiveChargerSource : ChargerSource {
    override val id = ChargerSourceId.FINES_LIVE

    override fun fetch(box: DoubleArray, center: Geo.Point, line: List<Geo.Point>?, options: SearchOptions): List<Station> {
        // Quick geographic check: Fines covers Bulgaria & nearby corridors (approx lat 41..44.5, lon 22..29)
        if (box[2] < 41.0 || box[0] > 44.5 || box[3] < 22.0 || box[1] > 29.0) return emptyList()
        return runCatching {
            val geoRaw = RegistryClient.http("https://public.finescharging.com/v1/locations.geojson", AtomicLong())
            val features = JSONObject(geoRaw).optJSONArray("features") ?: return@runCatching emptyList()
            val liveMap = runCatching {
                val liveRaw = RegistryClient.http("https://public.finescharging.com/v1/live.json", AtomicLong())
                val locs = JSONObject(liveRaw).optJSONArray("locations") ?: JSONArray()
                buildMap<String, JSONObject> {
                    for (i in 0 until locs.length()) {
                        val l = locs.optJSONObject(i) ?: continue
                        put(l.optString("location_id"), l)
                    }
                }
            }.getOrDefault(emptyMap())

            buildList {
                for (i in 0 until features.length()) {
                    val f = features.optJSONObject(i) ?: continue
                    val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                    if (coords.length() < 2) continue
                    val lon = coords.optDouble(0)
                    val lat = coords.optDouble(1)
                    if (!lat.isFinite() || !lon.isFinite()) continue
                    if (lat < box[0] || lat > box[2] || lon < box[1] || lon > box[3]) continue
                    val p = f.optJSONObject("properties") ?: continue
                    val id = f.optString("id").ifBlank { p.optString("id") }
                    val pt = Geo.Point(lat, lon)
                    val proj = if (line != null) Geo.project(pt, line) else null
                    val dKm = proj?.offsetKm() ?: Geo.distance(center, pt)
                    if (dKm > options.radiusKm()) continue

                    val live = liveMap[id]
                    var maxDc = 0.0
                    var maxAc = 0.0
                    var availCount = 0
                    var totalCount = 0
                    val conns = live?.optJSONArray("connectors")
                    if (conns != null) {
                        for (c in 0 until conns.length()) {
                            val co = conns.optJSONObject(c) ?: continue
                            val plug = co.optString("plug_type").lowercase(Locale.ROOT)
                            val kw = co.optDouble("max_power_kw", 0.0).takeIf { it.isFinite() && it > 0 } ?: 0.0
                            if (plug.contains("ccs") || plug.contains("combo")) maxDc = maxOf(maxDc, kw)
                            else if (plug.contains("type")) maxAc = maxOf(maxAc, kw)
                            totalCount++
                            if (co.optString("status").equals("AVAILABLE", ignoreCase = true)) availCount++
                        }
                    } else {
                        val fallbackKw = p.optDouble("max_power_kw", 0.0).takeIf { it.isFinite() && it > 0 } ?: 0.0
                        val connObj = p.optJSONObject("connectors")
                        if (connObj != null) {
                            connObj.keys().forEach { k ->
                                val lk = k.lowercase(Locale.ROOT)
                                if (lk.contains("ccs") || lk.contains("combo")) maxDc = maxOf(maxDc, fallbackKw)
                                else if (lk.contains("type")) maxAc = maxOf(maxAc, minOf(fallbackKw, 22.0))
                            }
                        }
                    }
                    val labels = buildList {
                        if (maxDc > 0) add("CCS2")
                        if (maxAc > 0) add("Type 2")
                    }
                    if (labels.isEmpty()) continue
                    if (options.connector() == "CCS2" && maxDc <= 0) continue
                    if (options.connector() == "Type 2" && maxAc <= 0) continue
                    val maxP = maxOf(maxDc, maxAc)
                    if (maxP < options.minPowerKw()) continue

                    val priceObj = p.optJSONObject("price_range")
                    val tariff = if (priceObj != null && priceObj.optString("currency") == "EUR") {
                        val minP = priceObj.optDouble("min", Double.NaN)
                        val maxPr = priceObj.optDouble("max", Double.NaN)
                        if (minP.isFinite() && maxPr.isFinite()) {
                            if (minP == maxPr) String.format(Locale.ROOT, "%.2f EUR/kWh", minP)
                            else String.format(Locale.ROOT, "%.2f–%.2f EUR/kWh", minP, maxPr)
                        } else ""
                    } else ""

                    val statusTag = if (totalCount > 0) "Live: $availCount/$totalCount të lira" else "Fines public API"
                    add(
                        Station(
                            "fines/$id",
                            p.optString("name", "Fines Charging"),
                            pt,
                            p.optString("address", ""),
                            labels.joinToString(" / "),
                            maxP,
                            tariff,
                            "Fines Charging",
                            statusTag,
                            "Fines Live API",
                            "live",
                            dKm,
                            proj?.alongKm() ?: 0.0,
                            line != null,
                            maxDc,
                            maxAc,
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}

/** Deduplicating multi-database aggregator combining Udhëmbarë Registry + Overpass + Fines Live + OCM Live. */
class MultiSourceChargerClient(private val context: Context, private val store: AppStore) {
    data class FetchOutcome(val stations: List<Station>, val note: String, val sourcesUsed: List<String>)

    fun load(box: DoubleArray, center: Geo.Point, line: List<Geo.Point>?, options: SearchOptions): FetchOutcome {
        val enabled = store.enabledSources()
        val used = mutableListOf<String>()
        val merged = mutableListOf<Station>()
        var note = ""

        if (ChargerSourceId.REGISTRY in enabled) {
            runCatching {
                val snap = RegistryClient(context).load(box)
                val parsed = RegistryParser.parse(snap.elements(), center, line, options)
                merged.addAll(parsed)
                used.add("Regjistri")
                note = "Regjistri: ${snap.fetchedAt()}" + if (snap.cached()) " (cache)" else ""
            }
        }

        // Fallback to live Overpass if registry failed or returned empty and user enabled it
        if (merged.isEmpty() && ChargerSourceId.OVERPASS in enabled) {
            val osm = OverpassChargerSource().fetch(box, center, line, options)
            if (osm.isNotEmpty()) {
                merged.addAll(osm)
                used.add("OSM Live")
                note = "OpenStreetMap Live (Overpass)"
            }
        }

        // Live Fines Charging real-time plug availability (Bulgaria, no API key needed!)
        if (ChargerSourceId.FINES_LIVE in enabled) {
            val fines = FinesLiveChargerSource().fetch(box, center, line, options)
            if (fines.isNotEmpty()) {
                mergeDeduplicated(merged, fines, preferIncoming = true)
                used.add("Fines Live")
                note = if (note.isBlank()) "Fines Live API" else "$note + Fines Live"
            }
        }

        // Optional OCM Live enrichment (BYOK free key)
        val ocmKey = store.ocmApiKey()
        if (ChargerSourceId.OCM_LIVE in enabled && ocmKey.isNotBlank()) {
            val extra = OcmLiveChargerSource(ocmKey).fetch(box, center, line, options)
            if (extra.isNotEmpty()) {
                mergeDeduplicated(merged, extra, preferIncoming = false)
                used.add("OCM Live")
                note = if (note.isBlank()) "OCM Live API" else "$note + OCM Live"
            }
        }

        val sorted = if (line == null) {
            merged.sortedBy { it.distanceKm() }
        } else {
            merged.sortedWith(compareBy<Station> { it.progressKm() }.thenBy { it.distanceKm() })
        }
        return FetchOutcome(sorted, note.ifBlank { "Asnjë burim nuk u përgjigj." }, used)
    }

    private fun mergeDeduplicated(target: MutableList<Station>, incomingList: List<Station>, preferIncoming: Boolean) {
        for (incoming in incomingList) {
            val idx = target.indexOfFirst {
                it.id() == incoming.id() || Geo.distance(it.point(), incoming.point()) < 0.035
            }
            if (idx < 0) target.add(incoming)
            else if (preferIncoming) target[idx] = incoming
        }
    }
}
