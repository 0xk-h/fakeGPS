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

    private val tick = object : Runnable {
        override fun run() {
            val point = nextPoint() ?: return
            try {
                provider.push(point)
                MockState.update { it.copy(current = point) }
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
                goForeground()
                if (lat.isNaN() || lon.isNaN()) {
                    shutdown("Invalid coordinates")
                } else {
                    beginPoint(MockPoint(lat, lon))
                }
            }
            ACTION_STOP -> shutdown(null)
            else -> shutdown(null)
        }
        return START_NOT_STICKY
    }

    private fun beginPoint(point: MockPoint) {
        anchor = point
        if (!ensureProvider()) return
        MockState.update {
            MockStatus(running = true, mode = MockMode.POINT, current = point)
        }
        restartTicks()
    }

    private fun ensureProvider(): Boolean {
        if (provider.isActive) return true
        return try {
            provider.start()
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

    /** Static point with about a metre of noise, which looks like a real resting GPS fix. */
    private fun nextPoint(): MockPoint? {
        val base = anchor ?: return null
        val (lat, lon) = GeoMath.offsetMeters(
            base.latitude, base.longitude,
            Random.nextDouble(-1.0, 1.0), Random.nextDouble(-1.0, 1.0),
        )
        return base.copy(latitude = lat, longitude = lon)
    }

    private fun shutdown(error: String?) {
        handler.removeCallbacks(tick)
        provider.stop()
        anchor = null
        MockState.update { MockStatus(error = error) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        provider.stop()
        MockState.update { it.copy(running = false, paused = false) }
        super.onDestroy()
    }

    private fun goForeground() {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(null),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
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
        val text = point?.let { "%.5f, %.5f".format(it.latitude, it.longitude) }
            ?: getString(R.string.notif_starting)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_location)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop), stop)
            .build()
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

        const val ACTION_START_POINT = "com.fakegps.app.START_POINT"
        const val ACTION_STOP = "com.fakegps.app.STOP"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"

        fun startPoint(context: Context, latitude: Double, longitude: Double) {
            val intent = Intent(context, MockLocationService::class.java)
                .setAction(ACTION_START_POINT)
                .putExtra(EXTRA_LAT, latitude)
                .putExtra(EXTRA_LON, longitude)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            if (!MockState.status.value.running) return
            context.startService(
                Intent(context, MockLocationService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
