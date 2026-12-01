package com.clony.signalcheck.fixture;
import android.util.AtomicFile;
import java.io.*;
import java.util.Properties;

public final class BatteryFixture {
    public static final String PACKAGE = "com.clony.signalcheck";
    public static final String OPT_IN = "com.clony.simulation.BATTERY_FIXTURE_V1";
    public final boolean fluctuate;
    public enum Charge { DISCHARGING, CHARGING, FULL }
    public enum Thermal { NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY, SHUTDOWN }

    public final int percent;
    public final double batteryCelsius;
    public final int chargeMicroAh;
    public final Charge charging;
    public final double sensorCelsius;
    public final Thermal throttling;

    public BatteryFixture(int percent, double batteryCelsius, int chargeMicroAh, Charge charging,
                          double sensorCelsius, Thermal throttling) {
        this(percent, batteryCelsius, chargeMicroAh, charging, sensorCelsius, throttling, false);
    }

    public BatteryFixture(int percent, double batteryCelsius, int chargeMicroAh, Charge charging,
                          double sensorCelsius, Thermal throttling, boolean fluctuate) {
        this.fluctuate = fluctuate;
        if (percent < 0 || percent > 100 || chargeMicroAh < 0 || !validTemperature(batteryCelsius)
                || !validTemperature(sensorCelsius) || charging == null || throttling == null) {
            throw new IllegalArgumentException("Invalid simulation values");
        }
        this.percent = percent;
        this.batteryCelsius = batteryCelsius;
        this.chargeMicroAh = chargeMicroAh;
        this.charging = charging;
        this.sensorCelsius = sensorCelsius;
        this.throttling = throttling;
    }

    private static boolean validTemperature(double value) {
        return Double.isFinite(value) && value >= -273.15;
    }

    private static AtomicFile file(File virtualRoot) {
        File globalDir = new File(virtualRoot, "global_config");
        if (!globalDir.exists()) globalDir.mkdirs();
        return new AtomicFile(new File(globalDir, "global_battery_sim.properties"));
    }

    /** BlackBox gives each guest a files directory below <root>/data/user/<id>/<package>. */
    public static BatteryFixture readForCopy(File files) throws IOException {
        File data = files;
        for (int i = 0; i < 3 && data != null; i++) data = data.getParentFile();
        if (data == null || !"user".equals(data.getName())) return null;
        data = data.getParentFile();
        if (data == null || !"data".equals(data.getName())) return null;
        File root = data.getParentFile();
        if (root == null || !"blackbox".equals(root.getName())) return null;
        return read(root);
    }

    public static BatteryFixture read(File virtualRoot) throws IOException {
        Properties p = new Properties();
        AtomicFile af = file(virtualRoot);
        if (!af.getBaseFile().exists()) return null;

        try (InputStream in = af.openRead()) {
            p.load(in);
        } catch (FileNotFoundException e) {
            return null;
        }
        try {
            return new BatteryFixture(Integer.parseInt(p.getProperty("percent")),
                    Double.parseDouble(p.getProperty("batteryCelsius")), Integer.parseInt(p.getProperty("microAh")),
                    Charge.valueOf(p.getProperty("charging")), Double.parseDouble(p.getProperty("sensorCelsius")),
                    Thermal.valueOf(p.getProperty("thermal")), Boolean.parseBoolean(p.getProperty("fluctuate", "false")));
        } catch (RuntimeException e) {
            throw new IOException("Unreadable Global Battery fixture", e);
        }
    }

    public static void save(File virtualRoot, BatteryFixture fixture) throws IOException {
        AtomicFile target = file(virtualRoot);
        if (fixture == null) {
            target.delete();
            return;
        }
        Properties p = new Properties();
        p.setProperty("percent", Integer.toString(fixture.percent));
        p.setProperty("batteryCelsius", Double.toString(fixture.batteryCelsius));
        p.setProperty("microAh", Integer.toString(fixture.chargeMicroAh));
        p.setProperty("charging", fixture.charging.name());
        p.setProperty("sensorCelsius", Double.toString(fixture.sensorCelsius));
        p.setProperty("fluctuate", Boolean.toString(fixture.fluctuate));
        p.setProperty("thermal", fixture.throttling.name());

        FileOutputStream out = target.startWrite();
        try {
            p.store(out, null);
            target.finishWrite(out);
        } catch (IOException e) {
            target.failWrite(out);
            throw e;
        }
    }
}