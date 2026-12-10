package com.fakegps.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceSearchTest {
    @Test
    fun parsesCommaSeparatedCoordinates() {
        assertNotNull(PlaceSearch.parseCoordinates("12.9716, 77.5946"))
        assertEquals(12.9716, PlaceSearch.parseCoordinates("12.9716, 77.5946")!!.latitude, 1e-9)
        assertEquals(77.5946, PlaceSearch.parseCoordinates("12.9716,77.5946")!!.longitude, 1e-9)
    }

    @Test
    fun parsesNegativeSpaceSeparatedCoordinates() {
        val p = PlaceSearch.parseCoordinates("-33.8688 151.2093")!!
        assertEquals(-33.8688, p.latitude, 1e-9)
        assertEquals(151.2093, p.longitude, 1e-9)
    }

    @Test
    fun rejectsOutOfRangeAndText() {
        assertNull(PlaceSearch.parseCoordinates("95.0, 10.0"))
        assertNull(PlaceSearch.parseCoordinates("10.0, 190.0"))
        assertNull(PlaceSearch.parseCoordinates("Bangalore"))
    }
}
