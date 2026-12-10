package com.fakegps.app.importing

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import javax.xml.parsers.SAXParserFactory

/** A route read from a GPX file. */
data class GpxRoute(val name: String?, val points: List<Pair<Double, Double>>)

/**
 * Reads GPX 1.0/1.1 files. Uses track points (`trkpt`) when present, otherwise route points
 * (`rtept`), otherwise waypoints (`wpt`). Streams the file, so large tracks are fine.
 */
object GpxParser {

    /** Points beyond this are thinned evenly; it keeps the map and the simulator responsive. */
    const val MAX_POINTS = 10_000

    class GpxException(message: String) : Exception(message)

    fun parse(input: InputStream): GpxRoute {
        val handler = Handler()
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        // GPX never needs external entities; refuse them so a crafted file cannot read files.
        for (feature in listOf(
            "http://xml.org/sax/features/external-general-entities",
            "http://xml.org/sax/features/external-parameter-entities",
        )) {
            try {
                factory.setFeature(feature, false)
            } catch (_: Exception) {
                // Not supported by this parser (Android's parser never resolves them anyway).
            }
        }
        try {
            factory.newSAXParser().xmlReader.apply {
                contentHandler = handler
                parse(InputSource(input))
            }
        } catch (e: org.xml.sax.SAXException) {
            throw GpxException("Not a valid GPX file (${e.message})")
        }

        val points = when {
            handler.track.size >= 2 -> handler.track
            handler.route.size >= 2 -> handler.route
            handler.waypoints.size >= 2 -> handler.waypoints
            else -> throw GpxException("The GPX file has fewer than two points")
        }
        return GpxRoute(handler.name?.trim()?.takeIf { it.isNotEmpty() }, thin(points))
    }

    private fun thin(points: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        if (points.size <= MAX_POINTS) return points
        val step = points.size.toDouble() / (MAX_POINTS - 1)
        return List(MAX_POINTS) { i ->
            if (i == MAX_POINTS - 1) points.last() else points[(i * step).toInt()]
        }
    }

    private class Handler : DefaultHandler() {
        val track = ArrayList<Pair<Double, Double>>()
        val route = ArrayList<Pair<Double, Double>>()
        val waypoints = ArrayList<Pair<Double, Double>>()
        var name: String? = null

        private val stack = ArrayDeque<String>()
        private var nameText: StringBuilder? = null

        override fun startElement(uri: String?, localName: String?, qName: String?, attrs: Attributes) {
            val tag = tagOf(localName, qName)
            when (tag) {
                "trkpt" -> point(attrs)?.let(track::add)
                "rtept" -> point(attrs)?.let(route::add)
                "wpt" -> point(attrs)?.let(waypoints::add)
                "name" -> if (name == null && stack.lastOrNull() in NAMED_PARENTS) {
                    nameText = StringBuilder()
                }
            }
            stack.addLast(tag)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            nameText?.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            stack.removeLastOrNull()
            if (tagOf(localName, qName) == "name") {
                nameText?.let { name = it.toString() }
                nameText = null
            }
        }

        private fun point(attrs: Attributes): Pair<Double, Double>? {
            val lat = attrs.getValue("lat")?.toDoubleOrNull() ?: return null
            val lon = attrs.getValue("lon")?.toDoubleOrNull() ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return lat to lon
        }

        private fun tagOf(localName: String?, qName: String?): String =
            (localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty()).substringAfter(':')

        companion object {
            val NAMED_PARENTS = setOf("metadata", "trk", "rte")
        }
    }
}
