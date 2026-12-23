package al.udhembare.auto

import al.udhembare.auto.ui.MapPinRenderer
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MapPinRendererTest {
    @Test
    fun rendersNonEmptyBitmapsForPinsWaypointsAndWeatherPills() {
        val pin = MapPinRenderer.numberedPin("15", "#7C3AED", 29f, 2.5f)
        assertTrue(pin.width >= 36 && pin.height >= 36)

        val wp = MapPinRenderer.waypointPin("⚡1", "#38BDF8", "#0F2540", 2.5f)
        assertTrue(wp.width >= 52 && wp.height >= 52)

        val pill = MapPinRenderer.weatherPill("⚠ 5°", "#FEF3C7", "#D38B24", 2.5f)
        assertTrue(pill.width > pill.height)
    }
}
