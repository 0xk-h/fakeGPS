package com.fakegps.app.ui.main

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fakegps.app.mock.MockLocationProvider
import com.fakegps.app.mock.MockLocationService
import com.fakegps.app.mock.MockState
import com.fakegps.app.mock.MockStatus
import com.fakegps.app.ui.map.OsmMap
import com.google.android.gms.location.LocationServices
import org.osmdroid.util.GeoPoint

@Composable
fun MainScreen(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val status by MockState.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var mockAppSelected by remember { mutableStateOf(MockLocationProvider.isSelectedMockApp(context)) }
    var showSetup by remember { mutableStateOf(false) }

    // The user may have changed Developer options while away from the app.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        mockAppSelected = MockLocationProvider.isSelectedMockApp(context)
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

    LaunchedEffect(status.error) {
        status.error?.let {
            snackbar.showSnackbar(it)
            MockState.clearError()
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { _ ->
        Box(Modifier.fillMaxSize()) {
            OsmMap(
                modifier = Modifier.fillMaxSize(),
                selected = vm.selected,
                live = status.current?.let { GeoPoint(it.latitude, it.longitude) },
                camera = vm.camera,
                onTap = vm::onMapTap,
            )
            ControlPanel(
                status = status,
                selected = vm.selected,
                mockAppSelected = mockAppSelected,
                onSetup = { showSetup = true },
                onStart = {
                    val point = vm.selected ?: return@ControlPanel
                    withLocationPermission {
                        MockLocationService.startPoint(context, point.latitude, point.longitude)
                    }
                },
                onStop = { MockLocationService.stop(context) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(12.dp),
            )
        }
    }

    if (showSetup) SetupDialog(onDismiss = { showSetup = false })
}

@Composable
private fun ControlPanel(
    status: MockStatus,
    selected: GeoPoint?,
    mockAppSelected: Boolean,
    onSetup: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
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
            val shown = status.current?.let { GeoPoint(it.latitude, it.longitude) } ?: selected
            Text(
                shown?.let { "%.6f, %.6f".format(it.latitude, it.longitude) }
                    ?: "Tap the map to choose a location",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!mockAppSelected && !status.running) {
                AssistChip(
                    onClick = onSetup,
                    label = { Text("Set FakeGPS as mock location app") },
                    leadingIcon = { Icon(Icons.Filled.Warning, null, Modifier.size(18.dp)) },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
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
                    Button(onClick = onStart, enabled = selected != null) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Start")
                    }
                }
            }
        }
    }
}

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
    LocationServices.getFusedLocationProviderClient(context).lastLocation
        .addOnSuccessListener { loc ->
            if (loc != null) vm.centerOnUserOnce(GeoPoint(loc.latitude, loc.longitude))
        }
}
