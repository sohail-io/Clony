package top.niunaijun.blackbox.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Applies a process-local time zone that matches an enabled simulated SIM country. */
public final class CloneSimTimeZone {
    private static final Map<String, String> PRIMARY_TIME_ZONES;

    static {
        Map<String, String> zones = new HashMap<>();
        zones.put("AR", "America/Argentina/Buenos_Aires");
        zones.put("AU", "Australia/Sydney");
        zones.put("BR", "America/Sao_Paulo");
        zones.put("CA", "America/Toronto");
        zones.put("CD", "Africa/Kinshasa");
        zones.put("CL", "America/Santiago");
        zones.put("CN", "Asia/Shanghai");
        zones.put("EC", "America/Guayaquil");
        zones.put("ES", "Europe/Madrid");
        zones.put("FM", "Pacific/Pohnpei");
        zones.put("GL", "America/Nuuk");
        zones.put("ID", "Asia/Jakarta");
        zones.put("KI", "Pacific/Tarawa");
        zones.put("KZ", "Asia/Almaty");
        zones.put("MX", "America/Mexico_City");
        zones.put("MY", "Asia/Kuala_Lumpur");
        zones.put("MN", "Asia/Ulaanbaatar");
        zones.put("NZ", "Pacific/Auckland");
        zones.put("PF", "Pacific/Tahiti");
        zones.put("PG", "Pacific/Port_Moresby");
        zones.put("PT", "Europe/Lisbon");
        zones.put("RU", "Europe/Moscow");
        zones.put("US", "America/New_York");
        zones.put("UA", "Europe/Kyiv");
        zones.put("XK", "Europe/Belgrade");
        PRIMARY_TIME_ZONES = Collections.unmodifiableMap(zones);
    }

    private CloneSimTimeZone() {
    }

    /** Returns a valid IANA time zone for the selected ISO 3166 country code, if known. */
    public static String timeZoneIdForCountry(String countryIso) {
        if (countryIso == null) return null;
        String country = countryIso.trim().toUpperCase(Locale.ROOT);
        if (!country.matches("[A-Z]{2}")) return null;

        String[] available = android.icu.util.TimeZone.getAvailableIDs(country);
        String preferred = PRIMARY_TIME_ZONES.get(country);
        if (preferred != null && contains(available, preferred)) return preferred;

        if (available == null || available.length == 0) {
            // Kosovo shares the Europe/Belgrade zone but is not present in every ICU region table.
            if ("XK".equals(country) && isKnownTimeZone("Europe/Belgrade")) {
                return "Europe/Belgrade";
            }
            return null;
        }

        Arrays.sort(available);
        return available[0];
    }

    /** Sets the cloned app process default before the cloned application is bound. */
    public static String apply(CloneNetworkIdentityStore.Options options) {
        if (options == null || !options.simulateSimProfile) {
            java.util.TimeZone.setDefault(null);
            return null;
        }
        String zoneId = timeZoneIdForCountry(options.simCountryIso);
        if (zoneId == null) {
            java.util.TimeZone.setDefault(null);
            return null;
        }

        java.util.TimeZone zone = java.util.TimeZone.getTimeZone(zoneId);
        if ("GMT".equals(zone.getID()) && !"GMT".equals(zoneId)) {
            java.util.TimeZone.setDefault(null);
            return null;
        }
        java.util.TimeZone.setDefault(zone);
        return zoneId;
    }

    private static boolean contains(String[] values, String expected) {
        if (values == null) return false;
        for (String value : values) {
            if (expected.equals(value)) return true;
        }
        return false;
    }

    private static boolean isKnownTimeZone(String zoneId) {
        return android.icu.util.TimeZone.getCanonicalID(zoneId) != null;
    }
}
