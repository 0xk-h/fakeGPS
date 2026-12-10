package com.fakegps.app.routing

import org.junit.Assert.assertEquals
import org.junit.Test

class RoadRouterTest {
    @Test
    fun decodesReferencePolyline() {
        // Example from Google's encoded polyline documentation (precision 1e5).
        val points = RoadRouter.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 1e5)
        assertEquals(3, points.size)
        assertEquals(38.5, points[0].first, 1e-6)
        assertEquals(-120.2, points[0].second, 1e-6)
        assertEquals(40.7, points[1].first, 1e-6)
        assertEquals(-120.95, points[1].second, 1e-6)
        assertEquals(43.252, points[2].first, 1e-6)
        assertEquals(-126.453, points[2].second, 1e-6)
    }
}
