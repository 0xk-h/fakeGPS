package com.fakegps.app.mock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSimulatorTest {

    // Two points about 1.11 km apart along a meridian.
    private val north = listOf(0.0 to 0.0, 0.01 to 0.0)

    @Test
    fun advancesAtConfiguredSpeed() {
        val sim = RouteSimulator(north, speedKmh = 36.0, roundTrip = false) // 10 m/s
        sim.advance(10.0)
        assertEquals(100.0, sim.travelled, 1e-6)
        val p = sim.current()
        assertEquals(0.0, p.longitude, 1e-9)
        assertEquals(0f, p.bearing, 0.5f)
        assertEquals(10f, p.speedMps, 1e-3f)
    }

    @Test
    fun stopsAtDestinationWithoutRoundTrip() {
        val sim = RouteSimulator(north, speedKmh = 3600.0, roundTrip = false)
        val p = sim.advance(60.0)
        assertTrue(sim.finished)
        assertEquals(1f, sim.progress, 1e-6f)
        assertEquals(0.01, p.latitude, 1e-9)
        assertEquals(0f, p.speedMps, 0f)
    }

    @Test
    fun roundTripTurnsAroundInsteadOfJumping() {
        val sim = RouteSimulator(north, speedKmh = 36.0, roundTrip = true)
        val total = sim.totalMeters
        sim.advance((total + 50.0) / 10.0)
        assertFalse(sim.finished)
        assertEquals(total - 50.0, sim.travelled, 1e-6)
        assertEquals(180f, sim.current().bearing, 0.5f)
    }

    @Test
    fun crossesWaypointsAcrossSegments() {
        val lShape = listOf(0.0 to 0.0, 0.001 to 0.0, 0.001 to 0.001)
        val sim = RouteSimulator(lShape, speedKmh = 36.0, roundTrip = false)
        val firstLeg = GeoMath.distanceMeters(0.0, 0.0, 0.001, 0.0)
        sim.advance((firstLeg + 20.0) / 10.0)
        val p = sim.current()
        assertEquals(0.001, p.latitude, 1e-6)
        assertEquals(90f, p.bearing, 0.5f)
    }

    @Test
    fun ignoresDuplicatePoints() {
        val sim = RouteSimulator(listOf(0.0 to 0.0, 0.0 to 0.0, 0.01 to 0.0), 10.0, false)
        assertEquals(GeoMath.distanceMeters(0.0, 0.0, 0.01, 0.0), sim.totalMeters, 1e-6)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSinglePointRoute() {
        RouteSimulator(listOf(1.0 to 1.0, 1.0 to 1.0), 10.0, false)
    }
}
