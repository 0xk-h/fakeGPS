package com.fakegps.app.routing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

enum class TravelProfile(val label: String, val path: String) {
    CAR("Car", "routed-car"),
    BIKE("Bike", "routed-bike"),
    FOOT("Foot", "routed-foot"),
}

/**
 * Fetches road geometry between waypoints from the public OSRM servers run by FOSSGIS
 * (routing.openstreetmap.de). No API key is needed.
 */
object RoadRouter {
    private const val BASE_URL = "https://routing.openstreetmap.de"

    /** Returns the road path through [waypoints] as (lat, lon) pairs. */
    suspend fun route(
        waypoints: List<Pair<Double, Double>>,
        profile: TravelProfile,
    ): List<Pair<Double, Double>> = withContext(Dispatchers.IO) {
        require(waypoints.size >= 2) { "Need at least two waypoints" }
        val coords = waypoints.joinToString(";") { (lat, lon) ->
            String.format(Locale.US, "%.6f,%.6f", lon, lat)
        }
        val url = URL(
            "$BASE_URL/${profile.path}/route/v1/driving/$coords" +
                "?overview=full&geometries=polyline6&steps=false"
        )
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "FakeGPS-Android")
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }
                ?: throw IOException("Empty response ($code)")
            val json = JSONObject(body)
            if (json.optString("code") != "Ok") {
                throw IOException(json.optString("message", "No route found"))
            }
            val geometry = json.getJSONArray("routes").getJSONObject(0).getString("geometry")
            decodePolyline(geometry, 1e6)
        } finally {
            connection.disconnect()
        }
    }

    /** Decodes a Google encoded polyline with the given precision (1e5 or 1e6). */
    fun decodePolyline(encoded: String, precision: Double): List<Pair<Double, Double>> {
        val result = ArrayList<Pair<Double, Double>>()
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            for (axis in 0..1) {
                var shift = 0
                var value = 0L
                var b: Int
                do {
                    b = encoded[index++].code - 63
                    value = value or ((b and 0x1f).toLong() shl shift)
                    shift += 5
                } while (b >= 0x20)
                val delta = if (value and 1L != 0L) (value shr 1).inv() else value shr 1
                if (axis == 0) lat += delta else lon += delta
            }
            result += Pair(lat / precision, lon / precision)
        }
        return result
    }
}
