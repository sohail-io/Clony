package com.clony.signalcheck;

import android.Manifest;
import com.clony.signalcheck.fixture.BatteryFixture;
import com.clony.signalcheck.fixture.BatterySimulationSession;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Build;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import java.util.List;
import java.util.function.Supplier;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ScrollView;
import java.util.Locale;

public class SignalCheckActivity extends Activity implements LocationListener {
    private TextView telephony;
    private TextView timeZone;
    private TextView gps;
    private TextView batteryTest;
    private final BatterySimulationSession simulation = new BatterySimulationSession();
    private LocationManager locationManager;
    private boolean gpsRequested;
    private boolean missingSimFields;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        locationManager = getSystemService(LocationManager.class);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad, pad, pad);
        telephony = new TextView(this);
        telephony.setTextSize(18);
        telephony.setTextIsSelectable(true);
        body.addView(telephony);
        timeZone = new TextView(this);
        timeZone.setTextSize(18);
        timeZone.setTextIsSelectable(true);
        body.addView(timeZone);
        Button refresh = new Button(this);
        refresh.setText("Refresh SIM and timezone");
        refresh.setOnClickListener(v -> {
            readTelephony();
            readTimeZone();
            if (missingSimFields && checkAccess(Manifest.permission.READ_PHONE_STATE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] {Manifest.permission.READ_PHONE_STATE}, 2);
            }
        });
        body.addView(refresh);
        gps = new TextView(this);
        gps.setTextSize(18);
        gps.setTextIsSelectable(true);
        gps.setText("Tap Read GPS to request a location fix.");
        body.addView(gps);
        Button read = new Button(this);
        read.setText("Read GPS");
        read.setOnClickListener(v -> {
            gpsRequested = true;
            if (checkAccess(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                listen();
            } else {
                requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
            }
        });
        body.addView(read);
        batteryTest = new TextView(this);
        batteryTest.setTextSize(18);
        body.addView(batteryTest);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        setContentView(scroll);
        gpsRequested = saved != null && saved.getBoolean("gpsRequested");
    }

    private int checkAccess(String permission) {
        if (Build.VERSION.SDK_INT >= 29) {
            // Android attributes foreground service calls to this context's operation package.
            return getPackageManager().checkPermission(permission, getOpPackageName());
        }
        return checkSelfPermission(permission);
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

    private SubscriptionInfo currentSubscription() {
        SubscriptionManager manager = getSystemService(SubscriptionManager.class);
        if (manager == null) return null;
        List<SubscriptionInfo> active = manager.getActiveSubscriptionInfoList();
        if (active == null || active.isEmpty()) return null;
        if (active.size() == 1) return active.get(0);
        int defaultId = SubscriptionManager.getDefaultSubscriptionId();
        for (SubscriptionInfo info : active) {
            if (info.getSubscriptionId() == defaultId) return info;
        }
        return null;
    }

    private void readTelephony() {
        TelephonyManager tm = getSystemService(TelephonyManager.class);
        if (tm == null) {
            telephony.setText("Telephony service unavailable.");
            return;
        }
        String simState = read(() -> {
            switch (tm.getSimState()) {
                case TelephonyManager.SIM_STATE_READY: return "ready";
                case TelephonyManager.SIM_STATE_ABSENT: return "absent";
                case TelephonyManager.SIM_STATE_UNKNOWN: return "unknown";
                default: return "not ready";
            }
        });
        String country = read(tm::getSimCountryIso);
        String network = read(tm::getNetworkCountryIso);
        String carrier = read(tm::getSimOperatorName);
        String code = read(tm::getSimOperator);
        missingSimFields = country.isEmpty() || carrier.isEmpty() || code.isEmpty();
        SubscriptionInfo info = null;
        String note = "";
        if (missingSimFields) {
            if (checkAccess(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                note = "Phone access is needed to check the active subscription. Tap Refresh SIM readings.";
            } else {
                try {
                    info = currentSubscription();
                    if (info == null) note = "No unambiguous active subscription was returned.";
                } catch (SecurityException | UnsupportedOperationException e) {
                    note = "Active subscription unavailable: " + e.getClass().getSimpleName();
                }
            }
        }
        String subCode = "";
        if (info != null && Build.VERSION.SDK_INT >= 29) {
            String mcc = info.getMccString(), mnc = info.getMncString();
            if (mcc != null && mcc.matches("[0-9]{3}") && mnc != null && mnc.matches("[0-9]{2,3}")) {
                subCode = mcc + mnc;
            }
        }
        String subCarrier = info != null && info.getCarrierName() != null ? info.getCarrierName().toString() : "";
        telephony.setText("SIM country: " + display(country, info == null ? "" : info.getCountryIso())
            + "\nNetwork country: " + display(network, "")
            + "\nSIM carrier: " + display(carrier, subCarrier)
            + "\nSIM MCC/MNC: " + display(code, subCode)
            + "\nDefault SIM state: " + display(simState, "")
            + (note.isEmpty() ? "" : "\n" + note));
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
        if (gpsRequested && checkAccess(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) listen();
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
        if (checkAccess(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) listen();
        else gps.setText("Allow precise location in Android app permissions. For a copy, open Clony’s permissions; for the standalone app, open Signal Check’s permissions.");
    }

    private void listen() {
        try {
            if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                gps.setText("GPS is off. Enable device Location and tap Read GPS.");
                return;
            }
            gps.setText("Waiting for a GPS fix…");
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this);
            Location last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last != null) showFix(last);
        } catch (RuntimeException e) {
            gps.setText("GPS unavailable: " + e.getClass().getSimpleName());
        }
    }

    @SuppressWarnings("deprecation")
    private void showFix(Location fix) {
        long age = Math.max(0, SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos()) / 1_000_000_000L;
        gps.setText(String.format(Locale.US, "GPS: %.6f, %.6f\nMock: %s\nFix age when read: %d s",
            fix.getLatitude(), fix.getLongitude(), fix.isFromMockProvider(), age));
    }

    @Override public void onLocationChanged(Location fix) { showFix(fix); }
    @Override public void onProviderDisabled(String provider) { gps.setText("GPS provider disabled."); }
    @Override public void onProviderEnabled(String provider) { gps.setText("Waiting for a GPS fix…"); }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onPause() {
        simulation.stop();
        super.onPause();
        locationManager.removeUpdates(this);
    }
    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("gpsRequested", gpsRequested);
    }
}
