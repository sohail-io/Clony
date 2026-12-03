package com.clony

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Binder
import android.os.IBinder
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore
import java.util.Locale
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

internal data class TestCoordinates(val latitude: Double, val longitude: Double) {
    fun settingFor(region: SimRegionLocation?): String =
        if (latitude == region?.latitude && longitude == region.longitude) "region" else "$latitude,$longitude"

    companion object {
        fun fromSetting(value: String, region: SimRegionLocation?): TestCoordinates? {
            if (value.equals("off", ignoreCase = true)) return null
            if (value == "region") return region?.let { TestCoordinates(it.latitude, it.longitude) }
            val pair = value.split(',', limit = 2)
            return if (pair.size == 2) parse(pair[0], pair[1]) else null
        }

        fun parse(latitude: String, longitude: String): TestCoordinates? {
            val lat = latitude.trim().toDoubleOrNull() ?: return null
            val lon = longitude.trim().toDoubleOrNull() ?: return null
            return if (lat in -90.0..90.0 && lon in -180.0..180.0) TestCoordinates(lat, lon) else null
        }
    }
}

class MockGpsService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val manager by lazy { getSystemService(LocationManager::class.java) }
    private val session by lazy { getSharedPreferences("mock_gps_session", MODE_PRIVATE) }
    private val foregroundCopies = linkedMapOf<String, TestCoordinates>()
    private var manual = false
    private var deadline = 0L
    private var coordinates: TestCoordinates? = null

    private val publish = object : Runnable {
        override fun run() {
            val point = coordinates ?: return
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) {
                manual = false
                resumeCopyOrFinish("GPS test finished.")
                return
            }
            try {
                val fix = Location(LocationManager.GPS_PROVIDER).apply {
                    latitude = point.latitude
                    longitude = point.longitude
                    accuracy = 5f
                    time = System.currentTimeMillis()
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                }
                manager.setTestProviderLocation(LocationManager.GPS_PROVIDER, fix)
                handler.postDelayed(this, minOf(1_000L, remaining))
            } catch (e: RuntimeException) {
                finishTest(errorMessage(e))
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION, notification())
        handler.removeCallbacks(publish)
        manual = false
        deadline = intent?.getLongExtra("deadline", 0L) ?: 0L
        if (intent?.action != START || deadline <= SystemClock.elapsedRealtime()) {
            foregroundCopies.clear()
            finishTest("GPS test stopped.")
            return START_NOT_STICKY
        }
        val point = TestCoordinates.parse(intent.getStringExtra("lat").orEmpty(), intent.getStringExtra("lon").orEmpty())
        if (point == null) {
            finishTest("Enter valid latitude and longitude values.")
            return START_NOT_STICKY
        }
        manual = true
        publishAt(point, deadline)
        return START_REDELIVER_INTENT
    }

    @Suppress("DEPRECATION")
    private fun publishAt(point: TestCoordinates, until: Long) {
        handler.removeCallbacks(publish)
        deadline = until
        try {
            if (!active) manager.addTestProvider(LocationManager.GPS_PROVIDER, false, true, false, false,
                true, true, true, Criteria.POWER_LOW, Criteria.ACCURACY_FINE)
            session.edit().putBoolean("ownsProvider", true).apply()
            manager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true)
            coordinates = point
            active = true
            status = "Testing GPS at ${point.latitude}, ${point.longitude}"
            publish.run()
        } catch (e: RuntimeException) {
            finishTest(errorMessage(e))
        }
    }

    private fun errorMessage(e: RuntimeException) = if (e is SecurityException)
        "Select Clony under Android Developer options → Select mock location app, then try again."
    else e.message ?: "Android could not start the mock GPS test."

    private fun releaseProvider() {
        handler.removeCallbacks(publish)
        coordinates = null
        active = false
        if (session.getBoolean("ownsProvider", false)) {
            try {
                manager.removeTestProvider(LocationManager.GPS_PROVIDER)
            } catch (_: IllegalArgumentException) {
                // Android already removed this test provider.
            } catch (_: SecurityException) {
                // The user selected another mock location app.
            }
            session.edit().remove("ownsProvider").apply()
        }
    }

    private fun finishTest(message: String) {
        manual = false
        releaseProvider()
        status = message
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (active) status = "GPS test stopped."
        releaseProvider()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("mock_gps", "Mock GPS tests", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            Notification.Builder(this, channel.id)
        } else Notification.Builder(this)
        val stop = PendingIntent.getService(this, 1, Intent(this, MockGpsService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return builder.setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Clony mock GPS test")
            .setContentText("Device-wide test location is active.")
            .setOngoing(true).addAction(android.R.drawable.ic_delete, "Stop test", stop).build()
    }

    override fun onBind(intent: Intent): IBinder {
        val key = intent.dataString
        val pkg = intent.getStringExtra("copyPackage")
        val user = intent.getIntExtra("copyUser", -1)
        if (key != null && pkg != null && user >= 0) {
            val settings = CloneNetworkIdentityStore.read(this, pkg, user)
            val region = simRegionLocations[settings.simCountryIso.trim().lowercase(Locale.ROOT)]
            TestCoordinates.fromSetting(settings.activeGps, region)?.let { point ->
                foregroundCopies[key] = point
                if (!manual) {
                    startForeground(NOTIFICATION, notification())
                    publishAt(point, Long.MAX_VALUE)
                }
            }
        }
        return Binder()
    }

    override fun onUnbind(intent: Intent): Boolean {
        if (foregroundCopies.remove(intent.dataString) != null && !manual) {
            resumeCopyOrFinish("Automatic GPS stopped.")
        }
        return false
    }

    private fun resumeCopyOrFinish(message: String) {
        val point = foregroundCopies.values.lastOrNull()
        if (point == null) finishTest(message) else publishAt(point, Long.MAX_VALUE)
    }

    companion object {
        private const val START = "com.clony.START_GPS_TEST"
        private const val STOP = "com.clony.STOP_GPS_TEST"
        private const val NOTIFICATION = 7319
        internal var active by mutableStateOf(false)
            private set
        internal var status by mutableStateOf("")
            private set

        internal fun start(context: Context, point: TestCoordinates) {
            val command = Intent(context, MockGpsService::class.java).setAction(START)
                .putExtra("lat", point.latitude.toString()).putExtra("lon", point.longitude.toString())
                .putExtra("deadline", SystemClock.elapsedRealtime() + 120_000L)
            ContextCompat.startForegroundService(context, command)
        }

        internal fun stop(context: Context) {
            context.startService(Intent(context, MockGpsService::class.java).setAction(STOP))
        }
    }
}
