package com.fakegps.app.mock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.fakegps.app.MainActivity
import com.fakegps.app.R
import kotlin.random.Random

/**
 * Foreground service that keeps pushing the fake location while it runs.
 *
 * Every way the service ends (Stop button, notification action, error, or the system
 * destroying it) goes through [MockLocationProvider.stop], so the real GPS comes back.
 */
class MockLocationService : Service() {

    private lateinit var provider: MockLocationProvider
    private val handler = Handler(Looper.getMainLooper())
    private var anchor: MockPoint? = null
    private var simulator: RouteSimulator? = null
    private var paused = false
    private var lastTickMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            val point = nextPoint() ?: return
            try {
                provider.push(point)
                val sim = simulator
                MockState.update {
                    it.copy(
                        current = point,
                        progress = sim?.progress ?: 0f,
                        paused = paused,
                        arrived = sim?.finished == true,
                        speedKmh = sim?.let { s -> (s.speedMps * 3.6).toFloat() } ?: 0f,
                    )
                }
                updateNotification(point)
            } catch (e: Exception) {
                Log.e(TAG, "Injecting location failed", e)
                shutdown(errorMessage(e))
                return
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        provider = MockLocationProvider(this)
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_POINT -> {
                val lat = intent.getDoubleExtra(EXTRA_LAT, Double.NaN)
                val lon = intent.getDoubleExtra(EXTRA_LON, Double.NaN)
                if (!goForeground()) return START_NOT_STICKY
                if (lat.isNaN() || lon.isNaN()) {
                    shutdown("Invalid coordinates")
                } else {
                    beginPoint(MockPoint(lat, lon))
                }
            }
            ACTION_START_ROUTE -> {
                val route = pendingRoute
                pendingRoute = null
                if (!goForeground()) return START_NOT_STICKY
                if (route == null) {
                    shutdown("No route to follow")
                } else {
                    try {
                        beginRoute(
                            RouteSimulator(
                                route,
                                intent.getFloatExtra(EXTRA_SPEED_KMH, 40f).toDouble(),
                                intent.getBooleanExtra(EXTRA_ROUND_TRIP, false),
                            )
                        )
                    } catch (e: IllegalArgumentException) {
                        shutdown(e.message)
                    }
                }
            }
            ACTION_PAUSE -> setPaused(true)
            ACTION_RESUME -> setPaused(false)
            ACTION_SET_SPEED -> {
                simulator?.setSpeedKmh(intent.getFloatExtra(EXTRA_SPEED_KMH, 40f).toDouble())
                    ?: stopIfIdle()
            }
            ACTION_STOP -> {
                shutdown(null)
                return START_NOT_STICKY
            }
            else -> {
                // A null intent means the system restarted us after killing the process.
                // The route/point is gone, so restore the real GPS rather than freeze.
                RollbackGuard.onStopped(this, MockLocationProvider.forceReset(this))
                MockState.update { MockStatus() }
                stopSelf()
                return START_NOT_STICKY
            }
        }
        // Sticky so that, if the process is killed, the system restarts the service and the
        // branch above cleans up straight away instead of waiting for the next app launch.
        return START_STICKY
    }

    private fun beginPoint(point: MockPoint) {
        anchor = point
        simulator = null
        paused = false
        if (!ensureProvider()) return
        MockState.update {
            MockStatus(running = true, mode = MockMode.POINT, current = point)
        }
        restartTicks()
    }

    private fun beginRoute(sim: RouteSimulator) {
        anchor = null
        simulator = sim
        paused = false
        lastTickMs = SystemClock.elapsedRealtime()
        if (!ensureProvider()) return
        MockState.update {
            MockStatus(
                running = true,
                mode = MockMode.ROUTE,
                current = sim.current(),
                speedKmh = (sim.speedMps * 3.6).toFloat(),
            )
        }
        restartTicks()
    }

    private fun setPaused(value: Boolean) {
        if (simulator == null) {
            stopIfIdle()
            return
        }
        paused = value
        MockState.update { it.copy(paused = value) }
        restartTicks()
    }

    /** Control actions can recreate a dead service; make sure it does not linger. */
    private fun stopIfIdle() {
        if (!provider.isActive) stopSelf()
    }

    private fun ensureProvider(): Boolean {
        if (provider.isActive) return true
        return try {
            provider.start()
            RollbackGuard.markActive(this)
            true
        } catch (e: SecurityException) {
            shutdown("Select FakeGPS under Developer options > Select mock location app")
            false
        }
    }

    private fun restartTicks() {
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun nextPoint(): MockPoint? {
        simulator?.let { sim ->
            val now = SystemClock.elapsedRealtime()
            // Clamp so a delayed tick (device dozing) does not jump far ahead.
            val dt = ((now - lastTickMs) / 1000.0).coerceIn(0.0, 5.0)
            lastTickMs = now
            if (paused) return sim.current(moving = false)
            // A few percent of speed variation, like real traffic or walking.
            return sim.advance(dt * Random.nextDouble(0.95, 1.05))
        }
        return jitteredAnchor()
    }

    /** Static point with about a metre of noise, which looks like a real resting GPS fix. */
    private fun jitteredAnchor(): MockPoint? {
        val base = anchor ?: return null
        val (lat, lon) = GeoMath.offsetMeters(
            base.latitude, base.longitude,
            Random.nextDouble(-1.0, 1.0), Random.nextDouble(-1.0, 1.0),
        )
        return base.copy(latitude = lat, longitude = lon)
    }

    private fun shutdown(error: String?) {
        handler.removeCallbacks(tick)
        val cleanedUp = provider.stop()
        RollbackGuard.onStopped(this, cleanedUp)
        anchor = null
        simulator = null
        paused = false
        MockState.update {
            MockStatus(error = if (cleanedUp) error else STUCK_MESSAGE)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        if (provider.isActive) RollbackGuard.onStopped(this, provider.stop())
        MockState.update { it.copy(running = false, paused = false) }
        super.onDestroy()
    }

    /**
     * Android 14+ refuses a location foreground service without location permission (for
     * example if it was revoked after the app checked). Report it instead of crashing.
     */
    private fun goForeground(): Boolean = try {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(null),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
        true
    } catch (e: Exception) {
        Log.e(TAG, "Could not start foreground service", e)
        shutdown("Location permission is needed to fake the location")
        false
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun updateNotification(point: MockPoint) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(point))
    }

    private fun buildNotification(point: MockPoint?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val sim = simulator
        val text = when {
            point == null -> getString(R.string.notif_starting)
            sim == null -> "%.5f, %.5f".format(point.latitude, point.longitude)
            sim.finished -> getString(R.string.notif_arrived)
            paused -> getString(R.string.notif_paused, (sim.progress * 100).toInt())
            else -> getString(
                R.string.notif_route, (sim.progress * 100).toInt(), (sim.speedMps * 3.6).toInt()
            )
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_location)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
        if (sim != null && !sim.finished) {
            builder.setProgress(1000, (sim.progress * 1000).toInt(), false)
            val toggle = if (paused) ACTION_RESUME else ACTION_PAUSE
            builder.addAction(
                0,
                getString(if (paused) R.string.resume else R.string.pause),
                PendingIntent.getService(
                    this, 2, Intent(this, MockLocationService::class.java).setAction(toggle),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        return builder.addAction(0, getString(R.string.stop), stop).build()
    }

    private fun errorMessage(e: Exception): String = when (e) {
        is SecurityException -> "Mock location permission was revoked; real GPS restored"
        else -> "Fake location stopped: ${e.message ?: e.javaClass.simpleName}"
    }

    companion object {
        private const val TAG = "MockLocationService"
        private const val CHANNEL_ID = "mock_location"
        private const val NOTIFICATION_ID = 42
        private const val TICK_MS = 1000L

        const val STUCK_MESSAGE =
            "FakeGPS is no longer the mock location app, so Android kept the fake location. " +
                "Select FakeGPS again in Developer options to restore the real GPS, or restart the phone."

        const val ACTION_START_POINT = "com.fakegps.app.START_POINT"
        const val ACTION_START_ROUTE = "com.fakegps.app.START_ROUTE"
        const val ACTION_PAUSE = "com.fakegps.app.PAUSE"
        const val ACTION_RESUME = "com.fakegps.app.RESUME"
        const val ACTION_SET_SPEED = "com.fakegps.app.SET_SPEED"
        const val ACTION_STOP = "com.fakegps.app.STOP"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        const val EXTRA_SPEED_KMH = "speed_kmh"
        const val EXTRA_ROUND_TRIP = "round_trip"

        /**
         * Road routes can have tens of thousands of points, too many for an Intent, so the
         * route is handed over in memory (the service runs in the same process).
         */
        @Volatile
        private var pendingRoute: List<Pair<Double, Double>>? = null

        fun startPoint(context: Context, latitude: Double, longitude: Double) {
            val intent = Intent(context, MockLocationService::class.java)
                .setAction(ACTION_START_POINT)
                .putExtra(EXTRA_LAT, latitude)
                .putExtra(EXTRA_LON, longitude)
            ContextCompat.startForegroundService(context, intent)
        }

        fun startRoute(
            context: Context,
            route: List<Pair<Double, Double>>,
            speedKmh: Float,
            roundTrip: Boolean,
        ) {
            pendingRoute = route
            val intent = Intent(context, MockLocationService::class.java)
                .setAction(ACTION_START_ROUTE)
                .putExtra(EXTRA_SPEED_KMH, speedKmh)
                .putExtra(EXTRA_ROUND_TRIP, roundTrip)
            ContextCompat.startForegroundService(context, intent)
        }

        fun setPaused(context: Context, paused: Boolean) = sendControl(
            context, Intent(context, MockLocationService::class.java)
                .setAction(if (paused) ACTION_PAUSE else ACTION_RESUME)
        )

        fun setSpeed(context: Context, speedKmh: Float) = sendControl(
            context, Intent(context, MockLocationService::class.java)
                .setAction(ACTION_SET_SPEED)
                .putExtra(EXTRA_SPEED_KMH, speedKmh)
        )

        private fun sendControl(context: Context, intent: Intent) {
            if (MockState.status.value.running) context.startService(intent)
        }

        fun stop(context: Context) {
            if (!MockState.status.value.running) return
            context.startService(
                Intent(context, MockLocationService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
