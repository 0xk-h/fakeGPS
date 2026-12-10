package com.fakegps.app.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Place(val name: String, val latitude: Double, val longitude: Double)

/** Finds places by name with OpenStreetMap Nominatim, or parses typed coordinates. */
object PlaceSearch {
    private val COORDINATES = Regex("""^\s*(-?\d{1,2}(?:\.\d+)?)\s*[,\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")

    /** Parses "lat, lon" (or "lat lon"); null if the text is not valid coordinates. */
    fun parseCoordinates(text: String): Place? {
        val match = COORDINATES.matchEntire(text) ?: return null
        val lat = match.groupValues[1].toDouble()
        val lon = match.groupValues[2].toDouble()
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Place("%.6f, %.6f".format(lat, lon), lat, lon)
    }

    suspend fun search(query: String): List<Place> {
        parseCoordinates(query)?.let { return listOf(it) }
        if (query.isBlank()) return emptyList()
        return withContext(Dispatchers.IO) {
            val url = URL(
                "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6&q=" +
                    URLEncoder.encode(query.trim(), "UTF-8")
            )
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", "FakeGPS-Android")
                if (connection.responseCode !in 200..299) {
                    throw IOException("Search failed (${connection.responseCode})")
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val array = JSONArray(body)
                List(array.length()) { i ->
                    val o = array.getJSONObject(i)
                    Place(o.optString("display_name"), o.getString("lat").toDouble(), o.getString("lon").toDouble())
                }
            } finally {
                connection.disconnect()
            }
        }
    }
}
