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

    @Test
    fun shortensGoogleStyleAddresses() {
        // As shared by Google Maps for a small restaurant; the full text matches nothing.
        assertEquals(
            listOf(
                "Murugan Idli Shop, T. Nagar",
                "Murugan Idli Shop, Chennai",
                "Gopathy Narayana Rd, T. Nagar, Chennai",
                "T. Nagar, Chennai",
            ),
            PlaceSearch.queryVariants(
                "Murugan Idli Shop, 2 5, Gopathy Narayana Rd, T. Nagar, Chennai, Tamil Nadu 600017, India"
            ),
        )
    }

    @Test
    fun shortQueriesHaveFewOrNoVariants() {
        assertEquals(emptyList<String>(), PlaceSearch.queryVariants("Marina Beach"))
        assertEquals(listOf("Saravana Stores, Porur"), PlaceSearch.queryVariants("Saravana Stores, 12, Porur"))
    }

    @Test
    fun readsPhotonGeoJson() {
        val body = """{"features":[{"geometry":{"coordinates":[80.2301551,13.0378221],"type":"Point"},
            "properties":{"name":"Murugan Idli Shop","street":"Nathamuni Street","city":"Chennai",
            "country":"India"}}]}"""
        val p = PlaceSearch.parsePhoton(body).single()
        assertEquals(13.0378221, p.latitude, 1e-9)
        assertEquals(80.2301551, p.longitude, 1e-9)
        assertEquals("Murugan Idli Shop, Nathamuni Street, Chennai, India", p.name)
    }

    @Test
    fun nearbyPlacesComeFirstButKeepMatchOrder() {
        val chennai = 13.08 to 80.27
        val delhi = Place("Saravana Bhavan, New Delhi", 28.63, 77.22)
        val marina = Place("Marina Beach, Chennai", 13.05, 80.28)
        val beach = Place("Chennai Beach, Royapuram", 13.09, 80.29)
        assertEquals(listOf(marina, beach, delhi), PlaceSearch.rank(listOf(delhi, marina, beach), chennai))
        assertEquals(listOf(delhi, marina), PlaceSearch.rank(listOf(delhi, marina), null))
    }
}
