package al.udhembare.auto;

import al.udhembare.auto.ev.*;
import android.Manifest;
import android.app.Application;
import android.content.Context;
import androidx.car.app.HandshakeInfo;
import androidx.car.app.model.*;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.car.app.navigation.model.PlaceListNavigationTemplate;
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate;
import androidx.car.app.navigation.model.RoutingInfo;
import androidx.car.app.testing.TestCarContext;
import androidx.test.core.app.ApplicationProvider;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CarUiTest {
    private TestCarContext context;

    private Station station(int i) {
        return new Station("node/" + i, "Karikues " + i, new Geo.Point(42, 21 + i * .001),
                "Shkup", "CCS2", 150, "0.45 EUR/kWh", "Operator", "24/7",
                "OpenStreetMap", "2026-11-03", i, 0, false);
    }

    private PlannedJourney sampleJourney(Station stopStation) {
        PlannedStop stop = new PlannedStop(stopStation, 20.0, 80.0, 26.0, 55.0,
                new SessionCost(22.0, "EUR", true), new CompatibleConnection(150.0, true, "CCS2"));
        return new PlannedJourney("Shkup", "Tiranë", new Geo.Point(41.99, 21.42), new Geo.Point(41.32, 19.81),
                80.0, 24.0, 245.0, 26.0, 320.0, 70.0, 55.0, new SessionCost(22.0, "EUR", true),
                List.of(stop), List.of(), PlanMode.TIME, "Audi e-tron 55", 8,
                List.of(new Geo.Point(41.99, 21.42), new Geo.Point(41.32, 19.81)), false);
    }

    private NavRoute sampleNavRoute() {
        NavTurn t1 = new NavTurn("↻", "Në rrethrrotullim, merr daljen 2", "E65",
                "Në rrethrrotullim, merr daljen 2 · E65", "roundabout", 0.4, new Geo.Point(41.99, 21.42));
        NavTurn t2 = new NavTurn("⚑", "Mbërrin në destinacion", "",
                "Mbërrin në destinacion", "arrive", 12.0, new Geo.Point(41.32, 19.81));
        return new NavRoute("E65", List.of(new Geo.Point(41.99, 21.42), new Geo.Point(41.32, 19.81)),
                new double[]{0.0, 12.0}, List.of(t1, t2), 12.0, 900.0);
    }

    @Before
    public void setup() {
        Context app = ApplicationProvider.getApplicationContext();
        Shadows.shadowOf((Application) app).denyPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION);
        context = TestCarContext.createCarContext(app);
        context.updateHandshakeInfo(new HandshakeInfo("test-host", 2));
    }

    @Test
    public void mapTemplateAcceptsNumberedBrowsablePlacesAndPagination() {
        List<Station> stations = new ArrayList<>();
        for (int i = 1; i <= 12; i++) stations.add(station(i));
        PlaceListMapTemplate template = (PlaceListMapTemplate) CarUi.results(
                context, new Repository.Result(stations, "Burimi"), false, "", 0, s -> {}, p -> {}, () -> {});
        assertNotNull(template.getItemList());
        assertTrue(template.getItemList().getItems().size() <= 6);
        Row row = (Row) template.getItemList().getItems().get(0);
        assertTrue(row.isBrowsable());
        assertNotNull(row.getMetadata().getPlace());
        assertFalse(template.isCurrentLocationEnabled());
    }

    @Test
    public void loadingErrorsAndStationDetailsRespectTemplateConstraints() {
        assertTrue(((PlaceListMapTemplate) CarUi.results(
                context, null, true, "", 0, s -> {}, p -> {}, () -> {})).isLoading());
        PlaceListMapTemplate error = (PlaceListMapTemplate) CarUi.results(
                context, null, false, "Pa internet", 0, s -> {}, p -> {}, () -> {});
        assertEquals(0, error.getItemList().getItems().size());
        PaneTemplate detail = (PaneTemplate) CarUi.detail(context, station(1), "Status i pakonfirmuar");
        assertEquals(2, detail.getPane().getActions().size());
        assertEquals(3, detail.getPane().getRows().size());
        PaneTemplate inCarDetail = (PaneTemplate) CarUi.detail(context, station(1), "Note", () -> {});
        assertEquals(2, inCarDetail.getPane().getActions().size());
        assertEquals("Nisu këtu", inCarDetail.getPane().getActions().get(0).getTitle().toString());
    }

    @Test
    public void phoneSettingsAndManualRoutePersistAcrossRepositoryInstances() {
        Repository a = new Repository(context);
        a.saveOptions(new SearchOptions(.3, 150, "CCS2"), NavigationTarget.GOOGLE_MAPS);
        a.saveTrip(new Geo.Point(42, 21), new Geo.Point(43, 22), "Rruga ime");
        Repository b = new Repository(context);
        assertEquals(.3, b.options().radiusKm(), 0);
        assertEquals("CCS2", b.options().connector());
        assertEquals(NavigationTarget.GOOGLE_MAPS, b.navigation());
        assertEquals(43, b.trip().end().lat(), 0);
    }

    @Test
    public void journeyStopsTemplateRendersSocAndRespectsHostLimits() {
        PlannedJourney journey = sampleJourney(station(1));
        PlaceListMapTemplate template = (PlaceListMapTemplate) CarUi.journeyStops(
                context, journey, 0, s -> {}, p -> {});
        assertEquals(1, template.getItemList().getItems().size());
        Row row = (Row) template.getItemList().getItems().get(0);
        assertTrue(row.getTexts().get(0).toString().contains("20% → 80%"));
    }

    @Test
    public void wazeNavigationTemplateSupportsIdleAndActiveTurnByTurnWithMapControls() {
        ActionStrip strip = new ActionStrip.Builder()
                .addAction(new Action.Builder().setTitle("Kërko").setOnClickListener(() -> {}).build())
                .addAction(new Action.Builder().setTitle("CCS 150+").setOnClickListener(() -> {}).build())
                .build();

        NavigationTemplate idle = CarUi.navTemplate(
                context, null, null, null, false, strip, () -> {}, () -> {}, () -> {}, p -> {});
        assertNull(idle.getNavigationInfo());
        assertNotNull(idle.getMapActionStrip());
        assertEquals(4, idle.getMapActionStrip().getActions().size());

        NavRoute route = sampleNavRoute();
        PlannedJourney journey = sampleJourney(station(1));
        NavProgress progress = new NavProgress(0.1, 0.0, route.getTurns().get(0), 0.3,
                11.9, 890.0, 120.0, false, false);

        NavigationTemplate active = CarUi.navTemplate(
                context, progress, route, journey, false, strip, () -> {}, () -> {}, () -> {}, p -> {});
        assertTrue(active.getNavigationInfo() instanceof RoutingInfo);
        assertNotNull(active.getDestinationTravelEstimate());
        RoutingInfo info = (RoutingInfo) active.getNavigationInfo();
        assertNotNull(info.getCurrentStep());
        assertNotNull(info.getNextStep());
    }

    @Test
    public void routePreviewAndChargersOverlayRespectAndroidAutoLimits() {
        NavRoute route = sampleNavRoute();
        PlannedJourney journey = sampleJourney(station(1));
        RouteOption opt1 = new RouteOption("r1", "Më e shpejta", "E65", route, journey,
                null, null, List.of(station(1)), "OK", false);
        RouteOption opt2 = new RouteOption("r2", "Më e shkurtra", "A1", route, journey,
                null, null, List.of(station(2)), "OK", false);

        RoutePreviewNavigationTemplate preview = CarUi.routePreview(
                context, List.of(opt1, opt2), 0, false, "", i -> {}, () -> {});
        assertEquals(2, preview.getItemList().getItems().size());
        assertEquals("Nisu", preview.getNavigateAction().getTitle().toString());

        List<Station> many = new ArrayList<>();
        for (int i = 1; i <= 10; i++) many.add(station(i));
        PlaceListNavigationTemplate overlay = CarUi.chargersOverlay(
                context, new Repository.Result(many, "OK"), false, "", 0,
                "CCS i shpejtë", s -> {}, p -> {}, () -> {});
        assertTrue(overlay.getItemList().getItems().size() <= 6);
        assertNotNull(overlay.getActionStrip());
    }

    @Test
    public void searchOptionsMatchesFiltersRouteChargersByConnectorAndPower() {
        Station fastDc = new Station("dc1", "DC 180", new Geo.Point(42, 21), "Shkup",
                "CCS2", 180, "", "Fines", "24/7", "Live", "2026-12-01", 1, 0, true, 180, 0);
        Station ac22 = new Station("ac1", "AC 22", new Geo.Point(42, 21), "Shkup",
                "Type 2", 22, "", "EV", "24/7", "OSM", "2026-12-01", 1, 0, true, 0, 22);

        SearchOptions ccs150 = new SearchOptions(15, 150, "CCS2");
        assertTrue(ccs150.matches(fastDc));
        assertFalse(ccs150.matches(ac22));

        SearchOptions type2 = new SearchOptions(15, 11, "Type 2");
        assertFalse(type2.matches(fastDc));
        assertTrue(type2.matches(ac22));

        SearchOptions any = new SearchOptions(15, 0, "Të dy");
        assertTrue(any.matches(fastDc));
        assertTrue(any.matches(ac22));
    }

    @Test
    public void carInfoTemplateAndHardwareReportFormatProperly() {
        CarHardwareReport report = new CarHardwareReport(
                true, 5, "✓ Audi e-tron 55 2022", "✓ 74% live", "✓ 260 km live",
                "✓ CCS2 / Type 2", "✕ Nuk jepet nga makina", "✕ Nuk jepet nga makina",
                74.0, 260.0, 1000L
        );
        assertEquals(4, report.supportedCount());
        CarHardwareReport roundTrip = CarHardwareReport.Companion.fromJson(report.toJson());
        assertEquals(74.0, roundTrip.getLiveBatteryPercent(), 0.01);
        PaneTemplate tpl = CarUi.carInfoTemplate(context, report, () -> {});
        assertEquals(3, tpl.getPane().getRows().size());
        assertTrue(tpl.getTitle().toString().contains("4/6"));
    }
}
