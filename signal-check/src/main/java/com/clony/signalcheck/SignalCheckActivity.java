package com.clony.signalcheck;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.clony.signalcheck.fixture.BatteryFixture;
import com.clony.signalcheck.fixture.BatterySimulationSession;
import java.lang.reflect.Method;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

public class SignalCheckActivity extends Activity implements LocationListener {
    // Android's legacy radio technology value for LTE carrier aggregation.
    private static final int NETWORK_TYPE_LTE_CA_VALUE = 19;
    private static final String[] PRODUCT_PARTITIONS = {
            "system", "system_ext", "product", "vendor", "odm", "bootimage",
            "system_dlkm", "vendor_dlkm", "odm_dlkm"
    };
    private static final String[] PRODUCT_IDENTITY_FIELDS = {
            "manufacturer", "brand", "device", "model", "name"
    };
    private static final String[] DEVICE_MODEL_PROPERTIES = buildDevicePropertyList();
    private TextView telephony;
    private TextView timeZone;
    private TextView gps;
    private TextView batteryTest;
    private final BatterySimulationSession simulation = new BatterySimulationSession();
    private LocationManager locationManager;
    private boolean gpsRequested;
    private boolean waitingForGpsFix;
    private final Runnable gpsTimeout = () -> {
        if (waitingForGpsFix) {
            waitingForGpsFix = false;
            gps.setText("Location check: NO FIX after 15 seconds. No location update arrived.");
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        locationManager = getSystemService(LocationManager.class);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(0, top, 0, bottom);
            return insets;
        });

        TextView appBarTitle = new TextView(this);
        appBarTitle.setText("Clony Signal Check");
        appBarTitle.setTextSize(24);
        appBarTitle.setTextColor(Color.BLACK);
        appBarTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        int appBarPadding = Math.round(16 * getResources().getDisplayMetrics().density);
        appBarTitle.setPadding(appBarPadding, appBarPadding, appBarPadding, appBarPadding);
        appBarTitle.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(appBarTitle, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad, pad, pad);
        body.addView(sectionTitle("Device model and identifiers"));
        TextView deviceModel = new TextView(this);
        deviceModel.setTextSize(18);
        deviceModel.setText(readDeviceModelReport());
        deviceModel.setTextIsSelectable(true);
        body.addView(deviceModel);
        deviceModel.setPadding(0, 0, 0, pad / 2);
        body.addView(sectionTitle("SIM and mobile network"));
        telephony = new TextView(this);
        telephony.setTextSize(18);
        telephony.setTextIsSelectable(true);
        body.addView(telephony);
        telephony.setPadding(0, 0, 0, pad / 2);
        body.addView(sectionTitle("Time zone"));
        timeZone = new TextView(this);
        timeZone.setTextSize(18);
        timeZone.setTextIsSelectable(true);
        body.addView(timeZone);
        Button refresh = new Button(this);
        refresh.setText("Refresh SIM and network checks");
        refresh.setOnClickListener(v -> {
            readTelephony();
            readTimeZone();
            requestMissingTelephonyPermissions();
        });
        body.addView(refresh);
        body.addView(sectionTitle("GPS / location"));
        gps = new TextView(this);
        gps.setTextSize(18);
        gps.setTextIsSelectable(true);
        gps.setText("Tap Run GPS check to request a location fix.");
        body.addView(gps);
        Button read = new Button(this);
        read.setText("Run GPS check");
        read.setOnClickListener(v -> {
            gpsRequested = true;
            if (hasAnyLocationPermission()) {
                listen();
            } else {
                requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
            }
        });
        body.addView(read);
        body.addView(sectionTitle("Battery and thermal"));
        batteryTest = new TextView(this);
        batteryTest.setTextSize(18);
        body.addView(batteryTest);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        root.requestApplyInsets();
        gpsRequested = saved != null && saved.getBoolean("gpsRequested");
    }

    private int checkAccess(String permission) {
        if (Build.VERSION.SDK_INT >= 29) {
            // Android attributes foreground service calls to this context's operation package.
            return getPackageManager().checkPermission(permission, getOpPackageName());
        }
        return checkSelfPermission(permission);
    }

    private boolean hasFineLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasCoarseLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasAnyLocationPermission() {
        return hasFineLocationPermission() || hasCoarseLocationPermission();
    }

    private TextView sectionTitle(String value) {
        TextView title = new TextView(this);
        title.setText(value);
        title.setTextSize(21);
        int spacing = Math.round(16 * getResources().getDisplayMetrics().density);
        title.setPadding(0, spacing, 0, spacing / 3);
        return title;
    }

    private String readDeviceModelReport() {
        Map<String, String> properties = readSystemProperties();
        String primaryModel = firstAvailable(
                properties.get("ro.product.model"), Build.MODEL,
                properties.get("ro.product.system.model"), properties.get("ro.product.vendor.model"));
        StringBuilder report = new StringBuilder("Detected model: ").append(primaryModel);
        appendDeviceSource(report, "Settings.Secure.ANDROID_ID",
                Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID));
        appendDeviceSource(report, "Build.MODEL", Build.MODEL);
        appendDeviceSource(report, "Build.MANUFACTURER", Build.MANUFACTURER);
        appendDeviceSource(report, "Build.BRAND", Build.BRAND);
        appendDeviceSource(report, "Build.DEVICE", Build.DEVICE);
        appendDeviceSource(report, "Build.PRODUCT", Build.PRODUCT);
        appendDeviceSource(report, "Build.FINGERPRINT", Build.FINGERPRINT);
        appendDeviceSource(report, "Build.HOST", Build.HOST);
        appendDeviceSource(report, "Build.TIME", String.valueOf(Build.TIME));
        appendDeviceSource(report, "Build.BOARD", Build.BOARD);
        appendDeviceSource(report, "Build.HARDWARE", Build.HARDWARE);
        appendDeviceSource(report, "Build.BOOTLOADER", Build.BOOTLOADER);
        appendDeviceSource(report, "Build.ID", Build.ID);
        appendDeviceSource(report, "Build.DISPLAY", Build.DISPLAY);
        appendDeviceSource(report, "Build.TAGS", Build.TAGS);
        appendDeviceSource(report, "Build.TYPE", Build.TYPE);
        appendDeviceSource(report, "Build.USER", Build.USER);
        appendDeviceSource(report, "Build.SKU", Build.SKU);
        appendDeviceSource(report, "Build.ODM_SKU", Build.ODM_SKU);
        appendDeviceSource(report, "Build.SOC_MANUFACTURER", Build.SOC_MANUFACTURER);
        appendDeviceSource(report, "Build.SOC_MODEL", Build.SOC_MODEL);
        appendDeviceSource(report, "Build.SUPPORTED_ABIS", Arrays.toString(Build.SUPPORTED_ABIS));
        appendDeviceSource(report, "Build.SUPPORTED_32_BIT_ABIS", Arrays.toString(Build.SUPPORTED_32_BIT_ABIS));
        appendDeviceSource(report, "Build.SUPPORTED_64_BIT_ABIS", Arrays.toString(Build.SUPPORTED_64_BIT_ABIS));
        appendDeviceSource(report, "Build.CPU_ABI", Build.CPU_ABI);
        appendDeviceSource(report, "Build.CPU_ABI2", Build.CPU_ABI2);
        appendDeviceSource(report, "Build.SERIAL", Build.SERIAL);
        appendDeviceSource(report, "Build.getSerial()", Build.VERSION.SDK_INT >= 26
                ? read(Build::getSerial) : "(not available on this Android version)");
        appendDeviceSource(report, "Build.getRadioVersion()", Build.getRadioVersion());
        appendDeviceSource(report, "System.getProperty(os.version)", System.getProperty("os.version"));
        appendDeviceSource(report, "Build.VERSION.SDK", Build.VERSION.SDK);
        appendDeviceSource(report, "Build.VERSION.SDK_INT", String.valueOf(Build.VERSION.SDK_INT));
        appendDeviceSource(report, "Build.VERSION.SDK_INT_FULL", readStaticBuildField(
                Build.VERSION.class, "SDK_INT_FULL"));
        appendDeviceSource(report, "Build.VERSION.RELEASE", Build.VERSION.RELEASE);
        appendDeviceSource(report, "Build.VERSION.BASE_OS", Build.VERSION.BASE_OS);
        appendDeviceSource(report, "Build.VERSION.CODENAME", Build.VERSION.CODENAME);
        appendDeviceSource(report, "Build.VERSION.INCREMENTAL", Build.VERSION.INCREMENTAL);
        appendDeviceSource(report, "Build.VERSION.PREVIEW_SDK_INT", String.valueOf(Build.VERSION.PREVIEW_SDK_INT));
        appendDeviceSource(report, "Build.VERSION.SECURITY_PATCH", Build.VERSION.SECURITY_PATCH);
        appendDeviceSource(report, "Build.VERSION.MEDIA_PERFORMANCE_CLASS",
                String.valueOf(Build.VERSION.MEDIA_PERFORMANCE_CLASS));
        appendDeviceSource(report, "Build.VERSION.RELEASE_OR_CODENAME", Build.VERSION.RELEASE_OR_CODENAME);
        appendDeviceSource(report, "Build.VERSION.RELEASE_OR_PREVIEW_DISPLAY",
                Build.VERSION.RELEASE_OR_PREVIEW_DISPLAY);
        appendDeviceSource(report, "Build.STRONGBOX_MANUFACTURER", readStaticBuildField(Build.class,
                "STRONGBOX_MANUFACTURER"));
        appendDeviceSource(report, "Build.STRONGBOX_MODEL", readStaticBuildField(Build.class,
                "STRONGBOX_MODEL"));
        TelephonyManager manager = getSystemService(TelephonyManager.class);
        if (manager != null && Build.VERSION.SDK_INT >= 26) {
            appendDeviceSource(report, "TelephonyManager.getImei()", read(manager::getImei));
            appendDeviceSource(report, "TelephonyManager.getMeid()", read(manager::getMeid));
        }
        report.append("\n\nSystem properties");
        for (String property : DEVICE_MODEL_PROPERTIES) {
            appendDeviceSource(report, property, properties.get(property));
        }
        return report.toString();
    }

    private static String[] buildDevicePropertyList() {
        ArrayList<String> keys = new ArrayList<>();
        for (String field : PRODUCT_IDENTITY_FIELDS) keys.add("ro.product." + field);
        keys.addAll(Arrays.asList("ro.product.marketname", "ro.product.board", "ro.board.platform",
                "ro.hardware", "ro.boot.hardware", "ro.hardware.egl", "ro.hardware.vulkan",
                "ro.hardware.gralloc", "ro.bootloader", "ro.soc.manufacturer", "ro.soc.model",
                "ro.vendor.soc.manufacturer", "ro.vendor.soc.model", "ro.boot.hardware.sku",
                "ro.boot.product.hardware.sku", "ro.product.cpu.abi", "ro.product.cpu.abi2",
                "ro.product.cpu.abilist", "ro.product.cpu.abilist32", "ro.product.cpu.abilist64",
                "ro.serialno", "ro.boot.serialno", "ro.strongbox.manufacturer",
                "ro.strongbox.model", "gsm.version.baseband", "ro.build.fingerprint", "ro.build.id",
                "ro.build.display.id", "ro.build.tags", "ro.build.type", "ro.build.user", "ro.build.host",
                "ro.build.date.utc", "ro.build.version.release", "ro.build.version.sdk",
                "ro.build.version.sdk_minor", "ro.build.version.base_os", "ro.build.version.codename",
                "ro.build.version.incremental", "ro.build.version.preview_sdk",
                "ro.build.version.security_patch", "ro.build.version.release_or_codename",
                "ro.build.version.release_or_preview_display", "ro.odm.build.media_performance_class"));
        for (String partition : PRODUCT_PARTITIONS) {
            for (String field : PRODUCT_IDENTITY_FIELDS) {
                keys.add("ro.product." + partition + "." + field);
            }
            for (String field : new String[] {"fingerprint", "id", "display.id", "tags", "type", "user",
                    "version.incremental", "version.release", "version.release_or_codename", "version.sdk",
                    "version.base_os", "version.codename", "version.preview_sdk", "version.security_patch",
                    "version.release_or_preview_display"}) {
                keys.add("ro." + partition + ".build." + field);
            }
        }
        return keys.toArray(new String[0]);
    }

    private static Map<String, String> readSystemProperties() {
        Map<String, String> properties = new HashMap<>();
        try {
            Class<?> systemProperties = Class.forName("android.os.SystemProperties");
            Method get = systemProperties.getDeclaredMethod("get", String.class);
            get.setAccessible(true);
            for (String key : DEVICE_MODEL_PROPERTIES) {
                Object value = get.invoke(null, key);
                if (value instanceof String) properties.put(key, (String) value);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Leave property values unavailable when Android blocks in-process property reads.
        }
        return properties;
    }

    private static String firstAvailable(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return "(unavailable)";
    }

    private static void appendDeviceSource(StringBuilder report, String source, String value) {
        report.append('\n').append(source).append(": ").append(firstAvailable(value));
    }

    private static String readStaticBuildField(Class<?> owner, String name) {
        try {
            Object value = owner.getField(name).get(null);
            return value == null ? "" : value.toString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }

    private void requestMissingTelephonyPermissions() {
        ArrayList<String> missing = new ArrayList<>();
        if (checkAccess(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.READ_PHONE_STATE);
        }
        if (Build.VERSION.SDK_INT >= 26
                && checkAccess(Manifest.permission.READ_PHONE_NUMBERS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.READ_PHONE_NUMBERS);
        }
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), 2);
    }

    private static String read(Supplier<String> getter) {
        try {
            String value = getter.get();
            return value == null ? "" : value.trim();
        } catch (SecurityException | UnsupportedOperationException e) {
            return "";
        }
    }

    private static String display(String direct, String subscription) {
        if (!direct.isEmpty()) return direct;
        if (subscription != null && !subscription.isEmpty()) return subscription + " (active subscription)";
        return "(unavailable)";
    }

    private static String displayIccid(String iccid, boolean simReady) {
        if (!iccid.isEmpty()) return iccid;
        return simReady ? "(restricted by Android)" : "(unavailable)";
    }

    private List<SubscriptionInfo> activeSubscriptions() {
        SubscriptionManager manager = getSystemService(SubscriptionManager.class);
        if (manager == null) return Collections.emptyList();
        List<SubscriptionInfo> active = manager.getActiveSubscriptionInfoList();
        return active == null ? Collections.emptyList() : active;
    }

    private SubscriptionInfo preferredSubscription(List<SubscriptionInfo> active) {
        if (active.isEmpty()) return null;
        if (active.size() == 1) return active.get(0);
        int defaultId = SubscriptionManager.getDefaultSubscriptionId();
        for (SubscriptionInfo info : active) {
            if (info.getSubscriptionId() == defaultId) return info;
        }
        return active.get(0);
    }

    private static String subscriptionNumber(SubscriptionInfo info) {
        if (info == null) return "";
        @SuppressWarnings("deprecation") String number = read(info::getNumber);
        return number;
    }

    private static String subscriptionIccid(SubscriptionInfo info, TelephonyManager telephony) {
        String iccid = read(info::getIccId);
        if (!iccid.isEmpty()) return iccid;
        TelephonyManager perSubscription = telephony.createForSubscriptionId(info.getSubscriptionId());
        return read(perSubscription::getSimSerialNumber);
    }

    private static String simStateName(int state) {
        switch (state) {
            case TelephonyManager.SIM_STATE_READY: return "ready";
            case TelephonyManager.SIM_STATE_ABSENT: return "absent";
            case TelephonyManager.SIM_STATE_UNKNOWN: return "unknown";
            case TelephonyManager.SIM_STATE_PIN_REQUIRED: return "PIN required";
            case TelephonyManager.SIM_STATE_PUK_REQUIRED: return "PUK required";
            case TelephonyManager.SIM_STATE_NETWORK_LOCKED: return "network locked";
            case TelephonyManager.SIM_STATE_NOT_READY: return "not ready";
            case TelephonyManager.SIM_STATE_PERM_DISABLED: return "permanently disabled";
            case TelephonyManager.SIM_STATE_CARD_IO_ERROR: return "card I/O error";
            case TelephonyManager.SIM_STATE_CARD_RESTRICTED: return "card restricted";
            default: return "unknown (" + state + ")";
        }
    }

    private static String networkTypeName(int type) {
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_GPRS: return "GPRS";
            case TelephonyManager.NETWORK_TYPE_EDGE: return "EDGE";
            case TelephonyManager.NETWORK_TYPE_UMTS: return "UMTS";
            case TelephonyManager.NETWORK_TYPE_CDMA: return "CDMA";
            case TelephonyManager.NETWORK_TYPE_EVDO_0: return "EVDO 0";
            case TelephonyManager.NETWORK_TYPE_EVDO_A: return "EVDO A";
            case TelephonyManager.NETWORK_TYPE_1xRTT: return "1xRTT";
            case TelephonyManager.NETWORK_TYPE_HSDPA: return "HSDPA";
            case TelephonyManager.NETWORK_TYPE_HSUPA: return "HSUPA";
            case TelephonyManager.NETWORK_TYPE_HSPA: return "HSPA";
            case TelephonyManager.NETWORK_TYPE_IDEN: return "iDEN";
            case TelephonyManager.NETWORK_TYPE_EVDO_B: return "EVDO B";
            case TelephonyManager.NETWORK_TYPE_LTE: return "LTE";
            case TelephonyManager.NETWORK_TYPE_EHRPD: return "eHRPD";
            case TelephonyManager.NETWORK_TYPE_HSPAP: return "HSPA+";
            case TelephonyManager.NETWORK_TYPE_GSM: return "GSM";
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA: return "TD-SCDMA";
            case TelephonyManager.NETWORK_TYPE_IWLAN: return "IWLAN";
            case NETWORK_TYPE_LTE_CA_VALUE: return "LTE-CA";
            case TelephonyManager.NETWORK_TYPE_NR: return "5G NR";
            case TelephonyManager.NETWORK_TYPE_UNKNOWN: return "unknown";
            default: return "other (" + type + ")";
        }
    }

    private static String dataStateName(int state) {
        switch (state) {
            case TelephonyManager.DATA_CONNECTED: return "connected";
            case TelephonyManager.DATA_CONNECTING: return "connecting";
            case TelephonyManager.DATA_DISCONNECTED: return "disconnected";
            case TelephonyManager.DATA_SUSPENDED: return "suspended";
            default: return "unknown (" + state + ")";
        }
    }

    private void readTelephony() {

        TelephonyManager tm = getSystemService(TelephonyManager.class);
        if (tm == null) {
            telephony.setText("Telephony service unavailable.");
            return;
        }

        String simState = read(() -> simStateName(tm.getSimState()));
        String country = read(tm::getSimCountryIso);
        String network = read(tm::getNetworkCountryIso);
        String carrier = read(tm::getSimOperatorName);
        String code = read(tm::getSimOperator);
        String networkCarrier = read(tm::getNetworkOperatorName);
        String networkCode = read(tm::getNetworkOperator);
        String lineNumber = read(tm::getLine1Number);
        String simSerial = read(tm::getSimSerialNumber);
        String dataNetwork = read(() -> networkTypeName(tm.getDataNetworkType()));
        String voiceNetwork = read(() -> networkTypeName(tm.getVoiceNetworkType()));
        String roaming = read(() -> tm.isNetworkRoaming() ? "yes" : "no");
        String dataState = read(() -> dataStateName(tm.getDataState()));
        String phoneType = read(() -> {
            switch (tm.getPhoneType()) {
                case TelephonyManager.PHONE_TYPE_GSM: return "GSM";
                case TelephonyManager.PHONE_TYPE_CDMA: return "CDMA";
                case TelephonyManager.PHONE_TYPE_SIP: return "SIP";
                default: return "none / unknown";
            }
        });
        List<SubscriptionInfo> active = Collections.emptyList();
        String note = "";
        boolean canReadPhoneState = checkAccess(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
        if (canReadPhoneState) {
            try {
                active = activeSubscriptions();
            } catch (SecurityException | UnsupportedOperationException e) {
                note = "Active subscriptions unavailable: " + e.getClass().getSimpleName();
            }
        } else {
            note = "Grant Phone state access to inspect active subscription and SIM slot details.";
        }
        SubscriptionInfo info = preferredSubscription(active);
        String subCode = "";
        if (info != null && Build.VERSION.SDK_INT >= 29) {
            String mcc = info.getMccString(), mnc = info.getMncString();
            if (mcc != null && mcc.matches("[0-9]{3}") && mnc != null && mnc.matches("[0-9]{2,3}")) {
                subCode = mcc + mnc;
            }
        }
        String subCarrier = info != null && info.getCarrierName() != null ? info.getCarrierName().toString() : "";
        if (info != null) {
            // Prefer the selected subscription’s ICCID so dual-SIM devices report the matching slot.
            String selectedIccid = subscriptionIccid(info, tm);
            if (!selectedIccid.isEmpty()) simSerial = selectedIccid;
        }
        String subNumber = subscriptionNumber(info);
        boolean anySubscriptionNumber = !subNumber.isEmpty();
        if (!anySubscriptionNumber) {
            for (SubscriptionInfo sub : active) {
                TelephonyManager perSub = tm.createForSubscriptionId(sub.getSubscriptionId());
                if (!subscriptionNumber(sub).isEmpty() || !read(perSub::getLine1Number).isEmpty()) {
                    anySubscriptionNumber = true;
                    break;
                }
            }
        }
        boolean missingPhoneNumber = lineNumber.isEmpty() && !anySubscriptionNumber;
        boolean ready = "ready".equals(simState);
        boolean countryPresent = !country.isEmpty() || (info != null && !read(info::getCountryIso).isEmpty());
        boolean carrierPresent = !carrier.isEmpty() || !subCarrier.isEmpty();
        boolean codePresent = !code.isEmpty() || !subCode.isEmpty();
        boolean profileFieldsPresent = countryPresent && carrierPresent && codePresent;
        boolean simulatedProfile = ready && profileFieldsPresent;
        String displayedSubscriptionNumber = subNumber.isEmpty() && simulatedProfile ? lineNumber : subNumber;
        String displayedNetworkCarrier = networkCarrier;
        if (displayedNetworkCarrier.isEmpty()) {
            displayedNetworkCarrier = !subCarrier.isEmpty() ? subCarrier : carrier;
        }
        StringBuilder result = new StringBuilder();
        result.append("SIM readiness check: ").append(ready ? "PASS" : "CHECK").append(" · ").append(display(simState, ""))
            .append("\nSIM profile fields: ").append(profileFieldsPresent ? "PASS" : "INCOMPLETE")
            .append("\nPhone number check: ").append(missingPhoneNumber ? "UNAVAILABLE" : "PASS")
            .append("\nSIM country: ").append(display(country, info == null ? "" : info.getCountryIso()))
            .append("\nSIM carrier: ").append(display(carrier, subCarrier))
            .append("\nSIM MCC/MNC: ").append(display(code, subCode))
            .append("\nPhone number (TelephonyManager): ").append(display(lineNumber, ""))
            .append("\nPhone number (subscription): ").append(display(displayedSubscriptionNumber, ""))
            .append("\nSIM serial / ICCID: ").append(displayIccid(simSerial, ready))
            .append("\nNetwork country: ").append(display(network, ""))
            .append("\nNetwork carrier: ").append(display(displayedNetworkCarrier, ""))
            .append("\nNetwork MCC/MNC: ").append(display(networkCode, ""))
            .append("\nVoice network: ").append(display(voiceNetwork, ""))
            .append("\nData network: ").append(display(dataNetwork, ""))
            .append("\nData connection: ").append(display(dataState, ""))
            .append("\nRoaming: ").append(display(roaming, ""))
            .append("\nPhone type: ").append(display(phoneType, ""))
            .append("\nActive subscriptions: ").append(canReadPhoneState ? active.size() : "permission required");
        if (!active.isEmpty()) {
            result.append("\nSubscription details:");
            for (SubscriptionInfo sub : active) {
                int id = sub.getSubscriptionId();
                TelephonyManager perSub = tm.createForSubscriptionId(id);
                String subLine = subscriptionNumber(sub);
                if (subLine.isEmpty()) subLine = read(perSub::getLine1Number);
                String mccMnc = "";
                if (Build.VERSION.SDK_INT >= 29) {
                    String mcc = sub.getMccString(), mnc = sub.getMncString();
                    if (mcc != null && mcc.matches("[0-9]{3}") && mnc != null && mnc.matches("[0-9]{2,3}")) {
                        mccMnc = mcc + mnc;
                    }
                }
                int slot = sub.getSimSlotIndex();
                String detailCountry = display(sub.getCountryIso(), "");
                if (detailCountry.equals("(unavailable)") && simulatedProfile) detailCountry = country;
                String detailMccMnc = mccMnc.isEmpty() && simulatedProfile ? code : mccMnc;
                String detailIccid = subscriptionIccid(sub, tm);
                if (detailIccid.isEmpty() && simulatedProfile) detailIccid = simSerial;
                if (subLine.isEmpty() && simulatedProfile) subLine = lineNumber;
                result.append("\n  ").append(slot >= 0 ? "SIM slot " + (slot + 1) : "SIM slot unavailable")
                    .append(" · subscription ").append(id)
                    .append(" · display name ").append(display(sub.getDisplayName() == null ? "" : sub.getDisplayName().toString(), ""))
                    .append(" · ").append(display(sub.getCarrierName() == null ? "" : sub.getCarrierName().toString(), ""))
                    .append(" · ").append(detailCountry)
                    .append(" · number ").append(display(subLine, ""))
                    .append(" · MCC/MNC ").append(display(detailMccMnc, ""))
                    .append(" · ICCID ").append(displayIccid(detailIccid, ready))
                    .append(" · roaming ").append(sub.getDataRoaming() == 1 ? "yes" : "no")
                    .append(" · embedded ").append(simulatedProfile ? "no" : sub.isEmbedded() ? "yes" : "no")
                    .append(" · opportunistic ").append(Build.VERSION.SDK_INT >= 29 && sub.isOpportunistic() ? "yes" : "no");
            }
        }
        if (missingPhoneNumber && Build.VERSION.SDK_INT >= 26
                && checkAccess(Manifest.permission.READ_PHONE_NUMBERS) != PackageManager.PERMISSION_GRANTED) {
            note = appendNote(note, "Grant Phone numbers access, then refresh to read the profile line number.");
        } else if (missingPhoneNumber) {
            note = appendNote(note, "No line number was returned by either telephony API.");
        }
        if (!note.isEmpty()) result.append("\n\n").append(note);
        telephony.setText(result.toString());
    }

    private static String appendNote(String current, String addition) {
        return current.isEmpty() ? addition : current + " " + addition;
    }

    @Override public void onResume() {
        super.onResume();
        try {
            simulation.start(getFilesDir(), this::showBatterySample);
        } catch (java.io.IOException error) {
            batteryTest.setText("Could not read this copy’s simulation settings.");
        }
        readTelephony();
        readTimeZone();
        if (gpsRequested && hasAnyLocationPermission()) listen();
    }

    private void readTimeZone() {
        String javaTimeZone = java.util.TimeZone.getDefault().getID();
        String icuTimeZone = android.icu.util.TimeZone.getDefault().getID();
        String offset = java.time.ZoneId.systemDefault().getRules()
                .getOffset(java.time.Instant.now()).getId();
        if ("Z".equals(offset)) offset = "+00:00";
        timeZone.setText("Time zone (Java): " + javaTimeZone
                + "\nTime zone (Android ICU): " + icuTimeZone
                + "\nCurrent UTC offset: UTC" + offset);
    }

    private void showBatterySample(BatteryFixture sample) {
        batteryTest.setText(sample == null ? "Battery & thermal simulation: off" :
                    "Simulated battery: " + sample.percent + "% · " + sample.charging
                    + "\nBattery temperature: " + sample.batteryCelsius + " °C"
                    + "\nCharge counter: " + sample.chargeMicroAh + " µAh"
                    + "\nSimulated thermal sensor: " + sample.sensorCelsius + " °C"
                    + "\nThermal state: " + sample.throttling);
        if (sample != null && android.util.Log.isLoggable("ClonyBatteryTest", android.util.Log.DEBUG)) {
            android.util.Log.d("ClonyBatteryTest", "sample level=" + sample.percent + " temperature=" + sample.batteryCelsius);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 2) {
            readTelephony();
            return;
        }
        if (code != 1) return;
        if (hasAnyLocationPermission()) listen();
        else gps.setText("Allow location access for this copy, then run the check again.");
    }

    private void listen() {
        try {
            if (locationManager == null) {
                gps.setText("GPS unavailable: location service not found.");
                return;
            }

            String provider = null;
            if (hasFineLocationPermission()
                    && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                provider = LocationManager.GPS_PROVIDER;
            } else if (hasCoarseLocationPermission()
                    && locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                provider = LocationManager.NETWORK_PROVIDER;
            }

            if (provider == null) {
                waitingForGpsFix = false;
                gps.removeCallbacks(gpsTimeout);
                gps.setText("Location providers are off. Enable device Location and run the check again.");
                return;
            }

            waitingForGpsFix = true;
            gps.removeCallbacks(gpsTimeout);
            gps.setText("Location provider is enabled. Waiting for a fix…");
            locationManager.requestLocationUpdates(provider, 1000, 0, this);
            Location last = locationManager.getLastKnownLocation(provider);
            if (last != null) showFix(last, "last known fix");
            else gps.postDelayed(gpsTimeout, 15_000);
        } catch (SecurityException e) {
            waitingForGpsFix = false;
            gps.removeCallbacks(gpsTimeout);
            gps.setText("Location access is blocked for this copy. Allow precise or approximate location, then retry.");
        } catch (RuntimeException e) {
            waitingForGpsFix = false;
            gps.removeCallbacks(gpsTimeout);
            gps.setText("GPS unavailable: " + e.getClass().getSimpleName());
        }
    }

    @SuppressWarnings("deprecation")
    private void showFix(Location fix, String fixSource) {
        waitingForGpsFix = false;
        gps.removeCallbacks(gpsTimeout);
        long fixElapsed = Build.VERSION.SDK_INT >= 17 ? fix.getElapsedRealtimeNanos() : 0;
        boolean monotonicClock = fixElapsed > 0;
        long age = monotonicClock
                ? Math.max(0, SystemClock.elapsedRealtimeNanos() - fixElapsed) / 1_000_000_000L
                : fix.getTime() > 0 ? Math.max(0, System.currentTimeMillis() - fix.getTime()) / 1_000L : -1;
        String fixTime = fix.getTime() > 0
                ? DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(new Date(fix.getTime()))
                : "unavailable";
        String accuracy = fix.hasAccuracy() ? String.format(Locale.US, "%.1f m", fix.getAccuracy()) : "not reported";
        String altitude = fix.hasAltitude() ? String.format(Locale.US, "%.1f m", fix.getAltitude()) : "not reported";
        String speed = Build.VERSION.SDK_INT >= 26 && fix.hasSpeed()
                ? String.format(Locale.US, "%.1f m/s", fix.getSpeed()) : "not reported";
        String bearing = Build.VERSION.SDK_INT >= 26 && fix.hasBearing()
                ? String.format(Locale.US, "%.1f°", fix.getBearing()) : "not reported";
        String ageText = age < 0 ? "unavailable" : age + " s" + (monotonicClock ? " (monotonic clock)" : " (device clock)");
        double latitude = fix.getLatitude(), longitude = fix.getLongitude();
        boolean coordinatesValid = !Double.isNaN(latitude) && !Double.isInfinite(latitude)
                && latitude >= -90 && latitude <= 90
                && !Double.isNaN(longitude) && !Double.isInfinite(longitude)
                && longitude >= -180 && longitude <= 180;
        String coordinateCheck = !coordinatesValid ? "INVALID"
                : latitude == 0 && longitude == 0 ? "CHECK · coordinates are 0, 0" : "PASS";
        String accuracyCheck = !fix.hasAccuracy() ? "not reported"
                : fix.getAccuracy() > 0 && fix.getAccuracy() <= 100 ? "PASS" : "CHECK";
        gps.setText(String.format(Locale.US,
                "GPS check: FIX RECEIVED · %s\nCoordinate check: %s\nProvider: %s\nLatitude: %.6f\nLongitude: %.6f\nAccuracy check: %s · %s\nAltitude: %s\nSpeed: %s\nBearing: %s\nFix time: %s\nFix age when read: %s\nAndroid mock-provider flag: %s\nA false mock-provider flag does not rule out a location override.",
                fixSource, coordinateCheck, display(fix.getProvider(), ""), latitude, longitude, accuracyCheck,
                accuracy, altitude, speed, bearing, fixTime, ageText, fix.isFromMockProvider() ? "yes" : "no"));
    }

    @Override public void onLocationChanged(Location fix) { showFix(fix, "live update"); }
    @Override public void onProviderDisabled(String provider) {
        waitingForGpsFix = false;
        gps.removeCallbacks(gpsTimeout);
        gps.setText("GPS provider disabled.");
    }
    @Override public void onProviderEnabled(String provider) {
        waitingForGpsFix = true;
        gps.setText("Waiting for a location fix…");
        gps.removeCallbacks(gpsTimeout);
        gps.postDelayed(gpsTimeout, 15_000);
    }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onPause() {
        simulation.stop();
        super.onPause();
        waitingForGpsFix = false;
        gps.removeCallbacks(gpsTimeout);
        if (locationManager != null) locationManager.removeUpdates(this);
    }
    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("gpsRequested", gpsRequested);
    }
}
