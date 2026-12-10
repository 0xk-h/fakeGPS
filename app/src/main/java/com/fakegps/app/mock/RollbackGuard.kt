package com.fakegps.app.mock

import android.content.Context
import android.util.Log

/**
 * Makes sure a fake location never outlives the app.
 *
 * A flag is written (synchronously) when mocking starts and cleared after a clean stop.
 * If the process dies in between (killed by the system, a crash, force stop), the test
 * providers could stay registered and leave other apps stuck on a frozen fake position.
 * The next time the process starts, [recoverIfNeeded] sees the flag and removes them.
 */
object RollbackGuard {
    private const val TAG = "RollbackGuard"
    private const val PREFS = "rollback_guard"
    private const val KEY_ACTIVE = "mock_active"

    fun markActive(context: Context) {
        prefs(context).edit().putBoolean(KEY_ACTIVE, true).commit()
    }

    fun markInactive(context: Context) {
        prefs(context).edit().putBoolean(KEY_ACTIVE, false).commit()
    }

    fun wasActive(context: Context): Boolean = prefs(context).getBoolean(KEY_ACTIVE, false)

    /** Call when a new process starts. Returns true if a leftover fake location was cleaned up. */
    fun recoverIfNeeded(context: Context): Boolean {
        if (!wasActive(context)) return false
        Log.w(TAG, "Previous run ended without a clean stop; restoring real GPS")
        MockLocationProvider.forceReset(context)
        markInactive(context)
        return true
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
