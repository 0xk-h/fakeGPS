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

    /**
     * Call when nothing is being mocked on purpose (new process, or the app comes back to the
     * front while idle). Returns true if a leftover fake location was cleaned up.
     *
     * If Android refuses the cleanup (FakeGPS is no longer the mock location app), the flag
     * stays set so the next call retries once the app is selected again.
     */
    fun recoverIfNeeded(context: Context): Boolean {
        if (!wasActive(context)) return false
        Log.w(TAG, "Previous run ended without a clean stop; restoring real GPS")
        if (!MockLocationProvider.forceReset(context)) {
            Log.w(TAG, "Android refused to remove the fake providers; will retry")
            return false
        }
        markInactive(context)
        return true
    }

    /** Records the outcome of a stop: only a complete cleanup clears the flag. */
    fun onStopped(context: Context, cleanedUp: Boolean) {
        if (cleanedUp) markInactive(context) else markActive(context)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
