package com.fakegps.app.mock

/**
 * Moves a virtual traveller along a polyline at a given speed.
 *
 * With [roundTrip] the traveller turns around at each end instead of jumping back to the
 * start, so the position never teleports.
 */
class RouteSimulator(
    points: List<Pair<Double, Double>>,
    speedKmh: Double,
    private val roundTrip: Boolean,
) {
    private val lats: DoubleArray
    private val lons: DoubleArray
    /** cumulative[i] = metres from the start to point i. */
    private val cumulative: DoubleArray

    val totalMeters: Double

    var speedMps: Double = speedKmh / 3.6
        private set

    /** Distance from the start, 0..[totalMeters]. */
    var travelled: Double = 0.0
        private set

    private var forward = true

    var finished: Boolean = false
        private set

    init {
        // Consecutive duplicates would create zero-length segments with no bearing.
        val cleaned = points.filterIndexed { i, p -> i == 0 || p != points[i - 1] }
        require(cleaned.size >= 2) { "A route needs at least two distinct points" }
        lats = DoubleArray(cleaned.size) { cleaned[it].first }
        lons = DoubleArray(cleaned.size) { cleaned[it].second }
        cumulative = DoubleArray(cleaned.size)
        for (i in 1 until cleaned.size) {
            cumulative[i] = cumulative[i - 1] +
                GeoMath.distanceMeters(lats[i - 1], lons[i - 1], lats[i], lons[i])
        }
        totalMeters = cumulative.last()
        require(totalMeters > 0.0) { "A route needs a non-zero length" }
    }

    val progress: Float get() = (travelled / totalMeters).toFloat().coerceIn(0f, 1f)

    fun setSpeedKmh(kmh: Double) {
        speedMps = (kmh / 3.6).coerceAtLeast(0.0)
    }

    /** Moves [seconds] worth of travel and returns the new position. */
    fun advance(seconds: Double): MockPoint {
        if (!finished) {
            var remaining = speedMps * seconds
            while (remaining > 0 && !finished) {
                if (forward) {
                    val room = totalMeters - travelled
                    if (remaining < room) {
                        travelled += remaining
                        remaining = 0.0
                    } else {
                        travelled = totalMeters
                        remaining -= room
                        if (roundTrip) forward = false else finished = true
                    }
                } else {
                    if (remaining < travelled) {
                        travelled -= remaining
                        remaining = 0.0
                    } else {
                        remaining -= travelled
                        travelled = 0.0
                        forward = true
                    }
                }
            }
        }
        return current(moving = !finished)
    }

    /** The position at the current distance, with bearing along the direction of travel. */
    fun current(moving: Boolean = true): MockPoint {
        val seg = segmentAt(travelled)
        val segLen = cumulative[seg + 1] - cumulative[seg]
        val fraction = if (segLen > 0) (travelled - cumulative[seg]) / segLen else 0.0
        val (lat, lon) = GeoMath.interpolate(
            lats[seg], lons[seg], lats[seg + 1], lons[seg + 1], fraction.coerceIn(0.0, 1.0)
        )
        var bearing = GeoMath.bearingDegrees(lats[seg], lons[seg], lats[seg + 1], lons[seg + 1])
        if (!forward) bearing = (bearing + 180f) % 360f
        return MockPoint(
            latitude = lat,
            longitude = lon,
            speedMps = if (moving) speedMps.toFloat() else 0f,
            bearing = bearing,
        )
    }

    /** Index of the segment containing distance [d] (binary search over [cumulative]). */
    private fun segmentAt(d: Double): Int {
        var lo = 0
        var hi = cumulative.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (cumulative[mid] <= d) lo = mid else hi = mid - 1
        }
        return lo
    }
}
