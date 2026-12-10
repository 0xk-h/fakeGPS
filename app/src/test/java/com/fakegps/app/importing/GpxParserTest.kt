package com.fakegps.app.importing

import org.junit.Assert.assertEquals
import org.junit.Test

class GpxParserTest {

    private fun parse(xml: String) = GpxParser.parse(xml.byteInputStream())

    @Test
    fun readsTrackPointsAndName() {
        val gpx = parse(
            """<?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="test" xmlns="http://www.topografix.com/GPX/1/1">
              <metadata><name>Morning ride</name></metadata>
              <wpt lat="1.0" lon="1.0"><name>Ignored waypoint</name></wpt>
              <trk><name>Track name</name><trkseg>
                <trkpt lat="13.0827" lon="80.2707"><ele>6</ele></trkpt>
                <trkpt lat="13.0800" lon="80.2750"/>
                <trkpt lat="13.0700" lon="80.2750"/>
              </trkseg></trk>
            </gpx>"""
        )
        assertEquals("Morning ride", gpx.name)
        assertEquals(listOf(13.0827 to 80.2707, 13.08 to 80.275, 13.07 to 80.275), gpx.points)
    }

    @Test
    fun fallsBackToRoutePointsThenWaypoints() {
        val route = parse(
            """<gpx><rte><name>R</name><rtept lat="1" lon="2"/><rtept lat="3" lon="4"/></rte></gpx>"""
        )
        assertEquals(listOf(1.0 to 2.0, 3.0 to 4.0), route.points)
        assertEquals("R", route.name)

        val wpts = parse("""<gpx><wpt lat="5" lon="6"/><wpt lat="7" lon="8"/></gpx>""")
        assertEquals(listOf(5.0 to 6.0, 7.0 to 8.0), wpts.points)
    }

    @Test
    fun skipsInvalidPoints() {
        val gpx = parse(
            """<gpx><trk><trkseg>
              <trkpt lat="1" lon="1"/><trkpt lat="x" lon="1"/><trkpt lat="95" lon="1"/><trkpt lat="2" lon="2"/>
            </trkseg></trk></gpx>"""
        )
        assertEquals(listOf(1.0 to 1.0, 2.0 to 2.0), gpx.points)
    }

    @Test
    fun thinsVeryLongTracksButKeepsBothEnds() {
        val n = GpxParser.MAX_POINTS * 3
        val body = (0 until n).joinToString("") { """<trkpt lat="${it * 1e-5}" lon="0"/>""" }
        val gpx = parse("<gpx><trk><trkseg>$body</trkseg></trk></gpx>")
        assertEquals(GpxParser.MAX_POINTS, gpx.points.size)
        assertEquals(0.0, gpx.points.first().first, 0.0)
        assertEquals((n - 1) * 1e-5, gpx.points.last().first, 1e-12)
    }

    @Test(expected = GpxParser.GpxException::class)
    fun rejectsSinglePoint() {
        parse("""<gpx><trk><trkseg><trkpt lat="1" lon="1"/></trkseg></trk></gpx>""")
    }

    @Test(expected = GpxParser.GpxException::class)
    fun rejectsNonXml() {
        parse("this is not xml")
    }
}
