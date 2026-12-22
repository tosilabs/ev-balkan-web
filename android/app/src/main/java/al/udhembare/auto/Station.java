package al.udhembare.auto;

import java.util.Locale;

public record Station(
        String id,
        String name,
        Geo.Point point,
        String address,
        String connectors,
        double power,
        String tariff,
        String provider,
        String hours,
        String source,
        String updated,
        double distanceKm,
        double progressKm,
        boolean along,
        double maxDcKw,
        double maxAcKw
) {
    /** Backwards-compatible constructor inferring DC/AC split from connectors label. */
    public Station(
            String id, String name, Geo.Point point, String address, String connectors, double power,
            String tariff, String provider, String hours, String source, String updated,
            double distanceKm, double progressKm, boolean along
    ) {
        this(
                id, name, point, address, connectors, power, tariff, provider, hours, source, updated,
                distanceKm, progressKm, along,
                connectors != null && connectors.contains("CCS2") ? power : 0.0,
                connectors != null && connectors.contains("Type 2") ? (connectors.contains("CCS2") ? Math.min(power, 22.0) : power) : 0.0
        );
    }

    public String summary() {
        String position = along
                ? String.format(Locale.ROOT, "%.1f km përgjatë rrugës · %.0f m nga vija", progressKm, distanceKm * 1000)
                : String.format(Locale.ROOT, "%.1f km në vijë ajrore", distanceKm);
        return position + " · " + connectors + " · " + (power > 0 ? String.format(Locale.ROOT, "deri %.0f kW", power) : "kW të panjohura");
    }

    public String details() {
        return address + "\n" + summary()
                + "\nOperatori: " + provider
                + "\nOrari: " + (hours.isBlank() ? "i panjohur" : hours)
                + "\nStatusi aktual: i pakonfirmuar"
                + "\n" + (tariff.isBlank() ? "Çmimi i panjohur" : "Tarifë e raportuar: " + tariff)
                + "\nBurimi: " + source
                + "\nRegjistri: " + updated;
    }

    /** Clean two-letter initials ignoring punctuation like parentheses (e.g. "iCharge (AL)" -> "IC"). */
    public String operatorInitials() {
        String base = (provider != null && !provider.isBlank() && !"I panjohur".equalsIgnoreCase(provider)) ? provider : name;
        if (base == null || base.isBlank()) return "EV";
        String cleaned = base.replaceAll("[^\\p{L}\\p{N}\\s]", " ").trim();
        String[] parts = cleaned.split("\\s+");
        if (parts.length >= 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
            return ("" + parts[0].charAt(0) + parts[1].charAt(0)).toUpperCase(Locale.ROOT);
        }
        String word = parts.length > 0 ? parts[0] : "";
        if (word.length() >= 2) return word.substring(0, 2).toUpperCase(Locale.ROOT);
        if (word.length() == 1) return word.toUpperCase(Locale.ROOT);
        return "EV";
    }
}
