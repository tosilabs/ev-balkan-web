package al.udhembare.auto;

import al.udhembare.auto.ev.NavProgress;
import al.udhembare.auto.ev.NavRoute;
import al.udhembare.auto.ev.NavTurn;
import al.udhembare.auto.ev.PlannedJourney;
import al.udhembare.auto.ev.PlannedStop;
import al.udhembare.auto.ev.RouteOption;
import android.Manifest;
import android.content.pm.PackageManager;
import android.text.SpannableString;
import android.text.Spanned;
import androidx.car.app.CarContext;
import androidx.car.app.constraints.ConstraintManager;
import androidx.car.app.model.*;
import androidx.car.app.navigation.model.Maneuver;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.car.app.navigation.model.PlaceListNavigationTemplate;
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate;
import androidx.car.app.navigation.model.RoutingInfo;
import androidx.car.app.navigation.model.Step;
import androidx.car.app.navigation.model.TravelEstimate;
import androidx.core.graphics.drawable.IconCompat;
import java.util.*;
import java.util.function.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CarUi {
    private static final Pattern EXIT_PATTERN = Pattern.compile("daljen\\s+(\\d+)");

    private CarUi() {}

    static int limit(CarContext context) {
        int value = 6;
        if (context.getCarAppApiLevel() >= 2) {
            try {
                value = context.getCarService(ConstraintManager.class)
                        .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST);
            } catch (RuntimeException ignored) {}
        }
        return Math.max(1, Math.min(6, value));
    }

    static CarIcon icon(CarContext c, int resId) {
        return new CarIcon.Builder(IconCompat.createWithResource(c, resId)).build();
    }

    /** Waze-style full-screen NavigationTemplate drawn over CarMapRenderer's MapLibre Surface. */
    static NavigationTemplate navTemplate(
            CarContext c,
            NavProgress progress,
            NavRoute route,
            PlannedJourney journey,
            boolean panMode,
            ActionStrip actionStrip,
            Runnable onZoomIn,
            Runnable onZoomOut,
            Runnable onToggle3d,
            Consumer<Boolean> onPanModeChanged
    ) {
        NavigationTemplate.Builder builder = new NavigationTemplate.Builder()
                .setActionStrip(actionStrip);

        if (progress != null && route != null) {
            builder.setBackgroundColor(CarColor.createCustom(0xFF0F2942, 0xFF0B1F33));
            Step currentStep = toCarStep(c, progress.getNextTurn());
            Distance stepDistance = toCarDistance(progress.getDistanceToTurnKm());
            RoutingInfo.Builder routing = new RoutingInfo.Builder()
                    .setCurrentStep(currentStep, stepDistance);

            NavTurn following = findFollowingTurn(route, progress.getNextTurn());
            if (following != null) {
                routing.setNextStep(toCarStep(c, following));
            }
            builder.setNavigationInfo(routing.build());
            builder.setDestinationTravelEstimate(toCarTravelEstimate(progress, journey));
        }

        if (c.getCarAppApiLevel() >= 2) {
            ActionStrip.Builder mapStrip = new ActionStrip.Builder()
                    .addAction(Action.PAN)
                    .addAction(new Action.Builder()
                            .setIcon(icon(c, R.drawable.ic_aa_zoom_in))
                            .setOnClickListener(onZoomIn::run)
                            .build())
                    .addAction(new Action.Builder()
                            .setIcon(icon(c, R.drawable.ic_aa_zoom_out))
                            .setOnClickListener(onZoomOut::run)
                            .build())
                    .addAction(new Action.Builder()
                            .setIcon(icon(c, R.drawable.ic_aa_layers))
                            .setOnClickListener(onToggle3d::run)
                            .build());

            builder.setMapActionStrip(mapStrip.build());
            builder.setPanModeListener(isPan -> {
                if (onPanModeChanged != null) onPanModeChanged.accept(isPan);
            });
            if (panMode) {
                builder.setBackgroundColor(CarColor.DEFAULT);
            }
        }
        return builder.build();
    }

    /** RoutePreviewNavigationTemplate with selectable Waze/Google Maps-style route alternatives. */
    static RoutePreviewNavigationTemplate routePreview(
            CarContext c,
            List<RouteOption> options,
            int selectedIndex,
            boolean loading,
            String error,
            IntConsumer onSelect,
            Runnable onStart
    ) {
        RoutePreviewNavigationTemplate.Builder builder = new RoutePreviewNavigationTemplate.Builder()
                .setTitle(loading ? "Po llogariten alternativat…" : "Zgjidh rrugën")
                .setHeaderAction(Action.BACK)
                .setLoading(loading);

        if (!loading) {
            ItemList.Builder rows = new ItemList.Builder()
                    .setNoItemsMessage(error == null || error.isEmpty()
                            ? "Nuk u gjetën itinerare." : error);
            if (options != null && !options.isEmpty()) {
                int max = Math.min(options.size(), 3);
                int safeIdx = Math.max(0, Math.min(selectedIndex, max - 1));
                rows.setSelectedIndex(safeIdx);
                rows.setOnSelectedListener(onSelect::accept);
                for (int i = 0; i < max; i++) {
                    RouteOption opt = options.get(i);
                    PlannedJourney j = opt.getJourney();
                    String title = opt.getLabel() + " · " + opt.getRoadSummary();
                    Distance dist = toCarDistance(opt.getNavRoute().getTotalKm());
                    long sec = Math.max(60L, Math.round(j.getTotalMinutes() * 60.0));
                    int stopCount = j.getStops().size();
                    String stopsText = stopCount == 0
                            ? "Pa ndalesa"
                            : (stopCount == 1 ? "1 ndalesë" : stopCount + " ndalesa");
                    SpannableString meta = new SpannableString(
                            "·  ·  · " + stopsText + " · Mbërrin " + (int) Math.round(j.getArrivalSoc()) + "%"
                    );
                    meta.setSpan(DurationSpan.create(sec), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    meta.setSpan(DistanceSpan.create(dist), 3, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

                    String line2;
                    if (opt.getReserveViolated()) {
                        line2 = "⚠ Rezerva e baterisë rrezikohet";
                    } else if (opt.getWeather() != null && opt.getWeather().getAvgTempC() != null) {
                        String adv = opt.getWeather().getAdvisories().isEmpty()
                                ? "Mot i mirë"
                                : opt.getWeather().getAdvisories().get(0).getLabel();
                        line2 = String.format(Locale.ROOT, "%.0f°C · %s", opt.getWeather().getAvgTempC(), adv);
                    } else if (j.getTotalCost() != null) {
                        line2 = "Kosto ~" + j.getTotalCost().formatted();
                    } else {
                        line2 = opt.getNote().isEmpty() ? "Rrugë e rekomanduar" : opt.getNote();
                    }

                    rows.addItem(new Row.Builder()
                            .setTitle(title)
                            .addText(meta)
                            .addText(line2)
                            .build());
                }
                builder.setNavigateAction(new Action.Builder()
                        .setTitle("Nisu")
                        .setOnClickListener(onStart::run)
                        .build());
            } else {
                builder.setNavigateAction(new Action.Builder()
                        .setTitle("Kthehu")
                        .setOnClickListener(onStart::run)
                        .build());
            }
            builder.setItemList(rows.build());
        }
        return builder.build();
    }

    /** PlaceListNavigationTemplate overlaying nearby/CCS/corridor EV chargers on the live MapLibre map. */
    static PlaceListNavigationTemplate chargersOverlay(
            CarContext c,
            Repository.Result result,
            boolean loading,
            String error,
            int page,
            String title,
            Consumer<Station> select,
            IntConsumer changePage,
            Runnable retry
    ) {
        PlaceListNavigationTemplate.Builder template = new PlaceListNavigationTemplate.Builder()
                .setTitle(title == null || title.isEmpty() ? "Karikuesit · Udhëmbarë" : title)
                .setHeaderAction(Action.BACK)
                .setLoading(loading);

        if (!loading) {
            ItemList.Builder rows = new ItemList.Builder()
                    .setNoItemsMessage(error == null || error.isEmpty()
                            ? "Nuk u gjetën pika me këta filtra." : error);
            int count = result == null ? 0 : result.stations().size();
            int pageLimit = limit(c);
            int start = Math.min(page * pageLimit, Math.max(0, count - 1));
            int end = Math.min(count, start + pageLimit);
            if (count > 0) template.setTitle((start + 1) + "–" + end + " nga " + count + " karikues");
            if (result != null) {
                for (int i = start; i < end; i++) {
                    Station s = result.stations().get(i);
                    Place place = new Place.Builder(CarLocation.create(s.point().lat(), s.point().lon()))
                            .setMarker(new PlaceMarker.Builder()
                                    .setLabel(Integer.toString(i - start + 1))
                                    .setColor(markerColorForPower(s.power()))
                                    .build())
                            .build();
                    rows.addItem(new Row.Builder()
                            .setTitle((i - start + 1) + ". " + s.name())
                            .addText(s.summary())
                            .addText(s.provider().isBlank() ? "Status i pakonfirmuar" : s.provider() + " · Status i pakonfirmuar")
                            .setBrowsable(true)
                            .setMetadata(new Metadata.Builder().setPlace(place).build())
                            .setOnClickListener(() -> select.accept(s))
                            .build());
                }
            }
            template.setItemList(rows.build());
            template.setActionStrip(paginationStrip(start, end, count, page, changePage, retry));
        }
        return template.build();
    }

    /** PlaceListNavigationTemplate showing planned ABRP charging stops over the live MapLibre map. */
    static PlaceListNavigationTemplate journeyStopsOverlay(
            CarContext c,
            PlannedJourney journey,
            int page,
            Consumer<PlannedStop> select,
            IntConsumer changePage,
            Runnable onRefresh
    ) {
        PlaceListNavigationTemplate.Builder template = new PlaceListNavigationTemplate.Builder()
                .setTitle("Plani: " + journey.compactSummary())
                .setHeaderAction(Action.BACK);

        List<PlannedStop> stops = journey.getStops();
        int count = stops.size();
        int pageLimit = limit(c);
        int start = Math.min(page * pageLimit, Math.max(0, count - 1));
        int end = Math.min(count, start + pageLimit);

        ItemList.Builder rows = new ItemList.Builder()
                .setNoItemsMessage("Mbërrin direkt pa ndalesa me " + (int) journey.getArrivalSoc() + "% bateri!");
        for (int i = start; i < end; i++) {
            PlannedStop stop = stops.get(i);
            Station s = stop.getStation();
            String socLine = String.format(
                    Locale.ROOT,
                    "Mbërrin %d%% → %d%% · +%d min · %.0f kW",
                    (int) stop.getArrivalSoc(),
                    (int) stop.getTargetSoc(),
                    Math.max(1, (int) Math.round(stop.getChargeMinutes())),
                    stop.getConnection().getPowerKw()
            );
            String costLine = stop.getCost() != null
                    ? stop.getConnection().getLabel() + " · ~" + stop.getCost().formatted()
                    : stop.getConnection().getLabel() + " · Status i pakonfirmuar";
            Place place = new Place.Builder(CarLocation.create(s.point().lat(), s.point().lon()))
                    .setMarker(new PlaceMarker.Builder()
                            .setLabel(Integer.toString(i + 1))
                            .setColor(CarColor.GREEN)
                            .build())
                    .build();
            rows.addItem(new Row.Builder()
                    .setTitle((i + 1) + ". " + s.name())
                    .addText(socLine)
                    .addText(costLine)
                    .setBrowsable(true)
                    .setMetadata(new Metadata.Builder().setPlace(place).build())
                    .setOnClickListener(() -> select.accept(stop))
                    .build());
        }
        template.setItemList(rows.build());
        template.setActionStrip(paginationStrip(start, end, count, page, changePage, onRefresh));
        return template.build();
    }

    static Template results(
            CarContext c,
            Repository.Result result,
            boolean loading,
            String error,
            int page,
            Consumer<Station> select,
            IntConsumer changePage,
            Runnable retry
    ) {
        PlaceListMapTemplate.Builder template = new PlaceListMapTemplate.Builder()
                .setTitle("Karikuesit · Udhëmbarë")
                .setHeaderAction(Action.BACK)
                .setLoading(loading);
        template.setCurrentLocationEnabled(hasLocationPermission(c));

        if (!loading) {
            ItemList.Builder rows = new ItemList.Builder()
                    .setNoItemsMessage(error.isEmpty() ? "Nuk u gjetën pika me këta filtra." : error);
            int count = result == null ? 0 : result.stations().size();
            int pageLimit = limit(c);
            int start = Math.min(page * pageLimit, Math.max(0, count - 1));
            int end = Math.min(count, start + pageLimit);
            if (count > 0) template.setTitle((start + 1) + "–" + end + " nga " + count + " karikues");
            if (result != null) {
                for (int i = start; i < end; i++) {
                    Station s = result.stations().get(i);
                    Place place = new Place.Builder(CarLocation.create(s.point().lat(), s.point().lon()))
                            .setMarker(new PlaceMarker.Builder().setLabel(Integer.toString(i - start + 1)).build())
                            .build();
                    rows.addItem(new Row.Builder()
                            .setTitle((i - start + 1) + ". " + s.name())
                            .addText(s.summary())
                            .addText("Status aktual i pakonfirmuar")
                            .setBrowsable(true)
                            .setMetadata(new Metadata.Builder().setPlace(place).build())
                            .setOnClickListener(() -> select.accept(s))
                            .build());
                }
            }
            template.setItemList(rows.build());
            template.setActionStrip(paginationStrip(start, end, count, page, changePage, retry));
        }
        return template.build();
    }

    /** ABRP-style Android Auto screen showing planned charging stops with Arrival/Target SoC%. */
    static Template journeyStops(
            CarContext c,
            PlannedJourney journey,
            int page,
            Consumer<PlannedStop> select,
            IntConsumer changePage
    ) {
        PlaceListMapTemplate.Builder template = new PlaceListMapTemplate.Builder()
                .setTitle("Plani: " + journey.compactSummary())
                .setHeaderAction(Action.BACK)
                .setCurrentLocationEnabled(hasLocationPermission(c));

        List<PlannedStop> stops = journey.getStops();
        int count = stops.size();
        int pageLimit = limit(c);
        int start = Math.min(page * pageLimit, Math.max(0, count - 1));
        int end = Math.min(count, start + pageLimit);

        ItemList.Builder rows = new ItemList.Builder()
                .setNoItemsMessage("Mbërrin direkt pa ndalesa me " + (int) journey.getArrivalSoc() + "% bateri!");

        for (int i = start; i < end; i++) {
            PlannedStop stop = stops.get(i);
            Station s = stop.getStation();
            String socLine = String.format(
                    Locale.ROOT,
                    "Mbërrin %d%% → %d%% · +%d min · %.0f kW",
                    (int) stop.getArrivalSoc(),
                    (int) stop.getTargetSoc(),
                    Math.max(1, (int) Math.round(stop.getChargeMinutes())),
                    stop.getConnection().getPowerKw()
            );
            String costLine = stop.getCost() != null
                    ? stop.getConnection().getLabel() + " · ~" + stop.getCost().formatted()
                    : stop.getConnection().getLabel() + " · Status i pakonfirmuar";
            Place place = new Place.Builder(CarLocation.create(s.point().lat(), s.point().lon()))
                    .setMarker(new PlaceMarker.Builder().setLabel(Integer.toString(i + 1)).build())
                    .build();
            rows.addItem(new Row.Builder()
                    .setTitle((i + 1) + ". " + s.name())
                    .addText(socLine)
                    .addText(costLine)
                    .setBrowsable(true)
                    .setMetadata(new Metadata.Builder().setPlace(place).build())
                    .setOnClickListener(() -> select.accept(stop))
                    .build());
        }

        template.setItemList(rows.build());
        ActionStrip.Builder actions = new ActionStrip.Builder();
        boolean any = false;
        if (start > 0) {
            actions.addAction(new Action.Builder().setTitle("Më parë")
                    .setOnClickListener(() -> changePage.accept(Math.max(0, page - 1))).build());
            any = true;
        }
        if (end < count) {
            actions.addAction(new Action.Builder().setTitle("Të tjerët")
                    .setOnClickListener(() -> changePage.accept(page + 1)).build());
            any = true;
        }
        if (any) template.setActionStrip(actions.build());
        return template.build();
    }

    static Template detail(CarContext context, Station station, String note) {
        return detail(context, station, note, null);
    }

    static Template detail(CarContext context, Station station, String note, Runnable onStartInCarNav) {
        Pane.Builder pane = new Pane.Builder()
                .addRow(new Row.Builder()
                        .setTitle(station.name())
                        .addText(station.summary())
                        .addText(station.address().isEmpty() ? "Adresa e paspecifikuar" : station.address())
                        .build())
                .addRow(new Row.Builder()
                        .setTitle(station.provider())
                        .addText(station.hours().isBlank() ? "Orari: i panjohur" : "Orari: " + station.hours())
                        .addText(station.tariff().isBlank() ? "Tarifa: e panjohur" : "Tarifë e raportuar: " + station.tariff())
                        .build())
                .addRow(new Row.Builder()
                        .setTitle("Status aktual i pakonfirmuar")
                        .addText(station.source() + " · " + station.updated())
                        .addText(note == null ? "" : note)
                        .build());
        if (onStartInCarNav != null) {
            pane.addAction(new Action.Builder()
                    .setTitle("Nisu këtu")
                    .setBackgroundColor(CarColor.createCustom(0xFF0758D6, 0xFF38BDF8))
                    .setOnClickListener(onStartInCarNav::run)
                    .build());
            pane.addAction(new Action.Builder()
                    .setTitle("Waze")
                    .setOnClickListener(() -> Navigation.car(context, NavigationTarget.WAZE, station.point()))
                    .build());
        } else {
            pane.addAction(new Action.Builder().setTitle("Waze")
                    .setOnClickListener(() -> Navigation.car(context, NavigationTarget.WAZE, station.point())).build());
            pane.addAction(new Action.Builder().setTitle("Google Maps")
                    .setOnClickListener(() -> Navigation.car(context, NavigationTarget.GOOGLE_MAPS, station.point())).build());
        }
        return new PaneTemplate.Builder(pane.build()).setTitle("Karikuesi").setHeaderAction(Action.BACK).build();
    }

    /** Shows which live vehicle fields the connected Android Auto head unit exposes via CarHardwareManager. */
    static PaneTemplate carInfoTemplate(CarContext context, CarHardwareReport report, Runnable onRefresh) {
        CarHardwareReport r = report == null ? new CarHardwareReport() : report;
        Pane pane = new Pane.Builder()
                .addRow(new Row.Builder()
                        .setTitle("Makina · API " + r.getCarAppApiLevel())
                        .addText("Modeli: " + r.getModelStatus())
                        .addText("Lidhësit EV: " + r.getConnectorsStatus())
                        .build())
                .addRow(new Row.Builder()
                        .setTitle("Bateria & Autonomia")
                        .addText("Bateria (SoC): " + r.getBatteryStatus())
                        .addText("Autonomia: " + r.getRangeStatus())
                        .build())
                .addRow(new Row.Builder()
                        .setTitle("Shpejtësia & Odometri")
                        .addText("Shpejtësia: " + r.getSpeedStatus())
                        .addText("Odometri: " + r.getOdometerStatus())
                        .build())
                .addAction(new Action.Builder()
                        .setTitle("Rifresko")
                        .setOnClickListener(onRefresh::run)
                        .build())
                .build();
        return new PaneTemplate.Builder(pane)
                .setTitle("Të dhënat e makinës (" + r.supportedCount() + "/6)")
                .setHeaderAction(Action.BACK)
                .build();
    }

    static Step toCarStep(CarContext c, NavTurn turn) {
        Step.Builder step = new Step.Builder(turn.getFullText())
                .setManeuver(toCarManeuver(c, turn));
        if (!turn.getRoad().isEmpty()) {
            step.setRoad(turn.getRoad());
        }
        return step.build();
    }

    static Maneuver toCarManeuver(CarContext c, NavTurn turn) {
        String type = turn.getType().toLowerCase(Locale.ROOT);
        String text = turn.getInstruction().toLowerCase(Locale.ROOT);
        int carType;
        int exitNum = 0;

        if (type.equals("arrive")) {
            carType = Maneuver.TYPE_DESTINATION;
        } else if (type.equals("depart")) {
            carType = Maneuver.TYPE_DEPART;
        } else if (type.contains("roundabout") || type.contains("rotary")) {
            Matcher m = EXIT_PATTERN.matcher(text);
            if (m.find()) {
                try { exitNum = Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
            }
            if (exitNum >= 1) {
                carType = Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW;
            } else {
                carType = Maneuver.TYPE_ROUNDABOUT_ENTER_CCW;
            }
        } else if (text.contains("drejtimin e kundërt") || text.contains("uturn")) {
            carType = Maneuver.TYPE_U_TURN_LEFT;
        } else if (type.equals("off ramp")) {
            carType = text.contains("majtas") ? Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT : Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT;
        } else if (type.equals("fork")) {
            carType = text.contains("majtas") ? Maneuver.TYPE_FORK_LEFT : Maneuver.TYPE_FORK_RIGHT;
        } else if (type.equals("merge")) {
            carType = text.contains("majtas") ? Maneuver.TYPE_MERGE_LEFT : Maneuver.TYPE_MERGE_RIGHT;
        } else if (text.contains("fort majtas")) {
            carType = Maneuver.TYPE_TURN_SHARP_LEFT;
        } else if (text.contains("fort djathtas")) {
            carType = Maneuver.TYPE_TURN_SHARP_RIGHT;
        } else if (text.contains("mbaju majtas")) {
            carType = Maneuver.TYPE_TURN_SLIGHT_LEFT;
        } else if (text.contains("mbaju djathtas")) {
            carType = Maneuver.TYPE_TURN_SLIGHT_RIGHT;
        } else if (text.contains("majtas")) {
            carType = Maneuver.TYPE_TURN_NORMAL_LEFT;
        } else if (text.contains("djathtas")) {
            carType = Maneuver.TYPE_TURN_NORMAL_RIGHT;
        } else {
            carType = Maneuver.TYPE_STRAIGHT;
        }

        Maneuver.Builder mb = new Maneuver.Builder(carType)
                .setIcon(icon(c, R.drawable.ic_aa_nav_arrow));
        if (carType == Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW && exitNum >= 1) {
            mb.setRoundaboutExitNumber(exitNum);
        }
        return mb.build();
    }

    static Distance toCarDistance(double km) {
        if (!Double.isFinite(km) || km < 0) return Distance.create(0, Distance.UNIT_METERS);
        if (km < 1.0) {
            double meters = Math.max(0, Math.round((km * 1000.0) / 10.0) * 10.0);
            return Distance.create(meters, Distance.UNIT_METERS);
        }
        return Distance.create(Math.round(km * 10.0) / 10.0, Distance.UNIT_KILOMETERS);
    }

    static TravelEstimate toCarTravelEstimate(NavProgress progress, PlannedJourney journey) {
        long remSec = Math.max(0L, Math.round(progress.getRemainingSeconds()));
        long etaMs = System.currentTimeMillis() + remSec * 1000L;
        CarColor color = CarColor.GREEN;
        if (journey != null) {
            double soc = journey.getArrivalSoc();
            if (soc < 12.0) color = CarColor.RED;
            else if (soc < 25.0) color = CarColor.YELLOW;
        }
        return new TravelEstimate.Builder(
                toCarDistance(progress.getRemainingKm()),
                DateTimeWithZone.create(etaMs, TimeZone.getDefault())
        )
                .setRemainingTimeSeconds(remSec)
                .setRemainingDistanceColor(color)
                .setRemainingTimeColor(color)
                .build();
    }

    private static NavTurn findFollowingTurn(NavRoute route, NavTurn current) {
        List<NavTurn> turns = route.getTurns();
        for (int i = 0; i < turns.size() - 1; i++) {
            if (turns.get(i).equals(current)) {
                return turns.get(i + 1);
            }
        }
        return null;
    }

    private static ActionStrip paginationStrip(
            int start, int end, int count, int page, IntConsumer changePage, Runnable retry
    ) {
        ActionStrip.Builder actions = new ActionStrip.Builder();
        boolean any = false;
        if (start > 0) {
            actions.addAction(new Action.Builder().setTitle("Më parë")
                    .setOnClickListener(() -> changePage.accept(Math.max(0, page - 1))).build());
            any = true;
        }
        if (end < count) {
            actions.addAction(new Action.Builder().setTitle("Të tjerët")
                    .setOnClickListener(() -> changePage.accept(page + 1)).build());
            any = true;
        }
        if (!any && retry != null) {
            actions.addAction(new Action.Builder().setTitle("Rifresko")
                    .setOnClickListener(retry::run).build());
        }
        return actions.build();
    }

    private static CarColor markerColorForPower(double kw) {
        if (kw >= 150.0) return CarColor.createCustom(0xFF7C3AED, 0xFFA78BFA);
        if (kw >= 50.0) return CarColor.createCustom(0xFF0758D6, 0xFF38BDF8);
        if (kw >= 22.0) return CarColor.GREEN;
        return CarColor.YELLOW;
    }

    private static boolean hasLocationPermission(CarContext c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
}
