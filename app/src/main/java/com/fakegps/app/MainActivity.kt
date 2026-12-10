package com.fakegps.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.fakegps.app.ui.main.MainScreen
import com.fakegps.app.ui.main.MainViewModel
import com.fakegps.app.ui.theme.FakeGpsTheme

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FakeGpsTheme {
                MainScreen(vm)
            }
        }
        // Only on a fresh start: after rotation the intent was already handled.
        if (savedInstanceState == null) handleIncoming(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    /** A GPX file opened or shared from another app, or a link shared from Google Maps. */
    private fun handleIncoming(intent: Intent?) {
        val sharedText = intent?.takeIf { it.action == Intent.ACTION_SEND }
            ?.getStringExtra(Intent.EXTRA_TEXT)
        if (sharedText != null) {
            vm.importMapsLink(sharedText)
            return
        }
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri != null) {
            vm.importGpx({ contentResolver.openInputStream(uri) }, uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.'))
        }
    }
}
