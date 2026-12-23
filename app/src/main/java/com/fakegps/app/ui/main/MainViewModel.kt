package com.fakegps.app.ui.main

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fakegps.app.mock.GeoMath
import com.fakegps.app.mock.MockMode
import com.fakegps.app.mock.MockState
import com.fakegps.app.routing.RoadRouter
import com.fakegps.app.routing.TravelProfile
import com.fakegps.app.search.Place
import com.fakegps.app.search.PlaceSearch
import com.fakegps.app.importing.GoogleMapsLink
import com.fakegps.app.importing.GooglePlaceId
import com.fakegps.app.importing.GpxParser
import com.fakegps.app.importing.LinkStop
import com.fakegps.app.importing.MapsLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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

    /** The line that will be travelled: road geometry, or straight segments between stops. */
    var path by mutableStateOf<List<GeoPoint>>(emptyList())
        private set

    val pathMeters by derivedStateOf { lengthOf(path) }

    /** Travel speed for routes, in km/h. */
    var speedKmh by mutableFloatStateOf(40f)
    var roundTrip by mutableStateOf(false)

    var followRoads by mutableStateOf(true)
        private set
    var profile by mutableStateOf(TravelProfile.CAR)
        private set
    var routing by mutableStateOf(false)
        private set
    var routingError by mutableStateOf<String?>(null)
        private set
    private var routingJob: Job? = null
    private var routingRequest = 0

    /**
     * Name of a route imported as a fixed line (GPX). While set, [path] is that line exactly
     * and is not re-routed; editing stops is disabled until the import is cleared.
     */
    var importedName by mutableStateOf<String?>(null)
        private set
    var importing by mutableStateOf(false)
        private set
    var importMessage by mutableStateOf<String?>(null)
        private set

    private var centeredOnUser = false

    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<Place>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set
    private var searchJob: Job? = null

    /** The phone's last real position, used for "Your location" stops in Google Maps links. */
    private var lastRealLocation: GeoPoint? = null

    fun search() {
        val query = searchQuery
        if (GoogleMapsLink.extractUrl(query) != null) {
            importMapsLink(query)
            clearSearch()
            return
        }
        searchJob?.cancel()
        searchError = null
        searching = true
        searchJob = viewModelScope.launch {
            try {
                searchResults = PlaceSearch.search(query, near = searchArea())
                if (searchResults.isEmpty()) {
                    searchError = "No places found. Try a shorter name with the area, or paste coordinates."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                searchError = "Search failed: ${e.message}"
            } finally {
                searching = false
            }
        }
    }

    /** Where the user is looking, so nearby matches come first. */
    private fun searchArea(): Pair<Double, Double>? =
        (selected ?: waypoints.lastOrNull() ?: camera?.point ?: lastRealLocation)
            ?.let { it.latitude to it.longitude }

    /** Moves to the place and uses it as the pin (point mode) or as the next stop (route mode). */
    fun pickPlace(place: Place) {
        val point = GeoPoint(place.latitude, place.longitude)
        onMapTap(point)
        moveCamera(point, 16.0)
        searchResults = emptyList()
    }

    fun clearSearch() {
        searchJob?.cancel()
        searchQuery = ""
        searchResults = emptyList()
        searchError = null
        searching = false
    }

    fun changeMode(newMode: MockMode) {
        mode = newMode
    }

    fun onMapTap(point: GeoPoint) {
        // The running session uses its own copy of the plan; editing it now would make the
        // map show a route that is not the one being travelled.
        if (MockState.status.value.running) return
        when (mode) {
            MockMode.POINT -> selected = point
            MockMode.ROUTE -> {
                if (importedName != null) return
                waypoints += point
                rebuildPath()
            }
        }
    }

    fun undoWaypoint() {
        if (importedName != null) {
            clearRoute()
            return
        }
        if (waypoints.isNotEmpty()) {
            waypoints.removeAt(waypoints.lastIndex)
            rebuildPath()
        }
    }

    fun clearRoute() {
        importedName = null
        waypoints.clear()
        rebuildPath()
    }

    /** Reads a GPX file and uses its track as the route, exactly as recorded. */
    fun importGpx(open: () -> InputStream?, fallbackName: String?) {
        if (MockState.status.value.running) {
            importMessage = "Stop the current fake location before importing"
            return
        }
        importing = true
        importMessage = null
        viewModelScope.launch {
            try {
                val gpx = withContext(Dispatchers.IO) {
                    (open() ?: throw IOException("Cannot open the file")).use { GpxParser.parse(it) }
                }
                loadFixedRoute(gpx.points.map { GeoPoint(it.first, it.second) }, gpx.name ?: fallbackName ?: "GPX route")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                importMessage = "Could not import GPX: ${e.message}"
            } finally {
                importing = false
            }
        }
    }

    /**
     * Imports a Google Maps link (or shared text containing one): directions become a route
     * re-created along roads with the link's travel mode, a place becomes a single point.
     */
    fun importMapsLink(text: String) {
        if (MockState.status.value.running) {
            importMessage = "Stop the current fake location before importing"
            return
        }
        val url = GoogleMapsLink.extractUrl(text)
        if (url == null) {
            importMessage = "No Google Maps link found"
            return
        }
        importing = true
        importMessage = null
        viewModelScope.launch {
            try {
                val full = if (GoogleMapsLink.isShortLink(url)) GoogleMapsLink.resolve(url) else url
                Log.i(TAG, "Google Maps link $url -> $full")
                when (val link = GoogleMapsLink.parse(full)
                    ?: throw IOException("This Google Maps link has no place or directions")) {
                    is MapsLink.Point -> {
                        val (point, approximate) = locate(link.stop)
                        mode = MockMode.POINT
                        selected = point
                        moveCamera(point, 16.0)
                        importMessage = "Imported place from Google Maps" +
                            if (approximate) ". Position is approximate: check the pin" else ""
                        Log.i(TAG, "Imported place at ${point.latitude}, ${point.longitude} (approximate=$approximate)")
                    }
                    is MapsLink.Route -> {
                        val located = link.stops.map { locate(it) }
                        val stops = located.map { it.first }
                        importedName = null
                        mode = MockMode.ROUTE
                        link.profile?.let { profile = it }
                        followRoads = true
                        waypoints.clear()
                        waypoints += stops
                        rebuildPath()
                        camera = CameraRequest(stops.first(), 15.0, fit = stops)
                        importMessage = "Imported ${stops.size} stops from Google Maps" +
                            (link.profile?.let { " (${it.label.lowercase()})" } ?: "") +
                            if (located.any { it.second }) ". Some stops are approximate: check them" else ""
                        Log.i(TAG, "Imported ${stops.size} stops (approximate=${located.map { it.second }})")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                importMessage = "Could not import the link: ${e.message}"
                Log.w(TAG, "Google Maps link import failed", e)
            } finally {
                importing = false
            }
        }
    }

    /**
     * Position of a link stop, and whether it is only approximate. Tried in order, all free:
     * coordinates in the link; Google's page data for the place ID (exact, works only
     * sometimes); free name search near the place ID's rough position; that rough position.
     */
    private suspend fun locate(stop: LinkStop): Pair<GeoPoint, Boolean> {
        if (stop.hasCoordinates) return GeoPoint(stop.latitude!!, stop.longitude!!) to false
        if (stop.isMyLocation) {
            val here = lastRealLocation
                ?: throw IOException("the route starts at \"Your location\", which is not known yet")
            return here to false
        }
        val id = stop.placeId
        val rough = id?.let(GooglePlaceId::approximatePosition)
        fun nearRough(lat: Double, lon: Double, limit: Double) =
            rough == null || GeoMath.distanceMeters(lat, lon, rough.first, rough.second) <= limit

        if (id != null) {
            GooglePlaceId.exactPosition(stop.name, id)
                ?.takeIf { nearRough(it.first, it.second, MAX_FROM_PLACE_ID_M) }
                ?.let { return GeoPoint(it.first, it.second) to false }
        }
        if (!stop.name.isNullOrBlank()) {
            val bias = rough ?: lastRealLocation?.let { it.latitude to it.longitude }
            val results = try {
                PlaceSearch.search(stop.name, near = bias)
            } catch (e: IOException) {
                if (rough == null) throw e else emptyList()
            }
            val match = if (rough == null) {
                results.firstOrNull()
            } else {
                // The same name can be another branch elsewhere: take the match closest to
                // where the place ID says the place is.
                results.filter { nearRough(it.latitude, it.longitude, MAX_FROM_PLACE_ID_M) }
                    .minByOrNull { GeoMath.distanceMeters(it.latitude, it.longitude, rough.first, rough.second) }
            }
            if (match != null) {
                val confirmed = rough != null &&
                    GeoMath.distanceMeters(match.latitude, match.longitude, rough.first, rough.second) <= CONFIRMED_M
                return GeoPoint(match.latitude, match.longitude) to (match.approximate && !confirmed)
            }
        }
        rough?.let { return GeoPoint(it.first, it.second) to true }
        throw IOException(
            "could not find \"${stop.name}\". In Google Maps, long-press the spot, copy its " +
                "coordinates and paste them here instead"
        )
    }

    fun clearImportMessage() {
        importMessage = null
    }

    private fun loadFixedRoute(points: List<GeoPoint>, name: String) {
        routingJob?.cancel()
        routingRequest++
        routing = false
        routingError = null
        mode = MockMode.ROUTE
        waypoints.clear()
        waypoints += points.first()
        waypoints += points.last()
        importedName = name
        path = points
        camera = CameraRequest(points.first(), 15.0, fit = points)
    }

    fun changeFollowRoads(value: Boolean) {
        followRoads = value
        rebuildPath()
    }

    fun changeProfile(value: TravelProfile) {
        profile = value
        rebuildPath()
    }

    private fun rebuildPath() {
        if (importedName != null) return
        routingJob?.cancel()
        routingError = null
        routingRequest++
        val stops = waypoints.toList()
        // Show straight lines at once; road geometry replaces them when it arrives.
        path = stops
        if (!followRoads || stops.size < 2) {
            routing = false
            return
        }
        routing = true
        val request = ++routingRequest
        val travelProfile = profile
        routingJob = viewModelScope.launch {
            try {
                val road = RoadRouter.route(stops.map { it.latitude to it.longitude }, travelProfile)
                if (request == routingRequest) path = road.map { GeoPoint(it.first, it.second) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == routingRequest) {
                    routingError = "Road route unavailable, using straight lines (${e.message})"
                }
            } finally {
                // Only the newest request may clear the spinner.
                if (request == routingRequest) routing = false
            }
        }
    }

    fun moveCamera(point: GeoPoint, zoom: Double = 15.0) {
        camera = CameraRequest(point, zoom)
    }

    /** Centers on the user's real position once, the first time it is known. */
    fun centerOnUserOnce(point: GeoPoint) {
        lastRealLocation = point
        if (centeredOnUser) return
        centeredOnUser = true
        moveCamera(point)
    }

    private companion object {
        const val TAG = "MainViewModel"
        /** A place ID's rough position can be several km off for large areas such as a beach. */
        const val MAX_FROM_PLACE_ID_M = 15_000.0
        /** A name match this close to the place ID's position is taken as the same place. */
        const val CONFIRMED_M = 300.0
    }

    private fun lengthOf(points: List<GeoPoint>): Double =
        points.zipWithNext { a, b ->
            GeoMath.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
        }.sum()
}
