package com.fakegps.app.importing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Google Maps place IDs as they appear in share links, e.g. `0x3a526656f3050b69:0x944a9f94df8820ee`
 * (in `ftid=` or `data=…!1s<id>`). Small places' links often carry no coordinates, only this ID.
 */
object GooglePlaceId {
    private val ID = Regex("""0x[0-9a-fA-F]{1,16}:0x[0-9a-fA-F]{1,16}""")
    private val PREVIEW = Regex("""href="(/maps/preview/place\?[^"]+)"""")
    private val PREVIEW_COORDS = Regex("""\[null,null,(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)]""")

    fun find(text: String): String? = ID.find(text)?.value?.lowercase()

    fun findAll(text: String): List<String> = ID.findAll(text).map { it.value.lowercase() }.toList()

    /**
     * Offline position: the first half of a place ID is the S2 cell Google filed the place
     * under. Within a few dozen metres for shops and buildings; large areas (a beach, a park)
     * can be kilometres off. Null if the ID is not a valid cell.
     */
    fun approximatePosition(id: String): Pair<Double, Double>? {
        val hex = id.substringBefore(':').removePrefix("0x")
        val cell = hex.toULongOrNull(16)?.toLong() ?: return null
        return s2CellCenter(cell)
    }

    /**
     * Exact position from the data of Google's own page for the place. No API or key, but this
     * is not an official interface: it answers only sometimes and may change, so callers must
     * treat null as normal and fall back.
     */
    suspend fun exactPosition(name: String?, id: String): Pair<Double, Double>? =
        withContext(Dispatchers.IO) {
            try {
                val page = get(
                    "https://www.google.com/maps?q=" +
                        URLEncoder.encode(name?.takeIf { it.isNotBlank() } ?: id, "UTF-8") +
                        "&ftid=" + id
                )
                val preview = PREVIEW.find(page)?.groupValues?.get(1)?.replace("&amp;", "&")
                    ?: return@withContext null
                val m = PREVIEW_COORDS.find(get("https://www.google.com$preview")) ?: return@withContext null
                val lat = m.groupValues[1].toDouble()
                val lon = m.groupValues[2].toDouble()
                if (lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
            } catch (_: Exception) {
                null
            }
        }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("User-Agent", "FakeGPS-Android")
            if (connection.responseCode !in 200..299) throw java.io.IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    // --- S2 cell id -> centre (port of the reference S2 geometry, Hilbert curve order) ---

    private val POS_TO_IJ = arrayOf(intArrayOf(0, 1, 3, 2), intArrayOf(0, 2, 3, 1), intArrayOf(3, 2, 0, 1), intArrayOf(3, 1, 0, 2))
    private val POS_TO_ORIENTATION = intArrayOf(1, 0, 0, 3)

    internal fun s2CellCenter(cell: Long): Pair<Double, Double>? {
        if (cell == 0L) return null
        val face = (cell ushr 61).toInt()
        val trailing = java.lang.Long.numberOfTrailingZeros(cell)
        if (face > 5 || trailing % 2 != 0 || trailing > 60) return null
        val level = 30 - trailing / 2
        var i = 0L
        var j = 0L
        var orientation = face and 1
        for (k in 0 until level) {
            val pos = ((cell ushr (59 - 2 * k)) and 3).toInt()
            val ij = POS_TO_IJ[orientation][pos]
            i = i * 2 + (ij shr 1)
            j = j * 2 + (ij and 1)
            orientation = orientation xor POS_TO_ORIENTATION[pos]
        }
        val size = (1L shl level).toDouble()
        val u = stToUv((i + 0.5) / size)
        val v = stToUv((j + 0.5) / size)
        val (x, y, z) = when (face) {
            0 -> Triple(1.0, u, v)
            1 -> Triple(-u, 1.0, v)
            2 -> Triple(-u, -v, 1.0)
            3 -> Triple(-1.0, -v, -u)
            4 -> Triple(v, -1.0, -u)
            else -> Triple(v, u, -1.0)
        }
        val lat = Math.toDegrees(kotlin.math.atan2(z, kotlin.math.hypot(x, y)))
        val lon = Math.toDegrees(kotlin.math.atan2(y, x))
        return lat to lon
    }

    private fun stToUv(s: Double): Double =
        if (s >= 0.5) (4 * s * s - 1) / 3 else (1 - 4 * (1 - s) * (1 - s)) / 3
}
