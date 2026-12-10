package com.fakegps.app

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fakegps.app.mock.GeoMath
import com.fakegps.app.mock.MockLocationProvider
import com.fakegps.app.mock.MockLocationService
import com.fakegps.app.mock.MockPoint
import com.fakegps.app.mock.MockState
import com.fakegps.app.mock.RollbackGuard
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Tasks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/**
 * End-to-end checks on a device or emulator: the fake position must reach both the
 * platform LocationManager and the Play services fused provider, and every way of
 * ending must hand location back to the real providers.
 */
@RunWith(AndroidJUnit4::class)
class MockLocationEndToEndTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val lm = context.getSystemService(LocationManager::class.java)
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun setUp() {
        val pkg = context.packageName
        shell("appops set $pkg android:mock_location allow")
        shell("pm grant $pkg android.permission.ACCESS_FINE_LOCATION")
        shell("pm grant $pkg android.permission.ACCESS_COARSE_LOCATION")
        if (Build.VERSION.SDK_INT >= 33) shell("pm grant $pkg android.permission.POST_NOTIFICATIONS")
        // The service is a foreground service, so start it from a visible activity.
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        MockLocationService.stop(context)
        waitUntil("service stopped") { !MockState.status.value.running }
        MockLocationProvider.forceReset(context)
        scenario.close()
    }

    @Test
    fun staticPointReachesLocationManagerAndFused_thenStopRestoresRealGps() {
        val target = MockPoint(48.858370, 2.294481) // Eiffel Tower
        MockLocationService.startPoint(context, target.latitude, target.longitude)
        waitUntil("mock running") { MockState.status.value.running && MockState.status.value.current != null }
        assertTrue("rollback flag set while active", RollbackGuard.wasActive(context))

        val gps = waitForLocation("gps near target") {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.takeIf { it.near(target, 10.0) }
        }
        assertTrue("fix is flagged as mock", gps.isMockFix())

        val fused = Tasks.await(
            LocationServices.getFusedLocationProviderClient(context)
                .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null),
            20, TimeUnit.SECONDS,
        )
        assertNotNull("fused provider returned a location", fused)
        assertTrue("fused location is the fake one: $fused", fused.near(target, 25.0))

        MockLocationService.stop(context)
        waitUntil("service stopped") { !MockState.status.value.running }
        assertFalse("rollback flag cleared", RollbackGuard.wasActive(context))
        assertGpsIsRealProvider()
    }

    @Test
    fun routeMovesAtSpeedAndEndsAsStaticPointAtDestination() {
        val start = 12.971600 to 77.594600
        val end = 12.973400 to 77.594600 // about 200 m north
        // 360 km/h = 100 m/s, so the trip takes about 2 seconds.
        MockLocationService.startRoute(context, listOf(start, end), 360f, roundTrip = false)
        waitUntil("route running") { MockState.status.value.running }
        waitUntil("arrived", timeoutMs = 20_000) { MockState.status.value.arrived }

        val destination = MockPoint(end.first, end.second)
        val gps = waitForLocation("gps at destination") {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?.takeIf { it.near(destination, 3.0) && it.speed == 0f }
        }
        assertEquals("bearing is north", 0f, gps.bearing, 1f)

        // Still holding the destination a few seconds later.
        SystemClock.sleep(3_000)
        val later = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        assertNotNull(later)
        assertTrue("still at destination", later!!.near(destination, 3.0))
        assertTrue(MockState.status.value.running)
    }

    @Test
    fun recoveryRemovesProvidersLeftByADeadProcess() {
        // Simulate a crash: providers registered and flag set, but no clean stop.
        val provider = MockLocationProvider(context)
        provider.start()
        RollbackGuard.markActive(context)
        provider.push(MockPoint(35.6586, 139.7454))

        assertTrue(RollbackGuard.recoverIfNeeded(context))
        assertFalse(RollbackGuard.wasActive(context))
        assertGpsIsRealProvider()
    }

    @Test
    fun revokedMockPermissionKeepsRollbackPendingUntilItIsGrantedAgain() {
        val pkg = context.packageName
        val provider = MockLocationProvider(context)
        provider.start()
        RollbackGuard.markActive(context)
        provider.push(MockPoint(51.5007, -0.1246))

        // The user deselects FakeGPS in Developer options while it is faking.
        shell("appops set $pkg android:mock_location deny")
        val cleanedUp = provider.stop()
        RollbackGuard.onStopped(context, cleanedUp)
        assertFalse("Android refuses removal without the permission", cleanedUp)
        assertTrue("rollback stays pending", RollbackGuard.wasActive(context))
        assertFalse("cannot recover yet", RollbackGuard.recoverIfNeeded(context))

        // The user selects FakeGPS again: the pending rollback now succeeds.
        shell("appops set $pkg android:mock_location allow")
        assertTrue(RollbackGuard.recoverIfNeeded(context))
        assertFalse(RollbackGuard.wasActive(context))
        assertGpsIsRealProvider()
    }

    /** After a test provider is removed, pushing to "gps" must fail: the real provider is back. */
    private fun assertGpsIsRealProvider() {
        try {
            lm.setTestProviderLocation(LocationManager.GPS_PROVIDER, Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 1.0
                longitude = 1.0
                accuracy = 1f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            })
            fail("gps is still a test provider")
        } catch (expected: IllegalArgumentException) {
            // Not a test provider any more.
        }
        assertTrue(lm.allProviders.contains(LocationManager.GPS_PROVIDER))
    }

    private fun Location.near(p: MockPoint, meters: Double) =
        GeoMath.distanceMeters(latitude, longitude, p.latitude, p.longitude) <= meters

    @Suppress("DEPRECATION")
    private fun Location.isMockFix() =
        if (Build.VERSION.SDK_INT >= 31) isMock else isFromMockProvider

    private fun shell(cmd: String) {
        instrumentation.uiAutomation.executeShellCommand(cmd).close()
        SystemClock.sleep(200)
    }

    private fun waitUntil(what: String, timeoutMs: Long = 10_000, check: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (check()) return
            SystemClock.sleep(200)
        }
        fail("Timed out waiting for $what (status=${MockState.status.value})")
    }

    private fun waitForLocation(what: String, get: () -> Location?): Location {
        var found: Location? = null
        waitUntil(what) { get().also { found = it } != null }
        return found!!
    }
}
