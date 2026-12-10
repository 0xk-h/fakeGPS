package com.fakegps.app.ui.main

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.fakegps.app.mock.GeoMath
import com.fakegps.app.mock.MockMode
import com.fakegps.app.ui.map.CameraRequest
import org.osmdroid.util.GeoPoint

class MainViewModel : ViewModel() {
    var mode by mutableStateOf(MockMode.POINT)
        private set
    var selected by mutableStateOf<GeoPoint?>(null)
        private set
    var camera by mutableStateOf<CameraRequest?>(null)
        private set

    /** Stops the user placed, in travel order. */
    val waypoints = mutableStateListOf<GeoPoint>()

    /** The line that will be travelled: straight segments between the stops. */
    var path by mutableStateOf<List<GeoPoint>>(emptyList())
        private set

    val pathMeters by derivedStateOf { lengthOf(path) }

    /** Travel speed for routes, in km/h. */
    var speedKmh by mutableFloatStateOf(40f)
    var roundTrip by mutableStateOf(false)

    private var centeredOnUser = false

    fun changeMode(newMode: MockMode) {
        mode = newMode
    }

    fun onMapTap(point: GeoPoint) {
        when (mode) {
            MockMode.POINT -> selected = point
            MockMode.ROUTE -> {
                waypoints += point
                rebuildPath()
            }
        }
    }

    fun undoWaypoint() {
        if (waypoints.isNotEmpty()) {
            waypoints.removeAt(waypoints.lastIndex)
            rebuildPath()
        }
    }

    fun clearRoute() {
        waypoints.clear()
        rebuildPath()
    }

    private fun rebuildPath() {
        path = waypoints.toList()
    }

    fun moveCamera(point: GeoPoint, zoom: Double = 15.0) {
        camera = CameraRequest(point, zoom)
    }

    /** Centers on the user's real position once, the first time it is known. */
    fun centerOnUserOnce(point: GeoPoint) {
        if (centeredOnUser) return
        centeredOnUser = true
        moveCamera(point)
    }

    private fun lengthOf(points: List<GeoPoint>): Double =
        points.zipWithNext { a, b ->
            GeoMath.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
        }.sum()
}
