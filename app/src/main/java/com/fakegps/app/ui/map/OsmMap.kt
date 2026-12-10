package com.fakegps.app.ui.map

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

/**
 * A one-shot request to move the map; a new [id] triggers the animation. With [fit] the map
 * zooms so all those points are visible instead of using [zoom].
 */
data class CameraRequest(
    val point: GeoPoint,
    val zoom: Double,
    val fit: List<GeoPoint>? = null,
    val id: Long = System.nanoTime(),
)

/**
 * OpenStreetMap view for Compose.
 *
 * @param selected the pin for single-point mode
 * @param waypoints the user's route stops
 * @param path the full line to draw (road geometry or straight segments)
 * @param live where the fake location currently is
 */
@Composable
fun OsmMap(
    modifier: Modifier = Modifier,
    selected: GeoPoint? = null,
    waypoints: List<GeoPoint> = emptyList(),
    path: List<GeoPoint> = emptyList(),
    live: GeoPoint? = null,
    camera: CameraRequest? = null,
    /** Pixels to move the map's centre down (negative: up), e.g. to keep it clear of panels. */
    centerOffsetY: Int = 0,
    /** Height of the part of the map not covered by panels; used to fit routes. 0 = whole view. */
    visibleHeight: Int = 0,
    onTap: (GeoPoint) -> Unit = {},
) {
    val context = LocalContext.current
    val tap = rememberUpdatedState(onTap)
    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 3.0
            controller.setZoom(4.0)
            controller.setCenter(GeoPoint(20.0, 0.0))
        }
    }
    val overlays = remember { MapOverlays(mapView, tap) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    val offsetY = rememberUpdatedState(centerOffsetY)
    val visible = rememberUpdatedState(visibleHeight)
    LaunchedEffect(camera?.id) {
        camera?.let {
            // The same change often resizes the panels (e.g. switching to route mode); let
            // that layout settle so the visible area below is current.
            withFrameNanos { }
            withFrameNanos { }
            // Applied only when moving on purpose, so panel size changes never shift the map.
            mapView.setMapCenterOffset(0, offsetY.value)
            val fit = it.fit
            if (fit != null && fit.size >= 2 && mapView.width > 0) {
                // Fit into the visible gap between the panels, not the whole view.
                val box = BoundingBox.fromGeoPointsSafe(fit)
                val margin = (32 * mapView.resources.displayMetrics.density).toInt()
                val height = (visible.value.takeIf { v -> v > 0 } ?: mapView.height) - 2 * margin
                val width = mapView.width - 2 * margin
                val zoom = MapView.getTileSystem()
                    .getBoundingBoxZoom(box, width.coerceAtLeast(1), height.coerceAtLeast(1))
                    .coerceIn(3.0, 18.0)
                mapView.controller.animateTo(box.centerWithDateLine, zoom, 800L)
            } else {
                mapView.controller.animateTo(it.point, it.zoom, 800L)
            }
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier,
        update = { overlays.render(selected, waypoints, path, live) },
    )
}

private class MapOverlays(private val map: MapView, onTap: State<(GeoPoint) -> Unit>) {

    private val events = MapEventsOverlay(object : MapEventsReceiver {
        override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
            onTap.value(p)
            return true
        }

        override fun longPressHelper(p: GeoPoint): Boolean = false
    })

    private val pin = Marker(map).apply {
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        setOnMarkerClickListener { _, _ -> true }
    }

    private val liveMarker = Marker(map).apply {
        icon = dot(Color.rgb(30, 136, 229), 22)
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        setOnMarkerClickListener { _, _ -> true }
    }

    private val line = Polyline(map).apply {
        outlinePaint.color = Color.rgb(30, 136, 229)
        outlinePaint.strokeWidth = 10f
        infoWindow = null
        setOnClickListener { _, _, _ -> false }
    }

    private val stopMarkers = mutableListOf<Marker>()

    init {
        map.overlays.add(events)
    }

    fun render(selected: GeoPoint?, waypoints: List<GeoPoint>, path: List<GeoPoint>, live: GeoPoint?) {
        map.overlays.removeAll { it !== events }

        if (path.size >= 2) {
            line.setPoints(path)
            map.overlays.add(line)
        }

        while (stopMarkers.size < waypoints.size) {
            stopMarkers += Marker(map).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { _, _ -> true }
            }
        }
        waypoints.forEachIndexed { i, p ->
            val marker = stopMarkers[i]
            marker.position = p
            marker.icon = when (i) {
                0 -> dot(Color.rgb(67, 160, 71), 18)
                waypoints.lastIndex -> dot(Color.rgb(229, 57, 53), 18)
                else -> dot(Color.DKGRAY, 14)
            }
            map.overlays.add(marker)
        }

        selected?.let {
            pin.position = it
            map.overlays.add(pin)
        }
        live?.let {
            liveMarker.position = it
            map.overlays.add(liveMarker)
        }
        map.invalidate()
    }

    private fun dot(color: Int, dp: Int): GradientDrawable {
        val px = (dp * map.resources.displayMetrics.density).toInt()
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke((px / 6).coerceAtLeast(2), Color.WHITE)
            setSize(px, px)
        }
    }
}
