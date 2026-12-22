package al.udhembare.auto.ev

import al.udhembare.auto.Station
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class CompatibleConnection(
    val powerKw: Double,
    val isDc: Boolean,
    val label: String,
)

data class Tariff(
    val currency: String,
    val energyPerKwh: Double,
    val perMinute: Double,
    val perSession: Double,
    val complete: Boolean,
    val sourceText: String,
)

data class SessionCost(
    val amount: Double,
    val currency: String,
    val complete: Boolean,
) {
    fun formatted(): String {
        val symbol = when (currency) {
            "EUR" -> "€"
            "GBP" -> "£"
            else -> " $currency"
        }
        val num = String.format(Locale.ROOT, "%.2f", amount)
        return if (currency == "EUR" || currency == "GBP") "$num$symbol" else "$num$symbol"
    }
}

/** Exact port of dist/energy.mjs charging & consumption physics. */
object EnergyModel {
    private val DC_TIERS = listOf(
        Triple(0.0, 50.0, 0.95),
        Triple(50.0, 80.0, 0.80),
        Triple(80.0, 90.0, 0.45),
        Triple(90.0, 100.0, 0.20),
    )

    fun energyForKm(
        km: Double,
        profile: VehicleProfile,
        ascentM: Double = 0.0,
        descentM: Double = 0.0,
        temperatureC: Double? = profile.temperatureC,
    ): Double {
        require(km.isFinite() && km >= 0.0) { "Mungon distanca rrugore." }
        val cold = if (temperatureC != null && temperatureC.isFinite()) {
            1.0 + min(0.35, max(0.0, 15.0 - temperatureC) * 0.012)
        } else {
            1.0
        }
        val base = km * profile.consumptionKwhPer100Km / 100.0 * cold
        val mass = profile.extraMassKg
        val gravity = if (mass != null) {
            max(0.0, ascentM) * mass * 9.80665 / (0.9 * 3_600_000.0) -
                max(0.0, descentM) * mass * 9.80665 * 0.6 / 3_600_000.0
        } else {
            0.0
        }
        return max(base * 0.15, base + gravity)
    }

    fun compatiblePower(station: Station, profile: VehicleProfile): CompatibleConnection? {
        val candidates = mutableListOf<CompatibleConnection>()
        if (station.maxDcKw() > 0.0) {
            candidates.add(CompatibleConnection(min(station.maxDcKw(), profile.maxDcKw), true, "CCS2"))
        }
        if (station.maxAcKw() > 0.0) {
            candidates.add(CompatibleConnection(min(station.maxAcKw(), profile.maxAcKw), false, "Type 2"))
        }
        // Fallback if legacy station record only had connectors string + max power
        if (candidates.isEmpty() && station.power() > 0.0) {
            if (station.connectors().contains("CCS2")) {
                candidates.add(CompatibleConnection(min(station.power(), profile.maxDcKw), true, "CCS2"))
            } else if (station.connectors().contains("Type 2")) {
                candidates.add(CompatibleConnection(min(station.power(), profile.maxAcKw), false, "Type 2"))
            }
        }
        return candidates.maxByOrNull { it.powerKw }
    }

    fun instantPowerKw(maxConnectionKw: Double, isDc: Boolean, socPercent: Double): Double {
        if (maxConnectionKw <= 0.0) return 0.0
        if (!isDc) return maxConnectionKw
        val factor = when {
            socPercent < 50.0 -> 0.95
            socPercent < 80.0 -> 0.80
            socPercent < 90.0 -> 0.45
            else -> 0.20
        }
        return maxConnectionKw * factor
    }

    fun chargingMinutes(
        profile: VehicleProfile,
        connection: CompatibleConnection,
        fromSoc: Double,
        toSoc: Double,
    ): Double {
        if (connection.powerKw <= 0.0 || toSoc <= fromSoc) return 0.0
        val tiers = if (connection.isDc) DC_TIERS else listOf(Triple(0.0, 100.0, 1.0))
        var minutes = 0.0
        for ((a, b, factor) in tiers) {
            val delta = max(0.0, min(toSoc, b) - max(fromSoc, a))
            if (delta > 0.0) {
                minutes += profile.usableKwh * delta / 100.0 / (connection.powerKw * factor * profile.efficiency) * 60.0
            }
        }
        return minutes
    }

    private val FREE_REGEX = Regex("^(?:pa pages[eë](?:,\\s*sipas regjistrit)?|free(?: charging)?|gratis)[.!]?$", RegexOption.IGNORE_CASE)
    private val UNSUPPORTED_REGEX = Regex("\\d\\s*[–—-]\\s*\\d|member|subscription|abonim|roaming|\\bfrom\\b|nga\\s+\\d", RegexOption.IGNORE_CASE)
    private val NEGATIVE_REGEX = Regex("(?:^|\\s)-\\s*\\d")
    private const val UNIT = "(EUR|€|RSD|BGN|MKD|ALL|BAM|RON|HRK|GBP|£)"

    private fun readRate(text: String, suffix: String): MatchResult? =
        Regex("(\\d+(?:\\.\\d+)?)\\s*$UNIT\\s*/\\s*$suffix", RegexOption.IGNORE_CASE).find(text)

    private fun currencyOf(match: MatchResult): String = when (val raw = match.groupValues[2]) {
        "€" -> "EUR"
        "£" -> "GBP"
        else -> raw.uppercase(Locale.ROOT)
    }

    fun parseTariff(value: String?): Tariff? {
        if (value.isNullOrBlank()) return null
        val s = value.replace(Regex("(\\d),(\\d)"), "$1.$2")
        if (FREE_REGEX.matches(s.trim())) {
            return Tariff("EUR", 0.0, 0.0, 0.0, true, s)
        }
        if (NEGATIVE_REGEX.containsMatchIn(s) || UNSUPPORTED_REGEX.containsMatchIn(s)) return null
        val kwhMatches = Regex("$UNIT\\s*/\\s*kWh", RegexOption.IGNORE_CASE).findAll(s).count()
        if (kwhMatches > 1) return null

        val energy = readRate(s, "kWh")
        val minute = readRate(s, "(?:min|minute|minut)")
        val hour = readRate(s, "(?:hour|or[eë]|h\\b)")
        val session = readRate(s, "(?:session|seanc|start)")
        val first = energy ?: minute ?: hour ?: session ?: return null
        val currency = currencyOf(first)
        if (listOfNotNull(energy, minute, hour, session).any { currencyOf(it) != currency }) return null

        var remainder = s
        for (match in listOfNotNull(energy, minute, hour, session)) {
            remainder = remainder.replace(match.value, "")
        }
        val extraUnparsed = Regex("park|idle|vat|tvsh|tax|only|vet[eë]m|discount|additional|shtes[eë]", RegexOption.IGNORE_CASE)
            .containsMatchIn(remainder) ||
            Regex("[+]\\s*\\d|\\d+(?:\\.\\d+)?\\s*$UNIT", RegexOption.IGNORE_CASE).containsMatchIn(remainder)

        return Tariff(
            currency = currency,
            energyPerKwh = energy?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0,
            perMinute = minute?.groupValues?.get(1)?.toDoubleOrNull()
                ?: hour?.groupValues?.get(1)?.toDoubleOrNull()?.div(60.0) ?: 0.0,
            perSession = session?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0,
            complete = !extraUnparsed && (energy != null || minute != null || hour != null),
            sourceText = s,
        )
    }

    fun sessionCost(tariff: Tariff?, gridKwh: Double, minutes: Double): SessionCost? {
        if (tariff == null || gridKwh < 0.0 || minutes < 0.0) return null
        return SessionCost(
            amount = gridKwh * tariff.energyPerKwh + minutes * tariff.perMinute + tariff.perSession,
            currency = tariff.currency,
            complete = tariff.complete,
        )
    }
}
