package com.fakegps.app.importing

import com.fakegps.app.routing.TravelProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * One stop from a link. A blank stop (no name, no coordinates) is Google's "Your location".
 * [placeId] is Google's place ID (see [GooglePlaceId]); small places' links often have only
 * that and a name, no coordinates.
 */
data class LinkStop(
    val name: String?,
    val latitude: Double?,
    val longitude: Double?,
    val placeId: String? = null,
) {
    val hasCoordinates: Boolean get() = latitude != null && longitude != null
    val isMyLocation: Boolean get() = !hasCoordinates && name.isNullOrBlank()
}

sealed interface MapsLink {
    /** Directions: stops in travel order and, if the link says, how to travel. */
    data class Route(val stops: List<LinkStop>, val profile: TravelProfile?) : MapsLink

    /** A single place or position. */
    data class Point(val stop: LinkStop) : MapsLink
}

/**
 * Reads Google Maps share links without any Google API: short links are followed to the full
 * URL, then the stops, coordinates and travel mode are read from the URL itself. The road
 * line is not part of a link, so routes are re-created with the app's own router.
 */
object GoogleMapsLink {

    private val URL_IN_TEXT = Regex("""https?://\S+""")
    private val URL_PARTS = Regex("""^https?://([^/?#]+)([^?#]*)(?:\?([^#]*))?""", RegexOption.IGNORE_CASE)
    private val COORDS = Regex("""^\s*(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")
    private val AT_COORDS = Regex("""@(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)""")
    /** Per-stop coordinates in directions data: newer links use !3d lat !4d lon, older !1d lon !2d lat. */
    private val DATA_STOP = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)|!1d(-?\d+(?:\.\d+)?)!2d(-?\d+(?:\.\d+)?)""")
    private val DATA_PLACE = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
    private val DATA_MODE = Regex("""!3e(\d)""")

    /** Finds the first Google Maps URL in shared text such as "Place name\nhttps://maps.app.goo.gl/…". */
    fun extractUrl(text: String): String? =
        URL_IN_TEXT.findAll(text)
            .map { it.value.trimEnd('.', ',', ')', ']', '"', '\'') }
            .firstOrNull(::isGoogleMapsUrl)

    fun isGoogleMapsUrl(url: String): Boolean {
        val (host, path) = parts(url) ?: return false
        return host == "maps.app.goo.gl" ||
            (host == "goo.gl" && path.startsWith("/maps")) ||
            (isGoogleHost(host) && (path.startsWith("/maps") || host.startsWith("maps.")))
    }

    fun isShortLink(url: String): Boolean {
        val (host, path) = parts(url) ?: return false
        return host == "maps.app.goo.gl" || (host == "goo.gl" && path.startsWith("/maps"))
    }

    /** Follows a short link's redirects (without loading any Google page) to the full URL. */
    suspend fun resolve(url: String): String = withContext(Dispatchers.IO) {
        var current = url
        repeat(10) {
            if (!isShortLink(current)) return@withContext unwrapConsent(current)
            val location = try {
                redirectOf(current)
            } catch (_: java.net.SocketTimeoutException) {
                redirectOf(current) // one retry: a slow mobile connection often answers the second time
            }
            current = unwrapConsent(URL(URL(current), location).toString())
        }
        current
    }

    private fun redirectOf(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "FakeGPS-Android")
            return connection.takeIf { it.responseCode in 300..399 }
                ?.getHeaderField("Location")
                ?: throw java.io.IOException("The short link did not lead to a Google Maps page")
        } finally {
            connection.disconnect()
        }
    }

    /** In some regions links pass through consent.google.com?continue=<real link>. */
    fun unwrapConsent(url: String): String {
        val (host, _, query) = parts(url) ?: return url
        if (!host.startsWith("consent.")) return url
        return params(query)["continue"] ?: url
    }

    /** Reads a full Google Maps URL. Returns null if it is not a place or directions link. */
    fun parse(url: String): MapsLink? {
        val (host, rawPath, query) = parts(unwrapConsent(url)) ?: return null
        if (!isGoogleHost(host) && host != "maps.app.goo.gl") return null
        val q = params(query)
        val path = rawPath.removePrefix("/maps")
        val segments = path.split('/').filter { it.isNotEmpty() }
        val data = segments.firstOrNull { it.startsWith("data=") }.orEmpty()

        // Directions.
        if (segments.firstOrNull() == "dir" || q.containsKey("daddr")) {
            // Keep empty segments here: "/dir//B" means from "Your location" to B.
            val dirSegments = path.split('/').dropWhile { it != "dir" }.drop(1)
            return parseDirections(dirSegments, data, q)
        }

        // A place page: precise coordinates are in data (!3d lat !4d lon), else in "@lat,lon".
        if (segments.firstOrNull() == "place") {
            val name = segments.getOrNull(1)?.let(::decode)
            val coords = DATA_PLACE.find(data)?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }
                ?: AT_COORDS.find(rawPath)?.let { it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }
                ?: name?.let(::coordsOf)
            return MapsLink.Point(LinkStop(name, coords?.first, coords?.second, GooglePlaceId.find(data)))
        }

        // Search links and ?q= / ?ll= links.
        val text = q["query"] ?: q["q"] ?: q["ll"] ?: q["center"]
            ?: segments.takeIf { it.firstOrNull() == "search" }?.getOrNull(1)?.let(::decode)
        if (!text.isNullOrBlank()) {
            val coords = coordsOf(text.removePrefix("loc:"))
            val placeId = q["ftid"]?.let(GooglePlaceId::find)
            return MapsLink.Point(LinkStop(if (coords == null) text else null, coords?.first, coords?.second, placeId))
        }

        // Just a map view: use its centre.
        return AT_COORDS.find(rawPath)?.let {
            MapsLink.Point(LinkStop(null, it.groupValues[1].toDouble(), it.groupValues[2].toDouble()))
        }
    }

    private fun parseDirections(segments: List<String>, data: String, q: Map<String, String>): MapsLink.Route? {
        val stops = mutableListOf<LinkStop>()
        if (q["api"] == "1" && (q.containsKey("origin") || q.containsKey("destination"))) {
            // Documented format: ?api=1&origin=..&destination=..&waypoints=a|b&travelmode=..
            stops += stopOf(q["origin"].orEmpty())
            q["waypoints"]?.split('|')?.filter { it.isNotBlank() }?.forEach { stops += stopOf(it) }
            stops += stopOf(q["destination"].orEmpty())
        } else if (q.containsKey("daddr")) {
            // Legacy format: ?saddr=A&daddr=B+to:C
            stops += stopOf(q["saddr"].orEmpty())
            q["daddr"]!!.split(" to:").forEach { stops += stopOf(it) }
        } else {
            // Path format: /maps/dir/A/B/C/@lat,lon,zoom/data=...
            for (segment in segments) {
                if (segment.startsWith("@") || segment.startsWith("data=") || segment.startsWith("am=")) break
                stops += stopOf(decode(segment))
            }
            // Coordinates of named stops are listed in data, in order.
            val dataCoords = DATA_STOP.findAll(data).map { m ->
                val g = m.groupValues
                if (g[1].isNotEmpty()) g[1].toDouble() to g[2].toDouble() else g[4].toDouble() to g[3].toDouble()
            }.toList()
            val named = stops.withIndex().filter { (_, s) -> !s.hasCoordinates && !s.name.isNullOrBlank() }
            if (dataCoords.size == named.size) {
                named.zip(dataCoords).forEach { (indexed, coords) ->
                    stops[indexed.index] = indexed.value.copy(latitude = coords.first, longitude = coords.second)
                }
            } else {
                // No usable coordinates: keep each named stop's place ID (!1s<id>), in order.
                val ids = GooglePlaceId.findAll(data)
                if (ids.size == named.size) {
                    named.zip(ids).forEach { (indexed, id) -> stops[indexed.index] = indexed.value.copy(placeId = id) }
                }
            }
        }
        // Google adds an empty segment for "Your location" only as the start; trailing blanks
        // (from "/dir//") carry no stop.
        while (stops.size > 2 && stops.last().isMyLocation) stops.removeAt(stops.lastIndex)
        if (stops.size < 2) return null
        return MapsLink.Route(stops, profileOf(data, q))
    }

    private fun profileOf(data: String, q: Map<String, String>): TravelProfile? {
        val mode = DATA_MODE.find(data)?.groupValues?.get(1)?.toInt()
        return when {
            mode == 1 || q["travelmode"] == "bicycling" || q["dirflg"] == "b" -> TravelProfile.BIKE
            mode == 2 || q["travelmode"] == "walking" || q["dirflg"] == "w" -> TravelProfile.FOOT
            mode == 0 || q["travelmode"] == "driving" || q["dirflg"] == "d" -> TravelProfile.CAR
            else -> null
        }
    }

    private fun stopOf(text: String): LinkStop {
        val t = text.trim()
        val coords = coordsOf(t)
        return when {
            coords != null -> LinkStop(null, coords.first, coords.second)
            t.isEmpty() || t.equals("My Location", ignoreCase = true) ||
                t.equals("Your location", ignoreCase = true) -> LinkStop(null, null, null)
            else -> LinkStop(t, null, null)
        }
    }

    private fun coordsOf(text: String): Pair<Double, Double>? {
        val m = COORDS.matchEntire(text) ?: return null
        val lat = m.groupValues[1].toDouble()
        val lon = m.groupValues[2].toDouble()
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
    }

    private fun isGoogleHost(host: String): Boolean =
        Regex("""^(www\.|maps\.)?google\.[a-z.]{2,6}$""").matches(host)

    private fun parts(url: String): Triple<String, String, String>? {
        val m = URL_PARTS.find(url.trim()) ?: return null
        return Triple(m.groupValues[1].lowercase(), m.groupValues[2], m.groupValues[3])
    }

    private fun params(query: String): Map<String, String> =
        query.split('&').filter { it.isNotEmpty() }.associate {
            val key = decode(it.substringBefore('='))
            val value = if ('=' in it) decode(it.substringAfter('=')) else ""
            key to value
        }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (_: IllegalArgumentException) {
        s
    }
}
