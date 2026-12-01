package com.clony.signalcheck.fixture;

import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/** Call start in onResume and stop in onPause. The saved per-copy profile is never mutated. */
public final class BatterySimulationSession {
    private static final long INTERVAL_MS = 10_000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BatteryFixture baseline;
    private Consumer<BatteryFixture> listener;
    private int percentOffset;
    private int tempOffset;

    public void start(File files, Consumer<BatteryFixture> onReading) throws IOException {
        stop();
        baseline = BatteryFixture.readForCopy(files);
        listener = onReading;
        onReading.accept(baseline);
        schedule();
    }

    public void stop() {
        handler.removeCallbacks(tick);
        baseline = null;
        listener = null;
        percentOffset = 0;
        tempOffset = 0;
    }

    private void schedule() {
        if (baseline != null && baseline.fluctuate) handler.postDelayed(tick, INTERVAL_MS);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            BatteryFixture b = baseline;
            if (b == null || listener == null) return;
            percentOffset = nextOffset(percentOffset, b.percent, 0, 100);
            tempOffset = nextOffset(tempOffset, b.batteryCelsius, -273.15, Double.MAX_VALUE);
            listener.accept(new BatteryFixture(b.percent + percentOffset, b.batteryCelsius + tempOffset,
                    b.chargeMicroAh, b.charging, b.sensorCelsius, b.throttling, true));
            schedule();
        }
    };

    // Choose only reachable neighbouring offsets, including at 0% and 100%.
    private static int nextOffset(int previous, double base, double min, double max) {
        int[] choices = new int[4];
        int count = 0;
        for (int offset = -2; offset <= 2; offset++) {
            int step = Math.abs(previous - offset);
            if (step >= 1 && step <= 2 && base + offset >= min && base + offset <= max) {
                choices[count++] = offset;
            }
        }
        return choices[ThreadLocalRandom.current().nextInt(count)];
    }
}
