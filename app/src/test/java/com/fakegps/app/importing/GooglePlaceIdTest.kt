package com.fakegps.app.importing

import com.fakegps.app.mock.GeoMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GooglePlaceIdTest {
    private fun assertWithin(meters: Double, id: String, lat: Double, lon: Double) {
        val (a, b) = GooglePlaceId.approximatePosition(id)!!
        val off = GeoMath.distanceMeters(a, b, lat, lon)
        assertTrue("$id is ${off.toInt()} m off", off <= meters)
    }

    @Test
    fun roughPositionOfSmallPlacesIsClose() {
        // Exact positions as Google gives them for these place IDs.
        assertWithin(50.0, "0x3a526656f3050b69:0x944a9f94df8820ee", 13.0425866, 80.2352884) // restaurant
        assertWithin(50.0, "0x3a5265ffa1216265:0x47ee704562150916", 13.0851617, 80.275155) // station
    }

    @Test
    fun roughPositionOfLargeAreasCanBeKilometresOff() {
        // Marina Beach is a 6 km strip; its ID points about 8 km from Google's pin. Callers
        // must not trust it as exact.
        assertWithin(10_000.0, "0x3a5269dcdbe54c39:0xa34656d98a6ba90b", 13.0471263, 80.2824339)
    }

    @Test
    fun rejectsIdsThatAreNotCells() {
        assertNull(GooglePlaceId.approximatePosition("0x0:0x1"))
        assertNull(GooglePlaceId.approximatePosition("0xffffffffffffffff:0x1")) // face 7
        assertNull(GooglePlaceId.approximatePosition("not an id"))
    }

    @Test
    fun findsIdsInText() {
        assertEquals(
            "0x3a526656f3050b69:0x944a9f94df8820ee",
            GooglePlaceId.find("data=!4m2!3m1!1s0x3a526656f3050b69:0x944a9f94df8820ee?utm_source=x"),
        )
        assertEquals(2, GooglePlaceId.findAll("!1s0x1a:0x2b!8m2!1s0x3c:0x4d").size)
    }
}
