package al.udhembare.auto.ev

import org.json.JSONObject

data class VehicleProfile(
    val id: String = "audi-etron-55",
    val name: String = "Audi e-tron 55 quattro",
    val brand: String = "Audi",
    val usableKwh: Double = 86.5,
    val socPercent: Double = 80.0,
    val minReservePercent: Double = 15.0,
    val consumptionKwhPer100Km: Double = 22.8,
    val maxDcKw: Double = 155.0,
    val maxAcKw: Double = 11.0,
    val efficiency: Double = 0.90,
    val extraMassKg: Double? = null,
    val temperatureC: Double? = null,
) {
    fun validated(): VehicleProfile {
        val cap = usableKwh.coerceIn(10.0, 250.0)
        val res = minReservePercent.coerceIn(5.0, 50.0)
        val soc = socPercent.coerceIn(0.0, 100.0)
        val cons = consumptionKwhPer100Km.coerceIn(5.0, 60.0)
        val dc = maxDcKw.coerceIn(10.0, 500.0)
        val ac = maxAcKw.coerceIn(1.0, 43.0)
        val mass = extraMassKg?.takeIf { it.isFinite() && it >= 500.0 && it <= 5000.0 }
        val temp = temperatureC?.takeIf { it.isFinite() && it >= -50.0 && it <= 55.0 }
        return copy(
            name = name.trim().ifEmpty { "Vetura ime EV" }.take(80),
            brand = brand.trim().ifEmpty { "EV" }.take(40),
            usableKwh = cap,
            socPercent = soc,
            minReservePercent = res,
            consumptionKwhPer100Km = cons,
            maxDcKw = dc,
            maxAcKw = ac,
            extraMassKg = mass,
            temperatureC = temp,
        )
    }

    /** Estimated remaining range in km down to 0% (or to reserve if aboveReserve=true). */
    fun estimatedRangeKm(aboveReserve: Boolean = false): Double {
        val usablePercent = if (aboveReserve) (socPercent - minReservePercent).coerceAtLeast(0.0) else socPercent
        val availableKwh = usableKwh * usablePercent / 100.0
        val cold = temperatureC?.let { 1.0 + (15.0 - it).coerceAtLeast(0.0).times(0.012).coerceAtMost(0.35) } ?: 1.0
        val effectiveCons = consumptionKwhPer100Km * cold
        return if (effectiveCons > 0) availableKwh / effectiveCons * 100.0 else 0.0
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("brand", brand)
        put("usableKwh", usableKwh)
        put("socPercent", socPercent)
        put("minReservePercent", minReservePercent)
        put("consumptionKwhPer100Km", consumptionKwhPer100Km)
        put("maxDcKw", maxDcKw)
        put("maxAcKw", maxAcKw)
        put("efficiency", efficiency)
        if (extraMassKg != null) put("extraMassKg", extraMassKg)
        if (temperatureC != null) put("temperatureC", temperatureC)
    }

    companion object {
        fun fromJson(json: JSONObject): VehicleProfile = VehicleProfile(
            id = json.optString("id", "custom"),
            name = json.optString("name", "Vetura ime EV"),
            brand = json.optString("brand", "EV"),
            usableKwh = json.optDouble("usableKwh", 70.0),
            socPercent = json.optDouble("socPercent", 80.0),
            minReservePercent = json.optDouble("minReservePercent", 15.0),
            consumptionKwhPer100Km = json.optDouble("consumptionKwhPer100Km", 18.0),
            maxDcKw = json.optDouble("maxDcKw", 150.0),
            maxAcKw = json.optDouble("maxAcKw", 11.0),
            efficiency = json.optDouble("efficiency", 0.90).coerceIn(0.7, 1.0),
            extraMassKg = if (json.has("extraMassKg") && !json.isNull("extraMassKg")) json.optDouble("extraMassKg") else null,
            temperatureC = if (json.has("temperatureC") && !json.isNull("temperatureC")) json.optDouble("temperatureC") else null,
        ).validated()

        val PRESETS: List<VehicleProfile> = listOf(
            VehicleProfile("audi-etron-55", "Audi e-tron 55 quattro", "Audi", 86.5, 80.0, 15.0, 22.8, 155.0, 11.0),
            VehicleProfile("audi-etron-50", "Audi e-tron 50 quattro", "Audi", 64.7, 80.0, 15.0, 21.8, 120.0, 11.0),
            VehicleProfile("audi-q8-etron-55", "Audi Q8 e-tron 55", "Audi", 106.0, 80.0, 15.0, 21.5, 170.0, 11.0),
            VehicleProfile("audi-q8-etron-50", "Audi Q8 e-tron 50", "Audi", 89.0, 80.0, 15.0, 20.8, 150.0, 11.0),
            VehicleProfile("tesla-m3-lr", "Tesla Model 3 LR", "Tesla", 75.0, 80.0, 12.0, 15.4, 250.0, 11.0),
            VehicleProfile("tesla-my-lr", "Tesla Model Y LR", "Tesla", 75.0, 80.0, 12.0, 17.3, 250.0, 11.0),
            VehicleProfile("vw-id3-pro", "VW ID.3 Pro (58 kWh)", "VW", 58.0, 80.0, 15.0, 16.5, 120.0, 11.0),
            VehicleProfile("vw-id4-pro", "VW ID.4 Pro (77 kWh)", "VW", 77.0, 80.0, 15.0, 18.6, 175.0, 11.0),
            VehicleProfile("hyundai-ioniq5-lr", "Hyundai Ioniq 5 LR", "Hyundai", 74.0, 80.0, 15.0, 18.2, 233.0, 11.0),
            VehicleProfile("kia-ev6-lr", "Kia EV6 Long Range", "Kia", 74.0, 80.0, 15.0, 17.8, 233.0, 11.0),
            VehicleProfile("bmw-i4-40", "BMW i4 eDrive40", "BMW", 80.7, 80.0, 15.0, 17.5, 205.0, 11.0),
            VehicleProfile("bmw-ix-40", "BMW iX xDrive40", "BMW", 71.0, 80.0, 15.0, 20.4, 150.0, 11.0),
            VehicleProfile("mg4-64", "MG4 Electric (64 kWh)", "MG", 61.7, 80.0, 15.0, 17.0, 140.0, 11.0),
            VehicleProfile("dacia-spring", "Dacia Spring Electric", "Dacia", 26.8, 80.0, 15.0, 14.5, 34.0, 6.6),
        )
    }
}
