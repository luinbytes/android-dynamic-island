package dev.luinbytes.dynamicisland.overlay

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * The one place that answers "may Island display over other apps?". The overlay host and the
 * app's permission screens both ask here, so they can never disagree.
 */
object OverlayPermission {

    /** Safe on any thread. False when the answer cannot be read. */
    fun isGranted(context: Context): Boolean = try {
        Settings.canDrawOverlays(context) || grantedOnAndroid8(context)
    } catch (_: RuntimeException) {
        false
    }

    /**
     * Android 8.0 has a platform bug: `Settings.canDrawOverlays` keeps answering false after the
     * user turns the permission on, until the process restarts. The app op behind the switch is
     * updated straight away, so it is the tie-breaker there and only there.
     */
    private fun grantedOnAndroid8(context: Context): Boolean {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.O) return false
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }
}
