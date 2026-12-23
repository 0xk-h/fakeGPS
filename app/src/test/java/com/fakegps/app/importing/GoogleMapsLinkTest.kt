package com.fakegps.app.importing

import com.fakegps.app.routing.TravelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleMapsLinkTest {

    private fun route(url: String) = GoogleMapsLink.parse(url) as MapsLink.Route
    private fun point(url: String) = (GoogleMapsLink.parse(url) as MapsLink.Point).stop

    @Test
    fun findsLinkInSharedText() {
        val text = "Chennai Central to Marina Beach\nhttps://maps.app.goo.gl/AbC123xyz?g_st=ac"
        assertEquals("https://maps.app.goo.gl/AbC123xyz?g_st=ac", GoogleMapsLink.extractUrl(text))
        assertTrue(GoogleMapsLink.isShortLink("https://maps.app.goo.gl/AbC123xyz"))
        assertNull(GoogleMapsLink.extractUrl("see https://example.com/maps/dir/a/b"))
    }

    @Test
    fun directionsWithCoordinateSegments() {
        val r = route("https://www.google.com/maps/dir/13.0827,80.2707/13.07,80.275/@13.07,80.27,15z/data=!4m2!4m1!3e0")
        assertEquals(listOf(LinkStop(null, 13.0827, 80.2707), LinkStop(null, 13.07, 80.275)), r.stops)
        assertEquals(TravelProfile.CAR, r.profile)
    }

    @Test
    fun directionsWithNamesTakeCoordinatesFromData() {
        val r = route(
            "https://www.google.com/maps/dir/Chennai+Central,+Chennai/Marina+Beach/@13.06,80.27,14z/" +
                "data=!3m1!4b1!4m14!4m13!1m5!1m1!1s0x3a5265ea:0x1!2m2!1d80.2754!2d13.0827" +
                "!1m5!1m1!1s0x3a5267:0x2!2m2!1d80.2825!2d13.05!3e2?entry=ttu"
        )
        assertEquals(2, r.stops.size)
        assertEquals(LinkStop("Chennai Central, Chennai", 13.0827, 80.2754), r.stops[0])
        assertEquals(LinkStop("Marina Beach", 13.05, 80.2825), r.stops[1])
        assertEquals(TravelProfile.FOOT, r.profile)
    }

    @Test
    fun realSharedDirectionsLink() {
        // Resolved from a maps.app.goo.gl link shared by Google Maps (walking directions).
        val r = route(
            "https://www.google.com/maps/dir/Puratchi+Thalaivar+Dr.+MGR+CTL,+Kannappar+Thidal,+Periamet," +
                "+Chennai,+Tamil+Nadu+600003,+India/Marina+Beach,+Triplicane,+Chennai,+Tamil+Nadu+600005,+India/" +
                "data=!4m14!4m13!1m5!1m4!1s0x3a5265ffa1216265:0x47ee704562150916!8m2!3d13.085161699999999" +
                "!4d80.275155!1m5!1m4!1s0x3a5269dcdbe54c39:0xa34656d98a6ba90b!8m2!3d13.047126299999999" +
                "!4d80.2824339!3e2?utm_source=mstt_0"
        )
        assertEquals(2, r.stops.size)
        assertEquals(13.085161699999999, r.stops[0].latitude!!, 1e-9)
        assertEquals(80.275155, r.stops[0].longitude!!, 1e-9)
        assertEquals(13.047126299999999, r.stops[1].latitude!!, 1e-9)
        assertEquals(80.2824339, r.stops[1].longitude!!, 1e-9)
        assertEquals(TravelProfile.FOOT, r.profile)
    }

    @Test
    fun directionsFromYourLocation() {
        val r = route("https://www.google.com/maps/dir//Marina+Beach/data=!4m6!4m5!1m0!1m2!1d80.2825!2d13.05!3e1")
        assertTrue(r.stops[0].isMyLocation)
        assertEquals(LinkStop("Marina Beach", 13.05, 80.2825), r.stops[1])
        assertEquals(TravelProfile.BIKE, r.profile)
    }

    @Test
    fun directionsApiFormatWithWaypoints() {
        val r = route(
            "https://www.google.com/maps/dir/?api=1&origin=13.08,80.27&destination=Marina%20Beach" +
                "&waypoints=13.07,80.28%7CLight+House&travelmode=walking"
        )
        assertEquals(
            listOf(
                LinkStop(null, 13.08, 80.27), LinkStop(null, 13.07, 80.28),
                LinkStop("Light House", null, null), LinkStop("Marina Beach", null, null),
            ),
            r.stops,
        )
        assertEquals(TravelProfile.FOOT, r.profile)
    }

    @Test
    fun legacySaddrDaddr() {
        val r = route("https://maps.google.com/maps?saddr=13.08,80.27&daddr=13.07,80.28+to:13.05,80.28&dirflg=w")
        assertEquals(3, r.stops.size)
        assertEquals(LinkStop(null, 13.05, 80.28), r.stops[2])
        assertEquals(TravelProfile.FOOT, r.profile)
    }

    @Test
    fun placePrefersExactDataCoordinates() {
        val p = point(
            "https://www.google.com/maps/place/Eiffel+Tower/@48.8583701,2.2919064,17z/" +
                "data=!3m1!4b1!4m6!3m5!1s0x47e66e2964e34e2d:0x8ddca9ee380ef7e0!8m2!3d48.8583701!4d2.2944813"
        )
        assertEquals(LinkStop("Eiffel Tower", 48.8583701, 2.2944813, "0x47e66e2964e34e2d:0x8ddca9ee380ef7e0"), p)
    }

    @Test
    fun searchAndQueryLinks() {
        assertEquals(LinkStop(null, 48.85, 2.29), point("https://maps.google.com/?q=48.85,2.29"))
        assertEquals(LinkStop(null, 48.85, 2.29), point("https://www.google.com/maps/search/?api=1&query=48.85%2C2.29"))
        assertEquals(LinkStop("Marina Beach", null, null), point("https://www.google.com/maps?q=Marina+Beach"))
        assertEquals(LinkStop(null, 13.05, 80.28), point("https://www.google.co.in/maps/@13.05,80.28,15z"))
    }

    @Test
    fun unwrapsConsentPage() {
        val wrapped = "https://consent.google.com/m?continue=https%3A%2F%2Fwww.google.com%2Fmaps%2Fdir%2F1%2C2%2F3%2C4%2F&gl=DE"
        assertEquals("https://www.google.com/maps/dir/1,2/3,4/", GoogleMapsLink.unwrapConsent(wrapped))
        assertEquals(2, route(wrapped).stops.size)
    }

    @Test
    fun rejectsOtherLinks() {
        assertFalse(GoogleMapsLink.isGoogleMapsUrl("https://www.google.com/search?q=maps"))
        assertFalse(GoogleMapsLink.isGoogleMapsUrl("https://evil.example/maps/dir/a/b"))
        assertNull(GoogleMapsLink.parse("https://www.google.com/maps/dir/OnlyOne"))
    }

    @Test
    fun realSharedSmallPlaceHasOnlyAPlaceId() {
        // Shared from Google Maps for a small restaurant: name and address, no coordinates.
        val link = GoogleMapsLink.parse(
            "https://www.google.com/maps/place/Murugan+Idli+Shop,+2+5,+Gopathy+Narayana+Rd,+T.+Nagar," +
                "+Chennai,+Tamil+Nadu+600017,+India/data=!4m2!3m1!1s0x3a526656f3050b69:0x944a9f94df8820ee" +
                "?utm_source=mstt_1&entry=gps"
        ) as MapsLink.Point
        assertEquals(null, link.stop.latitude)
        assertEquals("0x3a526656f3050b69:0x944a9f94df8820ee", link.stop.placeId)
        assertEquals(
            "Murugan Idli Shop, 2 5, Gopathy Narayana Rd, T. Nagar, Chennai, Tamil Nadu 600017, India",
            link.stop.name,
        )
    }

    @Test
    fun queryLinkWithFtidKeepsPlaceId() {
        val link = GoogleMapsLink.parse(
            "https://maps.google.com/?q=Murugan+Idli+Shop,+T.+Nagar&ftid=0x3a526656f3050b69:0x944a9f94df8820ee"
        ) as MapsLink.Point
        assertEquals("0x3a526656f3050b69:0x944a9f94df8820ee", link.stop.placeId)
        assertEquals("Murugan Idli Shop, T. Nagar", link.stop.name)
    }

    @Test
    fun directionsWithoutCoordinatesKeepEachStopsPlaceId() {
        val r = GoogleMapsLink.parse(
            "https://www.google.com/maps/dir/Shop+A,+Chennai/Shop+B,+Chennai/data=!4m8!4m7" +
                "!1m2!1m1!1s0x3a526656f3050b69:0x944a9f94df8820ee!1m2!1m1!1s0x3a5265ffa1216265:0x47ee704562150916"
        ) as MapsLink.Route
        assertEquals("0x3a526656f3050b69:0x944a9f94df8820ee", r.stops[0].placeId)
        assertEquals("0x3a5265ffa1216265:0x47ee704562150916", r.stops[1].placeId)
    }
}
