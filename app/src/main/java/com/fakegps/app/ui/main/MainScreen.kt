package com.fakegps.app.ui.main

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fakegps.app.mock.MockLocationProvider
import com.fakegps.app.mock.MockLocationService
import com.fakegps.app.mock.MockMode
import com.fakegps.app.mock.MockState
import com.fakegps.app.mock.RollbackGuard
import com.fakegps.app.mock.MockStatus
import com.fakegps.app.routing.TravelProfile
import com.fakegps.app.ui.map.OsmMap
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import org.osmdroid.util.GeoPoint

@Composable
fun MainScreen(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val status by MockState.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var mockAppSelected by remember { mutableStateOf(MockLocationProvider.isSelectedMockApp(context)) }
    var showSetup by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }

    // The user may have changed Developer options while away from the app.
    var fakeStuck by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        mockAppSelected = MockLocationProvider.isSelectedMockApp(context)
        // If an earlier cleanup was refused, retry now that the user may have fixed the setting.
        if (!MockState.status.value.running) RollbackGuard.recoverIfNeeded(context)
        fakeStuck = !MockState.status.value.running && RollbackGuard.wasActive(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            centerOnLastKnown(context, vm)
            pendingAction?.invoke()
        }
        pendingAction = null
    }

    fun withLocationPermission(action: () -> Unit) {
        mockAppSelected = MockLocationProvider.isSelectedMockApp(context)
        if (!mockAppSelected) {
            showSetup = true
        } else if (hasLocationPermission(context)) {
            action()
        } else {
            pendingAction = action
            permissionLauncher.launch(requiredPermissions())
        }
    }

    LaunchedEffect(Unit) {
        if (hasLocationPermission(context)) centerOnLastKnown(context, vm)
    }

    LaunchedEffect(vm.importMessage) {
        vm.importMessage?.let {
            snackbar.showSnackbar(it, withDismissAction = true)
            vm.clearImportMessage()
        }
    }

    LaunchedEffect(status.running, status.error) {
        fakeStuck = !status.running && RollbackGuard.wasActive(context)
    }

    LaunchedEffect(status.error) {
        status.error?.let {
            // The stuck case has its own lasting card; no need to repeat it.
            if (it != MockLocationService.STUCK_MESSAGE) {
                snackbar.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long)
            }
            MockState.clearError()
        }
    }

    // While running, draw what is being faked even if the planner tab was switched before.
    val shownMode = if (status.running) status.mode else vm.mode

    // Visible map area between the search bar and the bottom panel, in root pixels.
    var mapHeight by remember { mutableIntStateOf(0) }
    var searchBottom by remember { mutableIntStateOf(0) }
    var panelTop by remember { mutableIntStateOf(0) }
    val centerOffsetY = if (mapHeight > 0 && panelTop > searchBottom) {
        (searchBottom + panelTop) / 2 - mapHeight / 2
    } else 0

    Scaffold { _ ->
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { mapHeight = it.size.height },
        ) {
            OsmMap(
                modifier = Modifier.fillMaxSize(),
                selected = if (shownMode == MockMode.POINT) vm.selected else null,
                waypoints = if (shownMode == MockMode.ROUTE) vm.waypoints.toList() else emptyList(),
                path = if (shownMode == MockMode.ROUTE) vm.path else emptyList(),
                live = status.current?.let { GeoPoint(it.latitude, it.longitude) },
                camera = vm.camera,
                centerOffsetY = centerOffsetY,
                visibleHeight = (panelTop - searchBottom).coerceAtLeast(0),
                onTap = vm::onMapTap,
            )
            SearchBar(
                query = vm.searchQuery,
                onQueryChange = { vm.searchQuery = it },
                onSearch = vm::search,
                results = vm.searchResults,
                searching = vm.searching || vm.importing,
                error = vm.searchError,
                onPick = vm::pickPlace,
                onClear = vm::clearSearch,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(12.dp)
                    .onGloballyPositioned { searchBottom = it.boundsInRoot().bottom.toInt() },
            )
            // Messages sit under the search bar so they never cover the Start/Stop buttons.
            SnackbarHost(
                snackbar,
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 84.dp),
            )
            if (fakeStuck && !status.running) {
                StuckWarning(
                    onFix = { showSetup = true },
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(12.dp),
                )
            }
            ControlPanel(
                vm = vm,
                status = status,
                mockAppSelected = mockAppSelected,
                onSetup = { showSetup = true },
                onStart = {
                    if (vm.mode == MockMode.POINT) {
                        val point = vm.selected ?: return@ControlPanel
                        withLocationPermission {
                            MockLocationService.startPoint(context, point.latitude, point.longitude)
                        }
                    } else {
                        val route = vm.path.map { it.latitude to it.longitude }
                        if (route.size < 2) return@ControlPanel
                        withLocationPermission {
                            MockLocationService.startRoute(context, route, vm.speedKmh, vm.roundTrip)
                        }
                    }
                },
                onPauseToggle = { MockLocationService.setPaused(context, !status.paused) },
                onSpeedChosen = { MockLocationService.setSpeed(context, vm.speedKmh) },
                onStop = { confirmStop = true },
                onReset = {
                    val restored = MockLocationProvider.forceReset(context)
                    if (restored) RollbackGuard.markInactive(context)
                    fakeStuck = !restored
                    scope.launch {
                        snackbar.showSnackbar(
                            if (restored) "Real GPS restored"
                            else "Android refused: select FakeGPS as mock location app first"
                        )
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(12.dp)
                    .onGloballyPositioned { panelTop = it.boundsInRoot().top.toInt() },
            )
        }
    }

    if (showSetup) SetupDialog(onDismiss = { showSetup = false })
    if (confirmStop && status.running) {
        StopConfirmDialog(
            onConfirm = {
                confirmStop = false
                MockLocationService.stop(context)
            },
            onDismiss = { confirmStop = false },
        )
    } else if (confirmStop) {
        // Stopped meanwhile (e.g. from the notification): nothing left to confirm.
        confirmStop = false
    }
}

@Composable
private fun ControlPanel(
    vm: MainViewModel,
    status: MockStatus,
    mockAppSelected: Boolean,
    onSetup: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onPauseToggle: () -> Unit,
    onSpeedChosen: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (status.running) "Fake location active" else "Real GPS in use",
                style = MaterialTheme.typography.titleMedium,
                color = if (status.running) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
            )

            if (!status.running) {
                ModeSelector(vm.mode, vm::changeMode)
            }

            when {
                status.running && status.mode == MockMode.ROUTE -> RouteProgress(status)
                status.running -> status.current?.let {
                    Text("%.6f, %.6f".format(it.latitude, it.longitude))
                }
                vm.mode == MockMode.POINT -> Text(
                    vm.selected?.let { "%.6f, %.6f".format(it.latitude, it.longitude) }
                        ?: "Tap the map to choose a location",
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> RouteEditor(vm)
            }

            val showRouteOptions = if (status.running) status.mode == MockMode.ROUTE
            else vm.mode == MockMode.ROUTE
            if (showRouteOptions) {
                SpeedControl(vm, onSpeedChosen = { if (status.running) onSpeedChosen() })
                if (!status.running) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Round trip (repeat)", Modifier.weight(1f))
                        Switch(checked = vm.roundTrip, onCheckedChange = { vm.roundTrip = it })
                    }
                }
            }

            if (!mockAppSelected && !status.running) {
                AssistChip(
                    onClick = onSetup,
                    label = { Text("Set FakeGPS as mock location app") },
                    leadingIcon = { Icon(Icons.Filled.Warning, null, Modifier.size(18.dp)) },
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!status.running && mockAppSelected) {
                    // Escape hatch: clears any fake provider, even one from a crashed run.
                    TextButton(onClick = onReset) { Text("Reset GPS") }
                    Spacer(Modifier.weight(1f))
                }
                if (status.running && status.mode == MockMode.ROUTE && !status.arrived) {
                    OutlinedButton(onClick = onPauseToggle) {
                        Icon(
                            if (status.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            null, Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (status.paused) "Resume" else "Pause")
                    }
                }
                if (status.running) {
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        ),
                    ) {
                        Icon(Icons.Filled.Stop, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop")
                    }
                } else {
                    val ready = when (vm.mode) {
                        MockMode.POINT -> vm.selected != null
                        MockMode.ROUTE -> vm.path.size >= 2 && !vm.routing
                    }
                    Button(onClick = onStart, enabled = ready) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Start")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeSelector(mode: MockMode, onChange: (MockMode) -> Unit) {
    val options = listOf(MockMode.POINT to "Single point", MockMode.ROUTE to "Route")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = mode == value,
                onClick = { onChange(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(label) }
        }
    }
}

@Composable
private fun RouteEditor(vm: MainViewModel) {
    val context = LocalContext.current
    val pickGpx = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.importGpx({ context.contentResolver.openInputStream(uri) }, displayName(context, uri))
        }
    }
    val imported = vm.importedName
    if (imported != null) {
        Text("Imported: $imported", style = MaterialTheme.typography.titleSmall)
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Follow roads", Modifier.weight(1f))
            Switch(checked = vm.followRoads, onCheckedChange = vm::changeFollowRoads)
        }
    }
    if (imported == null && vm.followRoads) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TravelProfile.entries.forEach { p ->
                FilterChip(
                    selected = vm.profile == p,
                    onClick = { vm.changeProfile(p) },
                    label = { Text(p.label) },
                )
            }
        }
    }
    if (vm.routing || vm.importing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    vm.routingError?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                imported != null -> "${vm.path.size} points · ${formatDistance(vm.pathMeters)}"
                vm.waypoints.isEmpty() -> "Tap the map to add stops"
                vm.waypoints.size == 1 -> "1 stop"
                else -> "${vm.waypoints.size} stops · ${formatDistance(vm.pathMeters)}"
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { pickGpx.launch(arrayOf("*/*")) }, enabled = !vm.importing) {
            Icon(Icons.Filled.FileOpen, "Import GPX file")
        }
        IconButton(onClick = vm::undoWaypoint, enabled = vm.waypoints.isNotEmpty()) {
            Icon(Icons.AutoMirrored.Filled.Undo, "Undo last stop")
        }
        IconButton(onClick = vm::clearRoute, enabled = vm.waypoints.isNotEmpty()) {
            Icon(Icons.Filled.Delete, "Clear route")
        }
    }
}

@Composable
private fun RouteProgress(status: MockStatus) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { status.progress },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            when {
                status.arrived -> "Arrived at destination"
                status.paused -> "Paused at ${(status.progress * 100).toInt()}%"
                else -> "${(status.progress * 100).toInt()}% · moving at ${status.speedKmh.roundToInt()} km/h"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun StuckWarning(onFix: () -> Unit, modifier: Modifier = Modifier) {
    ElevatedCard(
        modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Fake location still active",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                "FakeGPS is no longer the mock location app, so Android would not let it " +
                    "switch back to the real GPS. Select FakeGPS again in Developer options and " +
                    "return here; the real GPS is restored automatically. Restarting the phone also fixes it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(onClick = onFix) { Text("How to fix") }
        }
    }
}

private val speedPresets = listOf("Walk" to 5f, "Cycle" to 15f, "Car" to 50f, "Highway" to 100f)

@Composable
private fun SpeedControl(vm: MainViewModel, onSpeedChosen: () -> Unit) {
    Column {
        Text("Speed: %.0f km/h".format(vm.speedKmh), style = MaterialTheme.typography.labelLarge)
        Slider(
            value = vm.speedKmh,
            onValueChange = { vm.speedKmh = it },
            onValueChangeFinished = onSpeedChosen,
            valueRange = 1f..200f,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            speedPresets.forEach { (label, kmh) ->
                FilterChip(
                    selected = vm.speedKmh == kmh,
                    onClick = {
                        vm.speedKmh = kmh
                        onSpeedChosen()
                    },
                    label = { Text(label) },
                )
            }
        }
    }
}

/** The file's display name without extension, used when a GPX file has no name inside. */
private fun displayName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.') else null }
} catch (_: Exception) {
    null
}

internal fun formatDistance(meters: Double): String =
    if (meters < 1000) "%.0f m".format(meters) else "%.2f km".format(meters / 1000)

private fun requiredPermissions(): Array<String> = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
}.toTypedArray()

private fun hasLocationPermission(context: Context): Boolean =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

@SuppressLint("MissingPermission")
private fun centerOnLastKnown(context: Context, vm: MainViewModel) {
    if (MockState.status.value.running) return
    val client = LocationServices.getFusedLocationProviderClient(context)
    client.lastLocation.addOnSuccessListener { loc ->
        if (loc != null) {
            vm.centerOnUserOnce(GeoPoint(loc.latitude, loc.longitude))
        } else {
            // No cached fix yet (fresh phone, or location just turned on): ask for one once.
            // Search uses it to prefer nearby places, and links use it for "Your location".
            client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                .addOnSuccessListener { fresh ->
                    if (fresh != null && !MockState.status.value.running) {
                        vm.centerOnUserOnce(GeoPoint(fresh.latitude, fresh.longitude))
                    }
                }
        }
    }
}
