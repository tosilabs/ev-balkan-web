package al.udhembare.auto;

import al.udhembare.auto.ev.AlternativesResult;
import al.udhembare.auto.ev.NavProgress;
import al.udhembare.auto.ev.NavRoute;
import al.udhembare.auto.ev.NavigationCore;
import al.udhembare.auto.ev.PlannedJourney;
import al.udhembare.auto.ev.PlannedStop;
import al.udhembare.auto.ev.RouteOption;
import android.Manifest;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.car.app.*;
import androidx.car.app.model.*;
import androidx.car.app.navigation.NavigationManager;
import androidx.car.app.navigation.NavigationManagerCallback;
import androidx.car.app.navigation.model.Trip;
import androidx.car.app.validation.HostValidator;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * Waze-style Android Auto CarAppService in CATEGORY_NAVIGATION.
 * Renders a live full-screen MapLibre GL vector map via CarMapRenderer directly onto the car Surface,
 * with NavigationTemplate turn cards, TravelEstimate ETA pill, RoutePreviewNavigationTemplate
 * route alternatives, and PlaceListNavigationTemplate charger overlays.
 */
public final class EvCarService extends CarAppService {
    @Override
    @NonNull
    public HostValidator createHostValidator() {
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR;
        }
        return new HostValidator.Builder(this)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build();
    }

    @Override
    @NonNull
    public Session onCreateSession() {
        return new EvSession();
    }

    static final class EvSession extends Session {
        final Handler main = new Handler(Looper.getMainLooper());
        final ExecutorService io = Executors.newSingleThreadExecutor();
        CarMapRenderer mapRenderer;
        NavigationManager navManager;
        LocationListener locationListener;
        LocationManager locationManager;

        Geo.Point currentPoint;
        double currentBearing = 0.0;
        double currentSpeedMps = 0.0;
        boolean hasGpsFix = false;
        boolean navigating = false;
        boolean panMode = false;

        List<Station> mapStations = List.of();
        List<Station> rawRouteStations = List.of();
        List<RouteOption> previewOptions = List.of();
        int previewIndex = 0;
        PlannedJourney activeJourney;
        NavRoute activeRoute;
        NavProgress navProgress;
        double lastProgressKm = 0.0;

        WazeNavScreen rootScreen;
        CarHardwareProbe hardwareProbe;
        CarHardwareReport carReport = new CarHardwareReport();
        CarInfoScreen activeCarInfoScreen;

        EvSession() {
            getLifecycle().addObserver((LifecycleEventObserver) (source, event) -> {
                if (event == Lifecycle.Event.ON_DESTROY) {
                    stopLocationUpdates();
                    if (hardwareProbe != null) hardwareProbe.stop();
                    if (navigating && navManager != null) {
                        try { navManager.navigationEnded(); } catch (RuntimeException ignored) {}
                    }
                    if (mapRenderer != null) mapRenderer.release();
                    io.shutdownNow();
                }
            });
        }

        @Override
        @NonNull
        public Screen onCreateScreen(@NonNull Intent intent) {
            CarContext c = getCarContext();
            currentPoint = CarDataBridge.loadLastCenter(c);
            activeJourney = CarDataBridge.loadActiveJourney(c);

            mapRenderer = new CarMapRenderer(c);
            mapRenderer.attach();
            mapRenderer.updateTheme(c.isDarkMode());
            mapRenderer.updatePosition(currentPoint, currentBearing, 0.0);
            mapRenderer.updateData(mapStations, previewOptions, previewIndex, activeJourney);

            hardwareProbe = new CarHardwareProbe(c, report -> {
                carReport = report;
                if (activeCarInfoScreen != null) activeCarInfoScreen.invalidate();
                return kotlin.Unit.INSTANCE;
            });
            hardwareProbe.start();

            try {
                navManager = c.getCarService(NavigationManager.class);
                navManager.setNavigationManagerCallback(new NavigationManagerCallback() {
                    @Override
                    public void onStopNavigation() {
                        stopNavigation();
                    }

                    @Override
                    public void onAutoDriveEnabled() {
                        // Headless desktop head unit auto-drive hook
                    }
                });
            } catch (RuntimeException ignored) {}

            startLocationUpdates();
            preloadNearby();

            rootScreen = new WazeNavScreen(c, this);
            return rootScreen;
        }

        @Override
        public void onCarConfigurationChanged(@NonNull Configuration newConfiguration) {
            super.onCarConfigurationChanged(newConfiguration);
            if (mapRenderer != null) {
                mapRenderer.updateTheme(getCarContext().isDarkMode());
            }
        }

        void preloadNearby() {
            Geo.Point center = currentPoint;
            SearchOptions opts = new Repository(getCarContext()).options();
            io.submit(() -> {
                try {
                    Repository.Result res = CarDataBridge.searchNearby(
                            getCarContext(),
                            center,
                            new SearchOptions(Math.max(15.0, opts.radiusKm()), opts.minPowerKw(), opts.connector())
                    );
                    main.post(() -> {
                        if (!res.stations().isEmpty()) {
                            mapStations = res.stations();
                            syncMap();
                        }
                    });
                } catch (Exception ignored) {}
            });
        }

        List<Station> filterByUserOptions(List<Station> stations) {
            if (stations == null || stations.isEmpty()) return List.of();
            SearchOptions opts = new Repository(getCarContext()).options();
            List<Station> out = new ArrayList<>();
            for (Station st : stations) {
                if (opts.matches(st)) out.add(st);
            }
            return out;
        }

        void reapplyFilters() {
            if (!rawRouteStations.isEmpty()) {
                mapStations = filterByUserOptions(rawRouteStations);
                syncMap();
            } else {
                preloadNearby();
            }
        }

        void syncMap() {
            if (mapRenderer != null) {
                mapRenderer.updateData(mapStations, previewOptions, previewIndex, activeJourney);
            }
        }

        void setPreview(List<RouteOption> options, int idx) {
            previewOptions = options == null ? List.of() : options;
            previewIndex = Math.max(0, Math.min(idx, Math.max(0, previewOptions.size() - 1)));
            if (!previewOptions.isEmpty()) {
                RouteOption opt = previewOptions.get(previewIndex);
                rawRouteStations = opt.getCorridorStations();
                mapStations = filterByUserOptions(rawRouteStations);
            }
            syncMap();
            if (mapRenderer != null && !previewOptions.isEmpty()) {
                mapRenderer.fitActiveRoute();
            }
        }

        void clearPreview() {
            previewOptions = List.of();
            previewIndex = 0;
            syncMap();
        }

        void startNavigation(NavRoute route, PlannedJourney journey, List<Station> stations) {
            if (route == null || route.getLine().isEmpty()) return;
            activeRoute = route;
            if (journey != null) {
                activeJourney = journey;
                CarDataBridge.saveActiveJourney(getCarContext(), journey);
            }
            if (stations != null && !stations.isEmpty()) {
                rawRouteStations = stations;
                mapStations = journey == null ? stations : filterByUserOptions(stations);
            }
            previewOptions = List.of();
            previewIndex = 0;
            navigating = true;
            panMode = false;
            lastProgressKm = 0.0;
            navProgress = NavigationCore.INSTANCE.progress(
                    route,
                    currentPoint != null ? currentPoint : route.getLine().get(0),
                    currentSpeedMps,
                    hasGpsFix ? currentBearing : null,
                    0.0
            );
            if (navManager != null) {
                try { navManager.navigationStarted(); } catch (RuntimeException ignored) {}
                pushTripUpdate();
            }
            syncMap();
            if (mapRenderer != null) {
                if (mapRenderer.is3d()) {
                    mapRenderer.setFollowUser(true);
                    mapRenderer.updatePosition(
                            currentPoint != null ? currentPoint : route.getLine().get(0),
                            navProgress.getBearingDeg(),
                            currentSpeedMps
                    );
                } else {
                    // Default flat 2D map: show full selected route + filtered EV chargers!
                    mapRenderer.setFollowUser(false);
                    mapRenderer.fitActiveRoute();
                }
            }
            if (rootScreen != null) {
                rootScreen.getScreenManager().popToRoot();
                rootScreen.invalidate();
            }
        }

        void stopNavigation() {
            navigating = false;
            activeRoute = null;
            navProgress = null;
            lastProgressKm = 0.0;
            if (navManager != null) {
                try { navManager.navigationEnded(); } catch (RuntimeException ignored) {}
            }
            syncMap();
            if (rootScreen != null) rootScreen.invalidate();
        }

        private void pushTripUpdate() {
            if (!navigating || navManager == null || navProgress == null || activeRoute == null) return;
            try {
                double stepKm = navProgress.getDistanceToTurnKm();
                long stepSec = Math.max(0L, Math.round(stepKm / Math.max(0.008, currentSpeedMps > 2.0 ? currentSpeedMps / 1000.0 : 0.015)));
                androidx.car.app.navigation.model.TravelEstimate stepEstimate =
                        new androidx.car.app.navigation.model.TravelEstimate.Builder(
                                CarUi.toCarDistance(stepKm),
                                DateTimeWithZone.create(System.currentTimeMillis() + stepSec * 1000L, TimeZone.getDefault())
                        )
                                .setRemainingTimeSeconds(stepSec)
                                .build();
                Trip.Builder tb = new Trip.Builder()
                        .addStep(CarUi.toCarStep(getCarContext(), navProgress.getNextTurn()), stepEstimate)
                        .setCurrentRoad(navProgress.getNextTurn().getRoad())
                        .addDestination(
                                new androidx.car.app.navigation.model.Destination.Builder()
                                        .setName(activeJourney != null
                                                ? activeJourney.getDestinationLabel()
                                                : "Destinacioni")
                                        .build(),
                                CarUi.toCarTravelEstimate(navProgress, activeJourney)
                        );
                navManager.updateTrip(tb.build());
            } catch (RuntimeException ignored) {}
        }

        private void startLocationUpdates() {
            CarContext c = getCarContext();
            if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
                    && c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            locationManager = (LocationManager) c.getSystemService(CarContext.LOCATION_SERVICE);
            if (locationManager == null) return;
            locationListener = new LocationListener() {
                @Override
                public void onLocationChanged(@NonNull Location location) {
                    currentPoint = new Geo.Point(location.getLatitude(), location.getLongitude());
                    hasGpsFix = true;
                    if (location.hasBearing()) currentBearing = location.getBearing();
                    if (location.hasSpeed()) currentSpeedMps = location.getSpeed();
                    CarDataBridge.saveLastCenter(c, currentPoint);

                    if (navigating && activeRoute != null) {
                        navProgress = NavigationCore.INSTANCE.progress(
                                activeRoute,
                                currentPoint,
                                currentSpeedMps,
                                location.hasBearing() ? (double) location.getBearing() : null,
                                lastProgressKm
                        );
                        lastProgressKm = navProgress.getProgressKm();
                        if (navProgress.getArrived()) {
                            CarToast.makeText(c, "Mbërrite në destinacion!", CarToast.LENGTH_LONG).show();
                            stopNavigation();
                        } else {
                            pushTripUpdate();
                            if (rootScreen != null) rootScreen.invalidate();
                        }
                    }
                    if (mapRenderer != null) {
                        double bearing = navProgress != null ? navProgress.getBearingDeg() : currentBearing;
                        mapRenderer.updatePosition(currentPoint, bearing, currentSpeedMps);
                    }
                }

                @Override public void onProviderDisabled(@NonNull String provider) {}
                @Override public void onProviderEnabled(@NonNull String provider) {}
                @Override public void onStatusChanged(String p, int s, Bundle b) {}
            };
            try {
                for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                    if (!locationManager.isProviderEnabled(provider)) continue;
                    if (provider.equals(LocationManager.GPS_PROVIDER)
                            && c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                        continue;
                    }
                    locationManager.requestLocationUpdates(provider, 1000L, 2f, locationListener, Looper.getMainLooper());
                }
            } catch (SecurityException ignored) {}
        }

        private void stopLocationUpdates() {
            if (locationManager != null && locationListener != null) {
                try { locationManager.removeUpdates(locationListener); } catch (SecurityException ignored) {}
            }
        }
    }

    /** Primary Waze-style full-screen map & active turn-by-turn navigation screen. */
    static final class WazeNavScreen extends Screen {
        final EvSession session;

        WazeNavScreen(CarContext c, EvSession session) {
            super(c);
            this.session = session;
        }

        @Override
        @NonNull
        public Template onGetTemplate() {
            CarContext c = getCarContext();
            ActionStrip.Builder strip = new ActionStrip.Builder();
            SearchOptions fastOpts = new SearchOptions(25.0, 150.0, "CCS2");

            if (session.navigating) {
                strip.addAction(new Action.Builder()
                        .setTitle("Ndal")
                        .setIcon(CarUi.icon(c, R.drawable.ic_aa_close))
                        .setOnClickListener(session::stopNavigation)
                        .build());
                strip.addAction(new Action.Builder()
                        .setTitle("CCS 150+")
                        .setIcon(CarUi.icon(c, R.drawable.ic_aa_bolt))
                        .setOnClickListener(() -> getScreenManager().push(
                                new ChargersOverlayScreen(c, session, fastOpts, null, "CCS i shpejtë · 150+ kW")))
                        .build());
                strip.addAction(new Action.Builder()
                        .setIcon(CarUi.icon(c, R.drawable.ic_aa_route))
                        .setOnClickListener(() -> {
                            if (session.activeJourney != null) {
                                getScreenManager().push(new JourneyStopsOverlayScreen(c, session, session.activeJourney));
                            } else {
                                getScreenManager().push(new PlaceSearchScreen(c, session));
                            }
                        })
                        .build());
                strip.addAction(new Action.Builder()
                        .setIcon(CarUi.icon(c, R.drawable.ic_aa_search))
                        .setOnClickListener(() -> getScreenManager().push(new PlaceSearchScreen(c, session)))
                        .build());
            } else {
                strip.addAction(new Action.Builder()
                        .setTitle("Kërko")
                        .setIcon(CarUi.icon(c, R.drawable.ic_aa_search))
                        .setOnClickListener(() -> getScreenManager().push(new PlaceSearchScreen(c, session)))
                        .build());
                strip.addAction(new Action.Builder()
                        .setTitle("CCS 150+")
                        .setIcon(CarUi.icon(c, R.drawable.ic_aa_bolt))
                        .setOnClickListener(() -> getScreenManager().push(
                                new ChargersOverlayScreen(c, session, fastOpts, null, "CCS i shpejtë · 150+ kW")))
                        .build());
                strip.addAction(new Action.Builder()
                        .setIcon(CarUi.icon(c, R.drawable.ic_aa_route))
                        .setOnClickListener(() -> {
                            PlannedJourney j = session.activeJourney != null
                                    ? session.activeJourney
                                    : CarDataBridge.loadActiveJourney(c);
                            if (j != null) {
                                session.activeJourney = j;
                                session.syncMap();
                                getScreenManager().push(new JourneyStopsOverlayScreen(c, session, j));
                            } else {
                                SearchOptions opts = new Repository(c).options();
                                getScreenManager().push(new ChargersOverlayScreen(c, session, opts, null, "Pranë meje"));
                            }
                        })
                        .build());
                strip.addAction(new Action.Builder()
                        .setIcon(CarUi.icon(c, R.drawable.ic_aa_tune))
                        .setOnClickListener(() -> getScreenManager().push(new FiltersScreen(c, session, 0)))
                        .build());
            }

            return CarUi.navTemplate(
                    c,
                    session.navigating ? session.navProgress : null,
                    session.navigating ? session.activeRoute : null,
                    session.activeJourney,
                    session.panMode,
                    strip.build(),
                    () -> { if (session.mapRenderer != null) session.mapRenderer.zoomBy(1.0); },
                    () -> { if (session.mapRenderer != null) session.mapRenderer.zoomBy(-1.0); },
                    () -> {
                        if (session.mapRenderer != null) {
                            session.mapRenderer.toggle3d();
                            CarToast.makeText(
                                    c,
                                    session.mapRenderer.is3d()
                                            ? "Pamje 3D e aktivizuar"
                                            : "Pamje 2D (hartë e zakonshme)",
                                    CarToast.LENGTH_SHORT
                            ).show();
                            if (!session.mapRenderer.is3d() && (session.navigating || !session.previewOptions.isEmpty())) {
                                session.mapRenderer.fitActiveRoute();
                            }
                        }
                    },
                    isPan -> {
                        session.panMode = isPan;
                        invalidate();
                    }
            );
        }
    }

    private abstract static class TaskScreen extends Screen {
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final Handler main = new Handler(Looper.getMainLooper());
        Future<?> pending;
        boolean closed, loading;
        String error = "";
        long request;

        TaskScreen(CarContext c) {
            super(c);
            getLifecycle().addObserver((LifecycleEventObserver) (source, event) -> {
                if (event == Lifecycle.Event.ON_DESTROY) {
                    closed = true;
                    request++;
                    if (pending != null) pending.cancel(true);
                    worker.shutdownNow();
                }
            });
        }

        <T> void task(Callable<T> work, Consumer<T> ok) {
            if (closed) return;
            if (pending != null) pending.cancel(true);
            loading = true;
            error = "";
            long token = ++request;
            invalidate();
            pending = worker.submit(() -> {
                try {
                    T value = work.call();
                    main.post(() -> {
                        if (!closed && token == request) {
                            loading = false;
                            ok.accept(value);
                            invalidate();
                        }
                    });
                } catch (Exception e) {
                    main.post(() -> {
                        if (!closed && token == request) {
                            loading = false;
                            error = e.getMessage() == null ? "Kërkimi dështoi." : e.getMessage();
                            invalidate();
                        }
                    });
                }
            });
        }
    }

    private static final class PlaceSearchScreen extends TaskScreen {
        final EvSession session;
        List<Repository.Place> places;

        PlaceSearchScreen(CarContext c, EvSession session) {
            super(c);
            this.session = session;
            this.places = CarDataBridge.searchPlaces(c, "");
        }

        @Override
        @NonNull
        public Template onGetTemplate() {
            SearchTemplate.Builder template = new SearchTemplate.Builder(new SearchTemplate.SearchCallback() {
                @Override
                public void onSearchSubmitted(@NonNull String text) {
                    String q = text.trim();
                    if (!q.isEmpty()) {
                        task(() -> CarDataBridge.searchPlaces(getCarContext(), q), v -> places = v);
                    }
                }
            }).setHeaderAction(Action.BACK)
              .setSearchHint("Ku po shkon? (qytet ose adresë)")
              .setLoading(loading);

            if (!loading) {
                ItemList.Builder rows = new ItemList.Builder()
                        .setNoItemsMessage(error.isEmpty() ? "Shkruaj destinacionin, pastaj kërko." : error);
                int max = Math.min(places.size(), CarUi.limit(getCarContext()));
                for (int i = 0; i < max; i++) {
                    Repository.Place place = places.get(i);
                    rows.addItem(new Row.Builder()
                            .setTitle(place.label())
                            .addText("Llogarit rrugët me karikues EV")
                            .setBrowsable(true)
                            .setOnClickListener(() -> getScreenManager().push(
                                    new RouteAlternativesScreen(getCarContext(), session, place)))
                            .build());
                }
                template.setItemList(rows.build());
            }
            return template.build();
        }
    }

    private static final class RouteAlternativesScreen extends TaskScreen {
        final EvSession session;
        final Repository.Place destination;
        List<RouteOption> options = List.of();
        int selectedIndex = 0;

        RouteAlternativesScreen(CarContext c, EvSession session, Repository.Place destination) {
            super(c);
            this.session = session;
            this.destination = destination;
            getLifecycle().addObserver((LifecycleEventObserver) (source, event) -> {
                if (event == Lifecycle.Event.ON_DESTROY && !session.navigating) {
                    session.clearPreview();
                }
            });
            load();
        }

        void load() {
            Geo.Point origin = session.currentPoint != null
                    ? session.currentPoint
                    : CarDataBridge.loadLastCenter(getCarContext());
            SearchOptions opts = new Repository(getCarContext()).options();
            task(
                    () -> CarDataBridge.planAlternatives(
                            getCarContext(),
                            session.hasGpsFix ? "Pozicioni im" : "Nisja",
                            destination.label(),
                            origin,
                            destination.point(),
                            Math.max(8.0, Math.min(25.0, opts.radiusKm()))
                    ),
                    (AlternativesResult res) -> {
                        options = res.getOptions();
                        selectedIndex = 0;
                        session.setPreview(options, 0);
                    }
            );
        }

        @Override
        @NonNull
        public Template onGetTemplate() {
            return CarUi.routePreview(
                    getCarContext(),
                    options,
                    selectedIndex,
                    loading,
                    error,
                    idx -> {
                        selectedIndex = idx;
                        session.setPreview(options, idx);
                        invalidate();
                    },
                    () -> {
                        if (options.isEmpty()) {
                            getScreenManager().pop();
                            return;
                        }
                        RouteOption chosen = options.get(Math.max(0, Math.min(selectedIndex, options.size() - 1)));
                        session.startNavigation(chosen.getNavRoute(), chosen.getJourney(), chosen.getCorridorStations());
                    }
            );
        }
    }

    private static final class ChargersOverlayScreen extends TaskScreen {
        final EvSession session;
        final SearchOptions options;
        final Geo.Point centerOverride;
        final String title;
        Repository.Result result;
        int page;

        ChargersOverlayScreen(CarContext c, EvSession session, SearchOptions options, Geo.Point centerOverride, String title) {
            super(c);
            this.session = session;
            this.options = options;
            this.centerOverride = centerOverride;
            this.title = title;
            load();
        }

        void load() {
            Geo.Point center = centerOverride != null ? centerOverride : session.currentPoint;
            task(
                    () -> CarDataBridge.searchNearby(getCarContext(), center, options),
                    v -> {
                        result = v;
                        page = 0;
                        if (!v.stations().isEmpty()) {
                            session.mapStations = v.stations();
                            session.syncMap();
                        }
                    }
            );
        }

        @Override
        @NonNull
        public Template onGetTemplate() {
            return CarUi.chargersOverlay(
                    getCarContext(),
                    result,
                    loading,
                    error,
                    page,
                    title,
                    s -> getScreenManager().push(new DetailScreen(getCarContext(), session, s, result == null ? "" : result.note())),
                    nextPage -> { page = nextPage; invalidate(); },
                    this::load
            );
        }
    }

    private static final class JourneyStopsOverlayScreen extends Screen {
        final EvSession session;
        final PlannedJourney journey;
        int page;

        JourneyStopsOverlayScreen(CarContext c, EvSession session, PlannedJourney journey) {
            super(c);
            this.session = session;
            this.journey = journey;
        }

        @Override
        @NonNull
        public Template onGetTemplate() {
            return CarUi.journeyStopsOverlay(
                    getCarContext(),
                    journey,
                    page,
                    (PlannedStop stop) -> {
                        String note = String.format(
                                Locale.ROOT,
                                "Plani ABRP: mbërrin %d%% → kariko deri %d%% (~%d min).",
                                (int) stop.getArrivalSoc(),
                                (int) stop.getTargetSoc(),
                                Math.max(1, (int) Math.round(stop.getChargeMinutes()))
                        );
                        getScreenManager().push(new DetailScreen(getCarContext(), session, stop.getStation(), note));
                    },
                    nextPage -> { page = nextPage; invalidate(); },
                    () -> getScreenManager().push(new PlaceSearchScreen(getCarContext(), session))
            );
        }
    }

    private static final class DetailScreen extends TaskScreen {
        final EvSession session;
        final Station station;
        final String note;

        DetailScreen(CarContext c, EvSession session, Station station, String note) {
            super(c);
            this.session = session;
            this.station = station;
            this.note = note;
        }

        @Override
        @NonNull
        public Template onGetTemplate() {
            if (loading) {
                return new MessageTemplate.Builder("Po llogaritet rruga drejt karikuesit…")
                        .setTitle(station.name())
                        .setHeaderAction(Action.BACK)
                        .setLoading(true)
                        .build();
            }
            return CarUi.detail(
                    getCarContext(),
                    station,
                    error.isEmpty() ? note : error,
                    () -> {
                        Geo.Point origin = session.currentPoint != null
                                ? session.currentPoint
                                : CarDataBridge.loadLastCenter(getCarContext());
                        task(
                                () -> CarDataBridge.fetchDirectRoute(getCarContext(), origin, station.point()),
                                navRoute -> session.startNavigation(navRoute, null, List.of(station))
                        );
                    }
            );
        }
    }

    static final class FiltersScreen extends Screen {
        final EvSession session;
        final int kind;
        FiltersScreen(CarContext c, EvSession session, int kind) { super(c); this.session = session; this.kind = kind; }

        @Override
        @NonNull
        public Template onGetTemplate() {
            Repository repo = new Repository(getCarContext());
            SearchOptions o = repo.options();
            ItemList.Builder list = new ItemList.Builder();
            String title = "Filtrat";
            if (kind == 0) {
                list.addItem(row("Të dhënat e makinës (Live)",
                        session != null ? session.carReport.supportedCount() + "/6 të disponueshme" : "Shiko sensorët",
                        () -> getScreenManager().push(new CarInfoScreen(getCarContext(), session))));
                list.addItem(row("Lidhësi", o.connector(), () -> getScreenManager().push(new FiltersScreen(getCarContext(), session, 1))));
                list.addItem(row("Fuqia minimale", o.minPowerKw() + " kW", () -> getScreenManager().push(new FiltersScreen(getCarContext(), session, 2))));
                list.addItem(row("Rrezja / korridori", o.radiusKm() + " km", () -> getScreenManager().push(new FiltersScreen(getCarContext(), session, 3))));
            } else {
                String[] values = kind == 1 ? new String[]{"Të dy", "CCS2", "Type 2"}
                        : kind == 2 ? new String[]{"0", "22", "50", "150", "300"}
                        : new String[]{"1", "5", "10", "25", "50"};
                title = kind == 1 ? "Lidhësi" : kind == 2 ? "Fuqia minimale" : "Rrezja / korridori";
                for (String value : values) {
                    String label = kind == 1 ? value : value + (kind == 2 ? " kW" : " km");
                    list.addItem(new Row.Builder().setTitle(label).setOnClickListener(() -> {
                        repo.saveOptions(new SearchOptions(
                                kind == 3 ? Double.parseDouble(value) : o.radiusKm(),
                                kind == 2 ? Double.parseDouble(value) : o.minPowerKw(),
                                kind == 1 ? value : o.connector()
                        ), repo.navigation());
                        if (session != null) session.reapplyFilters();
                        getScreenManager().pop();
                    }).build());
                }
            }
            return new ListTemplate.Builder().setTitle(title).setHeaderAction(Action.BACK).setSingleList(list.build()).build();
        }

        private static Row row(String title, String subtitle, Runnable click) {
            return new Row.Builder().setTitle(title).addText(subtitle).setBrowsable(true).setOnClickListener(click::run).build();
        }
    }

    static final class CarInfoScreen extends Screen {
        final EvSession session;

        CarInfoScreen(CarContext c, EvSession session) {
            super(c);
            this.session = session;
            getLifecycle().addObserver((LifecycleEventObserver) (source, event) -> {
                if (event == Lifecycle.Event.ON_RESUME && session != null) {
                    session.activeCarInfoScreen = this;
                } else if (event == Lifecycle.Event.ON_PAUSE && session != null && session.activeCarInfoScreen == this) {
                    session.activeCarInfoScreen = null;
                }
            });
        }

        @Override
        @NonNull
        public Template onGetTemplate() {
            CarHardwareReport report = session != null ? session.carReport : new CarHardwareReport();
            return CarUi.carInfoTemplate(getCarContext(), report, () -> {
                if (session != null && session.hardwareProbe != null) {
                    session.hardwareProbe.stop();
                    session.hardwareProbe.start();
                }
                invalidate();
            });
        }
    }
}
