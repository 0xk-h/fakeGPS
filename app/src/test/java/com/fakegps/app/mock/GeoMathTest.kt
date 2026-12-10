package com.fakegps.app.mock

import org.junit.Assert.assertEquals
import org.junit.Test

class GeoMathTest {
    @Test
    fun oneDegreeOfLatitudeIsAbout111Km() {
        assertEquals(111_195.0, GeoMath.distanceMeters(0.0, 0.0, 1.0, 0.0), 10.0)
    }

    @Test
    fun bearingsPointToCompassDirections() {
        assertEquals(0f, GeoMath.bearingDegrees(0.0, 0.0, 1.0, 0.0), 0.01f)
        assertEquals(90f, GeoMath.bearingDegrees(0.0, 0.0, 0.0, 1.0), 0.01f)
        assertEquals(180f, GeoMath.bearingDegrees(1.0, 0.0, 0.0, 0.0), 0.01f)
        assertEquals(270f, GeoMath.bearingDegrees(0.0, 1.0, 0.0, 0.0), 0.01f)
    }

    @Test
    fun offsetMovesByRequestedMeters() {
        val (lat, lon) = GeoMath.offsetMeters(12.0, 77.0, 30.0, 40.0)
        assertEquals(50.0, GeoMath.distanceMeters(12.0, 77.0, lat, lon), 0.1)
    }
}
