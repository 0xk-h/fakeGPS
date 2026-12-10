package com.fakegps.app.ui.main

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Explains how to make FakeGPS the system's mock location app. */
@Composable
fun SetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val devOptionsOn = isDeveloperOptionsEnabled(context)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Allow FakeGPS to mock location") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Android only accepts fake locations from the app chosen in Developer options.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!devOptionsOn) {
                    Text("1. Open Settings › About phone and tap Build number 7 times to turn on Developer options.")
                }
                Text("${if (devOptionsOn) 1 else 2}. Open Developer options › Select mock location app.")
                Text("${if (devOptionsOn) 2 else 3}. Choose FakeGPS, then come back and press Start.")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                openSettings(context, devOptionsOn)
                onDismiss()
            }) {
                Text(if (devOptionsOn) "Open Developer options" else "Open About phone")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Later") } },
    )
}

private fun isDeveloperOptionsEnabled(context: Context): Boolean =
    Settings.Global.getInt(
        context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0
    ) != 0

private fun openSettings(context: Context, devOptionsOn: Boolean) {
    val primary = if (devOptionsOn) {
        Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
    } else {
        Settings.ACTION_DEVICE_INFO_SETTINGS
    }
    for (action in listOf(primary, Settings.ACTION_SETTINGS)) {
        try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
            // Try the next, more general screen.
        }
    }
}
