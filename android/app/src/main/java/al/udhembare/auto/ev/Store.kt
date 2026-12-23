package al.udhembare.auto.ev

import al.udhembare.auto.Geo
import al.udhembare.auto.Station
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class ThemeMode(val id: String, val label: String) {
    SYSTEM("system", "Sistem"),
    LIGHT("light", "Dritë"),
    DARK("dark", "Errët");

    companion object {
        fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

data class TripHistoryEntry(
    val originLabel: String,
    val destinationLabel: String,
    val mode: PlanMode,
    val summary: String,
    val timestampMs: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("originLabel", originLabel)
        put("destinationLabel", destinationLabel)
        put("mode", mode.id)
        put("summary", summary)
        put("timestampMs", timestampMs)
    }

    companion object {
        fun fromJson(j: JSONObject): TripHistoryEntry = TripHistoryEntry(
            originLabel = j.optString("originLabel", "Nisja"),
            destinationLabel = j.optString("destinationLabel", "Destinacioni"),
            mode = PlanMode.fromId(j.optString("mode")),
            summary = j.optString("summary", ""),
            timestampMs = j.optLong("timestampMs", 0L),
        )
    }
}

/** Shared persistence between the Compose phone UI and Android Auto EvCarService. */
class AppStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("udhembare", Context.MODE_PRIVATE)

    fun vehicleProfile(): VehicleProfile {
        val raw = prefs.getString("vehicle_profile", null) ?: return VehicleProfile.PRESETS.first()
        return runCatching { VehicleProfile.fromJson(JSONObject(raw)) }
            .getOrDefault(VehicleProfile.PRESETS.first())
    }

    fun saveVehicleProfile(profile: VehicleProfile) {
        prefs.edit().putString("vehicle_profile", profile.validated().toJson().toString()).apply()
    }

    fun activeJourney(): PlannedJourney? {
        val raw = prefs.getString("active_journey", null) ?: return null
        return runCatching { PlannedJourney.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun saveActiveJourney(journey: PlannedJourney?) {
        val edit = prefs.edit()
        if (journey == null) {
            edit.remove("active_journey")
        } else {
            edit.putString("active_journey", journey.toJson().toString())
            // Keep legacy Repository.trip() in sync for backwards compatibility
            edit.putString("trip_start", "${journey.origin.lat()},${journey.origin.lon()}")
            edit.putString("trip_end", "${journey.destination.lat()},${journey.destination.lon()}")
            edit.putString("trip_label", journey.destinationLabel)
        }
        edit.apply()
    }

    fun favorites(): List<Station> {
        val raw = prefs.getString("favorites_v1", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { stationFromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun favoriteIds(): Set<String> = favorites().map { it.id() }.toSet()

    fun toggleFavorite(station: Station): List<Station> {
        val current = favorites().toMutableList()
        val idx = current.indexOfFirst { it.id() == station.id() }
        if (idx >= 0) current.removeAt(idx) else current.add(0, station)
        val trimmed = current.take(100)
        prefs.edit().putString("favorites_v1", JSONArray().apply {
            trimmed.forEach { put(stationToJson(it)) }
        }.toString()).apply()
        return trimmed
    }

    fun history(): List<TripHistoryEntry> {
        val raw = prefs.getString("trip_history_v1", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { TripHistoryEntry.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun recordHistory(entry: TripHistoryEntry) {
        val updated = (listOf(entry) + history().filterNot {
            it.originLabel == entry.originLabel && it.destinationLabel == entry.destinationLabel
        }).take(20)
        prefs.edit().putString("trip_history_v1", JSONArray().apply {
            updated.forEach { put(it.toJson()) }
        }.toString()).apply()
    }

    fun clearHistory() {
        prefs.edit().remove("trip_history_v1").apply()
    }

    fun themeMode(): ThemeMode = ThemeMode.fromId(prefs.getString("theme_mode", "system"))

    fun saveThemeMode(mode: ThemeMode) {
        prefs.edit().putString("theme_mode", mode.id).apply()
    }

    fun lastCenter(): Geo.Point {
        val lat = prefs.getString("last_lat", null)?.toDoubleOrNull()
        val lon = prefs.getString("last_lon", null)?.toDoubleOrNull()
        if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
            return Geo.Point(lat, lon)
        }
        return DEFAULT_SKOPJE
    }

    fun saveLastCenter(point: Geo.Point) {
        prefs.edit()
            .putString("last_lat", point.lat().toString())
            .putString("last_lon", point.lon().toString())
            .apply()
    }

    fun enabledSources(): Set<ChargerSourceId> {
        val raw = prefs.getStringSet("charger_sources_v1", null)
            ?: return setOf(ChargerSourceId.REGISTRY, ChargerSourceId.OVERPASS)
        return raw.mapNotNull { name -> runCatching { ChargerSourceId.valueOf(name) }.getOrNull() }
            .toSet()
            .ifEmpty { setOf(ChargerSourceId.REGISTRY) }
    }

    fun setSourceEnabled(id: ChargerSourceId, enabled: Boolean) {
        val next = enabledSources().toMutableSet()
        if (enabled) next.add(id) else if (next.size > 1) next.remove(id)
        prefs.edit().putStringSet("charger_sources_v1", next.map { it.name }.toSet()).apply()
    }

    fun ocmApiKey(): String = prefs.getString("ocm_api_key", "").orEmpty()

    fun saveOcmApiKey(key: String) {
        prefs.edit().putString("ocm_api_key", key.trim()).apply()
    }

    fun elevationOverlayEnabled(): Boolean = prefs.getBoolean("elevation_overlay", true)

    fun saveElevationOverlayEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("elevation_overlay", enabled).apply()
    }

    fun voiceGuidanceEnabled(): Boolean = prefs.getBoolean("voice_guidance", true)

    fun saveVoiceGuidanceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("voice_guidance", enabled).apply()
    }

    fun open24Only(): Boolean = prefs.getBoolean("filter_open_24", false)

    fun saveOpen24Only(enabled: Boolean) {
        prefs.edit().putBoolean("filter_open_24", enabled).apply()
    }

    fun activeOnly(): Boolean = prefs.getBoolean("filter_active_only", false)

    fun saveActiveOnly(enabled: Boolean) {
        prefs.edit().putBoolean("filter_active_only", enabled).apply()
    }

    fun obdProfile(): ObdProfile = ObdProfile.fromId(prefs.getString("obd_profile", null))

    fun saveObdProfile(profile: ObdProfile) {
        prefs.edit().putString("obd_profile", profile.id).apply()
    }

    fun obdDeviceAddress(): String = prefs.getString("obd_device_addr", "").orEmpty()

    fun saveObdDeviceAddress(address: String) {
        prefs.edit().putString("obd_device_addr", address.trim()).apply()
    }

    fun carHardwareReport(): al.udhembare.auto.CarHardwareReport? {
        val raw = prefs.getString("car_hw_report_v1", null) ?: return null
        return runCatching { al.udhembare.auto.CarHardwareReport.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun saveCarHardwareReport(report: al.udhembare.auto.CarHardwareReport) {
        prefs.edit().putString("car_hw_report_v1", report.toJson().toString()).apply()
    }

    companion object {
        val DEFAULT_SKOPJE = Geo.Point(41.9981, 21.4254)
    }
}
