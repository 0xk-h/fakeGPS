package com.fakegps.app.search

import com.fakegps.app.mock.GeoMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** [approximate]: found from a shortened query, so it may be nearby rather than the exact place. */
data class Place(val name: String, val latitude: Double, val longitude: Double, val approximate: Boolean = false)

/**
 * Finds places by name with two free OpenStreetMap services, or parses typed coordinates:
 * Nominatim and Photon (better with typos, partial names and nearby places) are both asked
 * and their answers merged; if neither finds anything, shorter forms of
 * the text, since full Google-style addresses ("Shop, 77, Road, Area, City, State 600017,
 * Country") rarely match. No API keys. Nominatim allows one request a second; requests are
 * spaced to respect that.
 */
object PlaceSearch {
    private val COORDINATES = Regex("""^\s*(-?\d{1,2}(?:\.\d+)?)\s*[,\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")
    private const val MAX_RESULTS = 6
    private const val NEARBY_METERS = 50_000.0
    private const val NOMINATIM_GAP_MS = 1_100L
    private val nominatimLock = Mutex()
    private var lastNominatimAt = 0L

    /** Parses "lat, lon" (or "lat lon"); null if the text is not valid coordinates. */
    fun parseCoordinates(text: String): Place? {
        val match = COORDINATES.matchEntire(text) ?: return null
        val lat = match.groupValues[1].toDouble()
        val lon = match.groupValues[2].toDouble()
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Place("%.6f, %.6f".format(lat, lon), lat, lon)
    }

    /**
     * Searches for [query]. [near] (lat, lon) ranks nearby matches first, e.g. the map's area.
     * Throws IOException only if every service failed to answer.
     */
    suspend fun search(query: String, near: Pair<Double, Double>? = null): List<Place> {
        parseCoordinates(query)?.let { return listOf(it) }
        if (query.isBlank()) return emptyList()
        var answered = false
        var lastError: Exception? = null
        suspend fun attempt(text: String, approximate: Boolean): List<Place> {
            val found = mutableListOf<Place>()
            for (service in listOf(::nominatim, ::photon)) {
                try {
                    found += service(text, near)
                    answered = true
                } catch (e: IOException) {
                    lastError = e
                } catch (e: org.json.JSONException) {
                    lastError = IOException("unexpected reply", e)
                }
            }
            return rank(dedupe(found), near).take(MAX_RESULTS).map { if (approximate) it.copy(approximate = true) else it }
        }

        attempt(query.trim(), approximate = false).takeIf { it.isNotEmpty() }?.let { return it }
        for (variant in queryVariants(query)) {
            attempt(variant, approximate = true).takeIf { it.isNotEmpty() }?.let { return it }
        }
        if (!answered) throw lastError ?: IOException("Search failed")
        return emptyList()
    }

    /**
     * Shorter forms of an address-like query, most precise first: name + area, name + city,
     * street + area + city, area + city. Drops house numbers, postcodes and the country.
     */
    fun queryVariants(query: String): List<String> {
        var parts = query.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return emptyList()
        val name = parts.first()
        if (parts.size >= 4) parts = parts.dropLast(1) // country
        val places = parts.drop(1).filter { part -> part.none { it.isDigit() } }
        if (places.isEmpty()) return emptyList()
        val variants = mutableListOf<String>()
        if (places.size >= 2) variants += "$name, ${places[places.size - 2]}"
        variants += "$name, ${places.last()}"
        if (places.size >= 2) {
            variants += places.joinToString(", ")
            variants += places.takeLast(2).joinToString(", ")
        }
        val original = query.trim().lowercase()
        return variants.distinct().filter { it.lowercase() != original }.take(4)
    }

    /**
     * Places within [NEARBY_METERS] of [near] first; otherwise the services' own best-match
     * order is kept (a strict distance sort would put a weaker nearby match above the place
     * that was asked for).
     */
    internal fun rank(places: List<Place>, near: Pair<Double, Double>?): List<Place> =
        if (near == null) places
        else places.sortedBy { if (GeoMath.distanceMeters(it.latitude, it.longitude, near.first, near.second) <= NEARBY_METERS) 0 else 1 }

    /** The two services often return the same place; keep the first of any within 50 m. */
    private fun dedupe(places: List<Place>): List<Place> {
        val kept = mutableListOf<Place>()
        for (p in places) {
            if (kept.none { GeoMath.distanceMeters(it.latitude, it.longitude, p.latitude, p.longitude) < 50 }) kept += p
        }
        return kept
    }

    private suspend fun nominatim(text: String, near: Pair<Double, Double>?): List<Place> {
        val body = nominatimLock.withLock {
            val wait = lastNominatimAt + NOMINATIM_GAP_MS - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            try {
                get("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=$MAX_RESULTS&q=" + encode(text))
            } finally {
                lastNominatimAt = System.currentTimeMillis()
            }
        }
        val array = JSONArray(body)
        return List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Place(o.optString("display_name"), o.getString("lat").toDouble(), o.getString("lon").toDouble())
        }
    }

    private suspend fun photon(text: String, near: Pair<Double, Double>?): List<Place> {
        val bias = near?.let { "&lat=${it.first}&lon=${it.second}" }.orEmpty()
        val body = get("https://photon.komoot.io/api/?limit=$MAX_RESULTS&q=" + encode(text) + bias)
        return parsePhoton(body)
    }

    /** Photon answers GeoJSON: coordinates are [lon, lat]; the label is built from its parts. */
    fun parsePhoton(body: String): List<Place> {
        val features = JSONObject(body).optJSONArray("features") ?: return emptyList()
        return List(features.length()) { i ->
            val f = features.getJSONObject(i)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val p = f.optJSONObject("properties") ?: JSONObject()
            val street = listOfNotNull(p.optString("housenumber").ifBlank { null }, p.optString("street").ifBlank { null })
                .joinToString(" ")
            val label = listOf(p.optString("name"), street, p.optString("district"), p.optString("city"),
                p.optString("state"), p.optString("country"))
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            Place(label.ifBlank { "%.6f, %.6f".format(c.getDouble(1), c.getDouble(0)) }, c.getDouble(1), c.getDouble(0))
        }
    }

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "FakeGPS-Android")
            if (connection.responseCode !in 200..299) {
                throw IOException("Search failed (${connection.responseCode})")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
