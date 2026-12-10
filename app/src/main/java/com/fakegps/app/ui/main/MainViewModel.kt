package com.fakegps.app.ui.main

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.fakegps.app.ui.map.CameraRequest
import org.osmdroid.util.GeoPoint

class MainViewModel : ViewModel() {
    var selected by mutableStateOf<GeoPoint?>(null)
        private set
    var camera by mutableStateOf<CameraRequest?>(null)
        private set
    private var centeredOnUser = false

    fun onMapTap(point: GeoPoint) {
        selected = point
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
}
