package top.niunaijun.blackbox.core;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntFunction;
import top.niunaijun.blackbox.fake.service.VirtualDeviceIdentity;

/** Stores per-copy network identity controls and defaults for future copies. */
public final class CloneNetworkIdentityStore {
    private static final String PREFERENCES = "clone_network_identity_v1";
    private static final String KEY_PREFIX = "network_identity:";

    private CloneNetworkIdentityStore() {
    }

    public static Options defaults() {
        return new Options(true, false, true, false, false, false, "", "", "", "", false, "");
    }

    public static Options readTemplate(Context context, String packageName) {
        if (!isValid(context, packageName)) return defaults();
        SharedPreferences preferences = preferences(context);
        String prefix = templateKey(packageName);
        Options defaults = defaults();
        return new Options(
                preferences.getBoolean(prefix + "changeTelephonyIds", defaults.changeTelephonyIds),
                preferences.getBoolean(prefix + "hideSimOperatorInfo", defaults.hideSimOperatorInfo),
                preferences.getBoolean(prefix + "changeWifiMac", defaults.changeWifiMac),
                preferences.getBoolean(prefix + "hideWifiInfo", defaults.hideWifiInfo),
                preferences.getBoolean(prefix + "hideDnsServers", defaults.hideDnsServers),
                preferences.getBoolean(prefix + "simulateSimProfile", defaults.simulateSimProfile),
                preferences.getString(prefix + "simPhoneNumber", defaults.simPhoneNumber),
                preferences.getString(prefix + "simCarrierName", defaults.simCarrierName),
                preferences.getString(prefix + "simCountryIso", defaults.simCountryIso),
                preferences.getString(prefix + "simOperatorCode", defaults.simOperatorCode),
                preferences.getBoolean(prefix + "matchProxyRegion", defaults.matchProxyRegion),
                preferences.getString(prefix + "proxyCountryIso", defaults.proxyCountryIso),
                preferences.getString(prefix + "activeGps", defaults.activeGps),
                preferences.getString(prefix + "simIccid", defaults.simIccid)
        );
    }

    public static Options read(Context context, String packageName, int userId) {
        if (!isValid(context, packageName) || userId < 0) return defaults();
        SharedPreferences preferences = preferences(context);
        String prefix = cloneKey(packageName, userId);
        Options template = readTemplate(context, packageName);
        return new Options(
                preferences.getBoolean(prefix + "changeTelephonyIds", template.changeTelephonyIds),
                preferences.getBoolean(prefix + "hideSimOperatorInfo", template.hideSimOperatorInfo),
                preferences.getBoolean(prefix + "changeWifiMac", template.changeWifiMac),
                preferences.getBoolean(prefix + "hideWifiInfo", template.hideWifiInfo),
                preferences.getBoolean(prefix + "hideDnsServers", template.hideDnsServers),
                preferences.getBoolean(prefix + "simulateSimProfile", template.simulateSimProfile),
                preferences.getString(prefix + "simPhoneNumber", template.simPhoneNumber),
                preferences.getString(prefix + "simCarrierName", template.simCarrierName),
                preferences.getString(prefix + "simCountryIso", template.simCountryIso),
                preferences.getString(prefix + "simOperatorCode", template.simOperatorCode),
                preferences.getBoolean(prefix + "matchProxyRegion", template.matchProxyRegion),
                preferences.getString(prefix + "proxyCountryIso", template.proxyCountryIso),
                preferences.getString(prefix + "activeGps", ""),
                preferences.getString(prefix + "simIccid", template.simIccid)
        );
    }

    public static boolean writeTemplate(Context context, String packageName, Options options) {
        if (!isValid(context, packageName) || options == null) return false;
        return writeOptions(preferences(context).edit(), templateKey(packageName), options).commit();
    }

    // The main process owns clone settings. Serialize selection and commit so two
    // simultaneous saves cannot both claim a number returned by a preview.
    public static synchronized boolean write(Context context, String packageName, int userId, Options options) {
        if (!isValid(context, packageName) || userId < 0 || options == null) return false;
        String key = cloneKey(packageName, userId);
        String phone = options.simPhoneNumber.trim();
        if (hasLine(options)) {
            phone = VirtualDeviceIdentity.getProfilePhoneNumber(context, packageName, userId, options.simCountryIso);
            if (phone == null) return false;
        }
        return writeOptions(preferences(context).edit(), key, options)
                .putString(key + "simPhoneNumber", phone).commit();
    }

    private static boolean hasLine(Options options) {
        return options.simulateSimProfile && !options.simCarrierName.trim().isEmpty()
                && options.simOperatorCode.matches("[0-9]{5,6}")
                && options.simCountryIso.matches("(?i)[a-z]{2}");
    }

    private static final String CLONE_PREFIX = KEY_PREFIX + "clone:";
    private static final String PHONE = "simPhoneNumber";

    /** Exclude explicit SIM serials from automatic allocation without editing them. */
    public static Set<String> configuredIccids(Context context) {
        Set<String> values = new HashSet<>();
        for (Map.Entry<String, ?> entry : preferences(context).getAll().entrySet()) {
            if (entry.getKey().startsWith(CLONE_PREFIX) && entry.getKey().endsWith(":simIccid")
                    && entry.getValue() instanceof String) {
                String value = ((String) entry.getValue()).trim();
                if (!value.isEmpty()) values.add(value);
            }
        }
        return values;
    }

    /** Read-only for previews. Compare complete international numbers across shared calling plans. */
    public static synchronized String availablePhoneNumber(Context context, String pkg, int userId,
            String country, IntFunction<String> generate) {
        String ownKey = cloneKey(pkg, userId);
        SharedPreferences prefs = preferences(context);
        Set<String> taken = new HashSet<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith(CLONE_PREFIX) && key.endsWith(":" + PHONE)
                    && !key.equals(ownKey + PHONE) && entry.getValue() instanceof String) {
                taken.add(((String) entry.getValue()).trim());
            }
        }
        String current = prefs.getString(ownKey + PHONE, "").trim();
        if (country.equalsIgnoreCase(prefs.getString(ownKey + "simCountryIso", ""))
                && current.matches("\\+[1-9][0-9]{7,14}") && !taken.contains(current)) {
            return current;
        }
        // Never return a duplicate, even for a saturated small numbering plan.
        for (int attempt = 0; attempt < 4096; attempt++) {
            String number = generate.apply(attempt);
            if (number == null || !taken.contains(number)) return number;
        }
        return null;
    }

    /** Keep the first owner of each legacy line. Repair only missing or repeated lines. */
    public static synchronized void repairDuplicateLines(Context context) {
        SharedPreferences prefs = preferences(context);
        Set<String> seen = new HashSet<>();
        for (String key : new TreeSet<>(prefs.getAll().keySet())) {
            if (!key.startsWith(CLONE_PREFIX) || !key.endsWith(":simulateSimProfile")
                    || !prefs.getBoolean(key, false)) continue;
            String[] parts = key.split(":");
            if (parts.length != 5) continue;
            int userId;
            try {
                userId = Integer.parseInt(parts[3]);
            } catch (NumberFormatException invalidKey) {
                continue;
            }
            Options options = read(context, parts[2], userId);
            if (!hasLine(options)) continue;
            String field = cloneKey(parts[2], userId) + PHONE;
            String number = prefs.getString(field, "").trim();
            if (number.matches("\\+[1-9][0-9]{7,14}") && seen.add(number)) continue;
            String replacement = VirtualDeviceIdentity.getProfilePhoneNumber(
                    context, parts[2], userId, options.simCountryIso);
            prefs.edit().putString(field, replacement == null ? "" : replacement).commit();
            if (replacement != null) seen.add(replacement);
        }
    }

    /** Saves or clears the country detected through this clone's configured proxy. */
    public static boolean updateProxyRegion(Context context, String packageName, int userId, String countryIso) {
        if (!isValid(context, packageName) || userId < 0) return false;
        String normalized = countryIso == null ? "" : countryIso.trim().toLowerCase(java.util.Locale.ROOT);
        boolean enabled = normalized.matches("[a-z]{2}");
        if (!enabled) normalized = "";

        Options current = read(context, packageName, userId);
        Options updated = new Options(
                current.changeTelephonyIds,
                current.hideSimOperatorInfo,
                current.changeWifiMac,
                current.hideWifiInfo,
                current.hideDnsServers,
                current.simulateSimProfile,
                current.simPhoneNumber,
                current.simCarrierName,
                current.simCountryIso,
                current.simOperatorCode,
                enabled,
                normalized, current.activeGps, current.simIccid
        );
        return write(context, packageName, userId, updated);
    }

    public static synchronized boolean delete(Context context, String packageName, int userId) {
        if (!isValid(context, packageName) || userId < 0) return false;
        String prefix = cloneKey(packageName, userId);
        return preferences(context).edit()
                .remove(prefix + "changeTelephonyIds")
                .remove(prefix + "hideSimOperatorInfo")
                .remove(prefix + "changeWifiMac")
                .remove(prefix + "hideWifiInfo")
                .remove(prefix + "hideDnsServers")
                .remove(prefix + "simulateSimProfile")
                .remove(prefix + "simPhoneNumber")
                .remove(prefix + "simIccid")
                .remove(prefix + "simCarrierName")
                .remove(prefix + "activeGps")
                .remove(prefix + "simCountryIso")
                .remove(prefix + "simOperatorCode")
                .remove(prefix + "matchProxyRegion")
                .remove(prefix + "proxyCountryIso")
                .commit();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private static SharedPreferences.Editor writeOptions(
            SharedPreferences.Editor editor,
            String prefix,
            Options options
    ) {
        return editor
                .putBoolean(prefix + "changeTelephonyIds", options.changeTelephonyIds)
                .putBoolean(prefix + "hideSimOperatorInfo", options.hideSimOperatorInfo)
                .putBoolean(prefix + "changeWifiMac", options.changeWifiMac)
                .putBoolean(prefix + "hideWifiInfo", options.hideWifiInfo)
                .putBoolean(prefix + "hideDnsServers", options.hideDnsServers)
                .putBoolean(prefix + "simulateSimProfile", options.simulateSimProfile)
                .putString(prefix + "simPhoneNumber", options.simPhoneNumber)
                .putString(prefix + "simIccid", options.simIccid)
                .putString(prefix + "simCarrierName", options.simCarrierName)
                .putString(prefix + "activeGps", options.activeGps)
                .putString(prefix + "simCountryIso", options.simCountryIso)
                .putString(prefix + "simOperatorCode", options.simOperatorCode)
                .putBoolean(prefix + "matchProxyRegion", options.matchProxyRegion)
                .putString(prefix + "proxyCountryIso", options.proxyCountryIso);
    }

    private static String cloneKey(String packageName, int userId) {
        return KEY_PREFIX + "clone:" + packageName + ":" + userId + ":";
    }

    private static String templateKey(String packageName) {
        return KEY_PREFIX + "template:" + packageName + ":";
    }

    private static boolean isValid(Context context, String packageName) {
        return context != null && packageName != null && packageName.matches("[A-Za-z0-9_.]+");
    }

    public static final class Options {
        public final boolean changeTelephonyIds;
        public final boolean hideSimOperatorInfo;
        public final boolean changeWifiMac;
        public final boolean hideWifiInfo;
        public final boolean hideDnsServers;
        public final boolean simulateSimProfile;
        public final String simPhoneNumber;
        public final String simIccid;
        public final String simCarrierName;
        public final String simCountryIso;
        public final String simOperatorCode;
        public final boolean matchProxyRegion;
        public final String proxyCountryIso;
        public final String activeGps;

        public Options(
                boolean changeTelephonyIds,
                boolean hideSimOperatorInfo,
                boolean changeWifiMac,
                boolean hideWifiInfo,
                boolean hideDnsServers,
                boolean simulateSimProfile,
                String simPhoneNumber,
                String simCarrierName,
                String simCountryIso,
                String simOperatorCode,
                boolean matchProxyRegion,
                String proxyCountryIso
        ) {
            this(changeTelephonyIds, hideSimOperatorInfo, changeWifiMac, hideWifiInfo, hideDnsServers,
                    simulateSimProfile, simPhoneNumber, simCarrierName, simCountryIso, simOperatorCode,
                    matchProxyRegion, proxyCountryIso, "");
        }

        public Options(
                boolean changeTelephonyIds,
                boolean hideSimOperatorInfo,
                boolean changeWifiMac,
                boolean hideWifiInfo,
                boolean hideDnsServers,
                boolean simulateSimProfile,
                String simPhoneNumber,
                String simCarrierName,
                String simCountryIso,
                String simOperatorCode,
                boolean matchProxyRegion,
                String proxyCountryIso,
                String activeGps
        ) {
            this(changeTelephonyIds, hideSimOperatorInfo, changeWifiMac, hideWifiInfo, hideDnsServers,
                    simulateSimProfile, simPhoneNumber, simCarrierName, simCountryIso, simOperatorCode,
                    matchProxyRegion, proxyCountryIso, activeGps, "");
        }

        public Options(
                boolean changeTelephonyIds,
                boolean hideSimOperatorInfo,
                boolean changeWifiMac,
                boolean hideWifiInfo,
                boolean hideDnsServers,
                boolean simulateSimProfile,
                String simPhoneNumber,
                String simCarrierName,
                String simCountryIso,
                String simOperatorCode,
                boolean matchProxyRegion,
                String proxyCountryIso,
                String activeGps,
                String simIccid
        ) {
            this.activeGps = activeGps == null ? "" : activeGps;
            this.changeTelephonyIds = changeTelephonyIds;
            this.hideSimOperatorInfo = hideSimOperatorInfo;
            this.changeWifiMac = changeWifiMac;
            this.hideWifiInfo = hideWifiInfo;
            this.hideDnsServers = hideDnsServers;
            this.simulateSimProfile = simulateSimProfile;
            this.simPhoneNumber = simPhoneNumber == null ? "" : simPhoneNumber;
            this.simIccid = simIccid == null ? "" : simIccid;
            this.simCarrierName = simCarrierName == null ? "" : simCarrierName;
            this.simCountryIso = simCountryIso == null ? "" : simCountryIso;
            this.simOperatorCode = simOperatorCode == null ? "" : simOperatorCode;
            this.matchProxyRegion = matchProxyRegion && proxyCountryIso != null
                    && proxyCountryIso.trim().matches("(?i)[a-z]{2}");
            this.proxyCountryIso = this.matchProxyRegion
                    ? proxyCountryIso.trim().toLowerCase(java.util.Locale.ROOT)
                    : "";
        }
    }
}
