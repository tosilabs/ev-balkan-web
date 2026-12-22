package al.udhembare.auto

import al.udhembare.auto.ev.CompatibleConnection
import al.udhembare.auto.ev.EnergyModel
import al.udhembare.auto.ev.JourneyPlanner
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JourneyPlannerTest {
    private val eTron55 = VehicleProfile.PRESETS.first { it.id == "audi-etron-55" }

    private fun charger(
        id: String,
        progressKm: Double,
        powerKw: Double,
        tariff: String = "0.40 EUR/kWh",
        provider: String = "EV Balkan",
    ): Station = Station(
        id, "Karikues $id", Geo.Point(41.5, 20.5 + progressKm * 0.005),
        "Rruga", "CCS2", powerKw, tariff, provider, "24/7",
        "OpenStreetMap", "2026-11-06", 0.5, progressKm, true, powerKw, 0.0,
    )

    @Test
    fun coldPenaltyAndChargingCurveSlowdownWorkAsExpected() {
        val warm = EnergyModel.energyForKm(100.0, eTron55, temperatureC = 20.0)
        val cold = EnergyModel.energyForKm(100.0, eTron55, temperatureC = 0.0)
        assertTrue("Cold weather must increase energy consumption", cold > warm)

        val conn = CompatibleConnection(150.0, true, "CCS2")
        val low = EnergyModel.chargingMinutes(eTron55, conn, 20.0, 50.0)
        val high = EnergyModel.chargingMinutes(eTron55, conn, 70.0, 100.0)
        assertTrue("Charging 70->100% must take much longer than 20->50%", high > low * 1.8)
    }

    @Test
    fun tariffParsingSupportsEurAndFreeAndCalculatesCost() {
        val paid = EnergyModel.parseTariff("0,45 €/kWh")
        assertNotNull(paid)
        assertEquals("EUR", paid!!.currency)
        assertEquals(0.45, paid.energyPerKwh, 1e-6)
        assertTrue(paid.complete)

        val cost = EnergyModel.sessionCost(paid, 40.0, 20.0)
        assertNotNull(cost)
        assertEquals(18.0, cost!!.amount, 1e-6)
        assertEquals("18.00€", cost.formatted())

        val free = EnergyModel.parseTariff("Pa pagesë")
        assertNotNull(free)
        assertEquals(0.0, free!!.energyPerKwh, 1e-6)
    }

    @Test
    fun optimizerPlansMultiStopTripAndBuildsSocCurveAndSerializes() {
        val lowStart = eTron55.copy(socPercent = 55.0, minReservePercent = 15.0)
        val stations = listOf(
            charger("s1", 120.0, 150.0, "0.40 EUR/kWh"),
            charger("s2", 240.0, 180.0, "0.45 EUR/kWh"),
        )
        val matrix = JourneyPlanner.estimateMatrix(360.0, 270.0, stations)
        val plan = JourneyPlanner.optimize(
            originLabel = "Shkup",
            destinationLabel = "Tiranë",
            origin = Geo.Point(41.9981, 21.4254),
            destination = Geo.Point(41.3275, 19.8187),
            profile = lowStart,
            candidates = stations,
            matrix = matrix,
            routeKm = 360.0,
            mode = PlanMode.TIME,
        )
        assertTrue("Trip exceeding range must include at least one stop", plan.stops.isNotEmpty())
        assertTrue("Arrival SoC must respect reserve", plan.arrivalSoc + 1e-6 >= lowStart.minReservePercent)
        assertTrue("SoC curve must have charging stop jumps", plan.socCurve().any { it.isChargingStop })

        val restored = PlannedJourney.fromJson(plan.toJson())
        assertEquals(plan.stops.size, restored.stops.size)
        assertEquals(plan.originLabel, restored.originLabel)
        assertEquals(plan.arrivalSoc, restored.arrivalSoc, 1e-4)
    }

    @Test
    fun operatorInitialsIgnoresPunctuation() {
        val s = charger("ich", 10.0, 50.0, provider = "iCharge (AL)")
        val initials = s.operatorInitials()
        assertTrue("Initials must not contain parentheses: $initials", !initials.contains("("))
        assertEquals("IA", initials)
    }

    @Test
    fun terrainServiceSmoothsSpikesAndClassifiesGrades() {
        val line = listOf(Geo.Point(42.0, 21.0), Geo.Point(42.0, 21.1))
        val samples = al.udhembare.auto.ev.TerrainService.sampleRoute(line, spacingKm = 2.0, maxPoints = 5)
        val profile = al.udhembare.auto.ev.TerrainService.makeProfile(
            samples = samples,
            rawElevations = listOf(200.0, 350.0, 400.0, 450.0, 300.0),
            sources = listOf("Open-Meteo"),
        )
        assertTrue("Profile must have positive ascent", profile.ascentM > 0.0)
        assertTrue("Profile must have positive descent", profile.descentM > 0.0)
        assertEquals(al.udhembare.auto.ev.TerrainGrade.HIGH, al.udhembare.auto.ev.TerrainGrade.classify(5.0))
        assertEquals(al.udhembare.auto.ev.TerrainGrade.DOWN, al.udhembare.auto.ev.TerrainGrade.classify(-3.0))
        assertEquals(al.udhembare.auto.ev.TerrainGrade.LEVEL, al.udhembare.auto.ev.TerrainGrade.classify(0.5))
    }

    @Test
    fun navigationCoreTranslatesAlbanianInstructionsAndMatchesOperators() {
        val maneuver = org.json.JSONObject().put("type", "roundabout").put("exit", 2)
        val (icon, instr, full) = al.udhembare.auto.ev.NavigationCore.turnInstruction(maneuver, "Rruga e Kombit")
        assertEquals("⟳", icon)
        assertTrue(instr.contains("daljen 2"))
        assertTrue(full.contains("Rruga e Kombit"))

        val evn = charger("evn", 5.0, 150.0, provider = "EVN Macedonia")
        val op = al.udhembare.auto.ev.matchOperator(evn)
        assertNotNull(op)
        assertEquals("evn-mk", op!!.id)
    }
}
