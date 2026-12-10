package com.fakegps.app

import android.app.Application
import com.fakegps.app.mock.RollbackGuard
import org.osmdroid.config.Configuration
import java.io.File

class FakeGpsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // A new process cannot have a running mock service yet, so any flag left set means
        // the last run died mid-mock. Restore the real GPS before anything else.
        RollbackGuard.recoverIfNeeded(this)
        Configuration.getInstance().apply {
            load(this@FakeGpsApp, getSharedPreferences("osmdroid", MODE_PRIVATE))
            userAgentValue = packageName
            osmdroidBasePath = File(cacheDir, "osmdroid")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
        }
    }
}
