package al.udhembare.auto

import al.udhembare.auto.ev.AdaptivePlanner
import al.udhembare.auto.ev.CompatibleConnection
import al.udhembare.auto.ev.ObdProfile
import al.udhembare.auto.ev.PlanMode
import al.udhembare.auto.ev.PlannedJourney
import al.udhembare.auto.ev.PlannedStop
import al.udhembare.auto.ev.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveTelemetryTest {
    private val etron = VehicleProfile.PRESETS.first() // Audi e-tron 55 (86.5 kWh, 15% reserve)

    private fun alongStation(id: String, name: String, progressKm: Double, kw: Double): Station =
        Station(
            id, name, Geo.Point(41.8, 20.8), "", "CCS2", kw, "", "EV", "24/7",
            "OSM", "2026-12-01", 0.5, progressKm, true, kw, 0.0,
        )

    @Test
    fun adaptivePlannerMarksReachableStopAsOk() {
        val target = alongStation("s2", "Fines Elbasan", 140.0, 150.0)
        val journey = PlannedJourney(
            "Shkup", "Tiranë", Geo.Point(41.99, 21.42), Geo.Point(41.32, 19.81),
            80.0, 25.0, 240.0, 20.0, 300.0, 60.0, 20.0, null,
            listOf(PlannedStop(target, 25.0, 80.0, 20.0, 40.0, null, CompatibleConnection(150.0, true, "CCS2"))),
            emptyList(), PlanMode.TIME, etron.name, 5, emptyList(), false,
        )

        val result = AdaptivePlanner.evaluate(
            progressKm = 20.0,
            totalRouteKm = 300.0,
            journey = journey,
            corridorStations = listOf(target),
            vehicle = etron,
            liveSocPercent = 70.0,
            liveConsumptionKwhPer100Km = 22.0,
        )
        assertTrue(result.reachable)
        assertEquals("Fines Elbasan", result.targetLabel)
    }

    @Test
    fun adaptivePlannerProposesCloserReachableChargerWhenConsumptionSpikes() {
        val closer = alongStation("s1", "Tetovë Ultra 150", 75.0, 150.0)
        val tooFar = alongStation("s2", "Elbasan 150", 190.0, 150.0)
        val journey = PlannedJourney(
            "Shkup", "Tiranë", Geo.Point(41.99, 21.42), Geo.Point(41.32, 19.81),
            50.0, 20.0, 240.0, 20.0, 300.0, 60.0, 20.0, null,
            listOf(PlannedStop(tooFar, 20.0, 80.0, 20.0, 40.0, null, CompatibleConnection(150.0, true, "CCS2"))),
            emptyList(), PlanMode.TIME, etron.name, 5, emptyList(), false,
        )

        // Low live battery (42%) + high cold/highway consumption (32 kWh/100km) cannot reach 190 km!
        val result = AdaptivePlanner.evaluate(
            progressKm = 10.0,
            totalRouteKm = 300.0,
            journey = journey,
            corridorStations = listOf(closer, tooFar),
            vehicle = etron,
            liveSocPercent = 42.0,
            liveConsumptionKwhPer100Km = 32.0,
        )
        assertFalse(result.reachable)
        assertNotNull(result.suggestedReplacement)
        assertEquals("s1", result.suggestedReplacement?.id())
        assertTrue(result.message.contains("Tetovë Ultra 150"))
    }

    @Test
    fun obdSocParserHandlesGenericAndAudiUdsResponses() {
        val genericSoc = AdaptivePlanner.parseObdSoc("41 5B CC >", ObdProfile.GENERIC_EV)
        assertNotNull(genericSoc)
        assertEquals(80.0, genericSoc!!, 0.5)

        val audiSoc = AdaptivePlanner.parseObdSoc("62 02 8C C8 >", ObdProfile.AUDI_VW_MEB)
        assertNotNull(audiSoc)
        assertEquals(80.0, audiSoc!!, 0.5)

        assertEquals(null, AdaptivePlanner.parseObdSoc("NO DATA >", ObdProfile.GENERIC_EV))
    }
}
