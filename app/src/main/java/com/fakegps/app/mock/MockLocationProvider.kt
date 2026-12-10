package com.fakegps.app.mock

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices

/**
 * Injects fake locations into the system through Android's official mock location API.
 *
 * Test providers replace the real GPS and network providers, so every app that reads
 * [LocationManager] receives the fake position. The fused provider from Google Play
 * services is put into mock mode too, which covers apps that use FusedLocationProviderClient.
 *
 * [stop] removes every test provider and turns fused mock mode off, which hands control
 * back to the real hardware providers.
 */
class MockLocationProvider(context: Context) {

    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(LocationManager::class.java)
    private val fused: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(appContext)

    private val activeProviders = mutableSetOf<String>()
    private var fusedMockEnabled = false

    val isActive: Boolean get() = activeProviders.isNotEmpty()

    /**
     * Registers the test providers.
     *
     * @throws SecurityException when this app is not selected as the mock location app
     * in Developer options.
     */
    @SuppressLint("MissingPermission")
    fun start() {
        if (isActive) return
        for (provider in MOCKED_PROVIDERS) {
            // A provider left over from an earlier run (for example after a crash) would
            // make addTestProvider fail, so clear it first.
            removeQuietly(locationManager, provider)
            try {
                addTestProvider(provider)
                locationManager.setTestProviderEnabled(provider, true)
                activeProviders += provider
            } catch (e: SecurityException) {
                stop()
                throw e
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Could not add test provider $provider", e)
            }
        }
        if (activeProviders.isEmpty()) {
            throw SecurityException("No test provider could be registered")
        }
        try {
            fused.setMockMode(true)
                .addOnSuccessListener { fusedMockEnabled = true }
                .addOnFailureListener { Log.w(TAG, "Fused mock mode unavailable", it) }
            fusedMockEnabled = true
        } catch (e: Exception) {
            Log.w(TAG, "Fused mock mode unavailable", e)
        }
    }

    /** Publishes [point] to every mocked provider. */
    @SuppressLint("MissingPermission")
    fun push(point: MockPoint) {
        for (provider in activeProviders.toList()) {
            locationManager.setTestProviderLocation(provider, point.toLocation(provider))
        }
        if (fusedMockEnabled) {
            try {
                fused.setMockLocation(point.toLocation(FUSED_PROVIDER))
            } catch (e: Exception) {
                Log.w(TAG, "Fused mock location rejected", e)
            }
        }
    }

    /**
     * Removes all test providers and restores the real location sources. Safe to call twice.
     *
     * @return false if Android refused to remove a provider. That happens when FakeGPS is no
     * longer the selected mock location app; the fake location then stays until it is selected
     * again (see [RollbackGuard]) or the phone restarts.
     */
    @SuppressLint("MissingPermission")
    fun stop(): Boolean {
        var removedAll = true
        for (provider in activeProviders.toList()) {
            try {
                locationManager.setTestProviderEnabled(provider, false)
            } catch (e: Exception) {
                Log.w(TAG, "Disable $provider failed", e)
            }
            removedAll = removeQuietly(locationManager, provider) && removedAll
        }
        activeProviders.clear()
        if (fusedMockEnabled) {
            try {
                fused.setMockMode(false)
            } catch (e: Exception) {
                Log.w(TAG, "Could not leave fused mock mode", e)
            }
            fusedMockEnabled = false
        }
        return removedAll
    }

    @Suppress("DEPRECATION")
    private fun addTestProvider(provider: String) {
        val isGps = provider == LocationManager.GPS_PROVIDER
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val props = ProviderProperties.Builder()
                .setHasNetworkRequirement(!isGps)
                .setHasSatelliteRequirement(isGps)
                .setHasAltitudeSupport(true)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(
                    if (isGps) ProviderProperties.ACCURACY_FINE else ProviderProperties.ACCURACY_COARSE
                )
                .build()
            locationManager.addTestProvider(provider, props)
        } else {
            locationManager.addTestProvider(
                provider,
                !isGps, // requiresNetwork
                isGps, // requiresSatellite
                false, // requiresCell
                false, // hasMonetaryCost
                true, // supportsAltitude
                true, // supportsSpeed
                true, // supportsBearing
                Criteria.POWER_LOW,
                if (isGps) Criteria.ACCURACY_FINE else Criteria.ACCURACY_COARSE,
            )
        }
    }

    private fun MockPoint.toLocation(provider: String): Location = Location(provider).also {
        it.latitude = latitude
        it.longitude = longitude
        it.altitude = altitude
        it.speed = speedMps
        it.bearing = bearing
        it.accuracy = if (provider == LocationManager.NETWORK_PROVIDER) 12f else 3.5f
        it.time = System.currentTimeMillis()
        it.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        it.verticalAccuracyMeters = 4f
        it.speedAccuracyMetersPerSecond = 0.5f
        it.bearingAccuracyDegrees = 5f
        it.extras = Bundle().apply { putInt("satellites", 12) }
    }

    companion object {
        private const val TAG = "MockLocationProvider"
        private const val FUSED_PROVIDER = "fused"
        val MOCKED_PROVIDERS = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)

        /** True when this app is the one selected under Developer options > Select mock location app. */
        fun isSelectedMockApp(context: Context): Boolean {
            val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appOps.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.packageName
                    )
                } else {
                    @Suppress("DEPRECATION")
                    appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.packageName
                    )
                }
            } catch (e: Exception) {
                return false
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }

        /**
         * Removes test providers this app may have left behind, even ones registered by an
         * earlier process, and leaves fused mock mode. Safe to call at any time.
         *
         * @return false if a provider is still registered because Android refused to remove it.
         */
        @SuppressLint("MissingPermission")
        fun forceReset(context: Context): Boolean {
            val lm = context.getSystemService(LocationManager::class.java) ?: return false
            var removedAll = true
            for (provider in MOCKED_PROVIDERS) {
                try {
                    lm.setTestProviderEnabled(provider, false)
                } catch (_: Exception) {
                    // Not one of ours, or already gone.
                }
                removedAll = removeQuietly(lm, provider) && removedAll
            }
            try {
                LocationServices.getFusedLocationProviderClient(context).setMockMode(false)
            } catch (e: Exception) {
                Log.w(TAG, "Could not leave fused mock mode", e)
            }
            return removedAll
        }

        /** @return true if [provider] is no longer a test provider. */
        private fun removeQuietly(lm: LocationManager, provider: String): Boolean = try {
            lm.removeTestProvider(provider)
            true
        } catch (_: IllegalArgumentException) {
            true // Not registered: nothing to remove.
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to remove $provider", e)
            false
        }
    }
}
