# Battery simulation for an opt-in game

Clony stores one shared profile for participating copies. To use it in a game you develop, compile the Java sources in this directory into your Android app, then declare the following inside the app manifest’s `<application>` element.

```xml
<meta-data android:name="com.clony.simulation.BATTERY_FIXTURE_V1"
    android:value="true" />
```

Keep one `BatterySimulationSession` for the game activity. Call `session.start(getFilesDir(), this::onSimulatedBatteryReading)` in `onResume`, and `session.stop()` in `onPause`. Handle `IOException` when starting. In the callback, a null reading means simulation is off. See `SignalCheckActivity.java` for a complete example.

Each foreground session starts at the saved level and battery temperature. With **Fluctuate while open** enabled, they change independently every ten seconds. Each step is one or two percentage points or degrees Celsius, within two of the saved baseline and within the battery bounds. The sensor temperature, charge counter, charging state and throttling level are the separately saved values. Readings are delivered to the app’s callback.
