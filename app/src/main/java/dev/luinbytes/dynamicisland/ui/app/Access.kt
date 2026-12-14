package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.luinbytes.dynamicisland.IslandNotificationListener
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.overlay.IslandAccessibilityService
import dev.luinbytes.dynamicisland.overlay.OverlayPermission
import dev.luinbytes.dynamicisland.sources.TimerSource

/** What Android currently lets Island do. Re-read every time the app comes forward. */
data class Access(
    val overlay: Boolean = false,
    val accessibility: Boolean = false,
    val listener: Boolean = false,
    val notifications: Boolean = false,
    val exactAlarms: Boolean = true,
    val batteryUnrestricted: Boolean = false,
) {
    fun layerGranted(layer: IslandLayer): Boolean = when (layer) {
        IslandLayer.OVERLAY -> overlay
        IslandLayer.ACCESSIBILITY -> accessibility
    }
}

/** The accesses Android grants only from its own Settings screens. */
enum class SpecialAccess { OVERLAY, ACCESSIBILITY, LISTENER }

/** Observable permission state shared by every screen. Main thread only. */
object AppAccess {
    var state by mutableStateOf(Access())
        private set

    /** Set while the user is away in Settings granting this access. */
    private var awaiting: SpecialAccess? = null

    /**
     * The access that was still off when the user came back from Settings. Android blocks these
     * switches for apps installed from a file until "Allow restricted settings" is used, so this
     * is the moment to explain that step.
     */
    var stuck by mutableStateOf<SpecialAccess?>(null)
        private set

    /** The user asked for timer alerts but Android has not allowed notifications yet. */
    var wantsTimerAlerts = false

    /** Counts refreshes so screens can re-read things that are not observable. */
    var generation by mutableIntStateOf(0)
        private set

    fun awaiting(access: SpecialAccess) {
        awaiting = access
    }

    fun refresh(context: Context) {
        val next = read(context)
        state = next
        val waited = awaiting
        awaiting = null
        if (waited != null) stuck = waited.takeUnless { next.has(it) }
        if (stuck?.let { next.has(it) } == true) stuck = null
        if (wantsTimerAlerts && next.notifications) {
            wantsTimerAlerts = false
            enableTimerAlerts(true)
        }
        generation++
    }

    fun enableTimerAlerts(enabled: Boolean): Boolean = try {
        TimerSource.setAlertsEnabled(enabled)
    } catch (_: RuntimeException) {
        false
    }

    private fun Access.has(access: SpecialAccess): Boolean = when (access) {
        SpecialAccess.OVERLAY -> overlay
        SpecialAccess.ACCESSIBILITY -> accessibility
        SpecialAccess.LISTENER -> listener
    }

    private fun read(context: Context): Access {
        val notifications = context.getSystemService(NotificationManager::class.java)
        return Access(
            overlay = OverlayPermission.isGranted(context),
            accessibility = guarded(false) { accessibilityEnabled(context) },
            listener = guarded(false) { listenerEnabled(context, notifications) },
            notifications = guarded(false) { notifications?.areNotificationsEnabled() == true },
            exactAlarms = guarded(true) {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() != false
            },
            batteryUnrestricted = guarded(false) {
                context.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) == true
            },
        )
    }

    private fun accessibilityEnabled(context: Context): Boolean {
        val target = ComponentName(context, IslandAccessibilityService::class.java)
        return enabledComponents(context, "enabled_accessibility_services").any { it == target }
    }

    private fun listenerEnabled(context: Context, manager: NotificationManager?): Boolean {
        val target = ComponentName(context, IslandNotificationListener::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            manager?.isNotificationListenerAccessGranted(target) == true
        } else {
            enabledComponents(context, "enabled_notification_listeners").any { it == target }
        }
    }

    private fun enabledComponents(context: Context, key: String): List<ComponentName> =
        Settings.Secure.getString(context.contentResolver, key)
            .orEmpty()
            .split(':')
            .mapNotNull(ComponentName::unflattenFromString)

    private inline fun guarded(fallback: Boolean, block: () -> Boolean): Boolean = try {
        block()
    } catch (_: RuntimeException) {
        fallback
    }
}

/**
 * Opens the Android screen for each access. Every launch survives a missing Settings screen.
 *
 * @param keepRunningWaits true while "Keep running in the background" was switched on and is
 *   waiting for the notification prompt. The activity can be recreated while the prompt is up,
 *   so the caller keeps this in saved state, where the answer still finds it.
 */
class AccessActions(
    private val context: Context,
    private val notify: (String) -> Unit,
    private val keepRunningWaits: MutableState<Boolean>,
) {
    /** Shows Android's notification prompt. False when the prompt could not be shown, so no answer will come. */
    var requestNotificationPermission: () -> Boolean = { false }

    private val packageUri: Uri get() = Uri.fromParts("package", context.packageName, null)

    fun openOverlay() {
        AppAccess.awaiting(SpecialAccess.OVERLAY)
        open(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
        )
    }

    fun openAccessibility() {
        AppAccess.awaiting(SpecialAccess.ACCESSIBILITY)
        open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    fun openListener() {
        AppAccess.awaiting(SpecialAccess.LISTENER)
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val component = ComponentName(context, IslandNotificationListener::class.java)
            val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
            open(detail, list)
        } else {
            open(list)
        }
    }

    fun openLayer(layer: IslandLayer) = when (layer) {
        IslandLayer.OVERLAY -> openOverlay()
        IslandLayer.ACCESSIBILITY -> openAccessibility()
    }

    fun openSpecial(access: SpecialAccess) = when (access) {
        SpecialAccess.OVERLAY -> openOverlay()
        SpecialAccess.ACCESSIBILITY -> openAccessibility()
        SpecialAccess.LISTENER -> openListener()
    }

    /** Turns timer alerts on, asking Android for notifications first when that is what is missing. */
    fun setTimerAlerts(enabled: Boolean) {
        if (!enabled) {
            AppAccess.wantsTimerAlerts = false
            if (!AppAccess.enableTimerAlerts(false)) notify("Could not change timer alerts. Try again.")
            return
        }
        if (AppAccess.state.notifications) {
            if (!AppAccess.enableTimerAlerts(true)) notify("Could not turn on timer alerts. Try again.")
            return
        }
        AppAccess.wantsTimerAlerts = true
        // One prompt, one answer: from here on it belongs to timer alerts.
        keepRunningWaits.value = false
        if (needsNotificationGrant()) requestNotificationPermission() else openAppNotifications()
    }

    /**
     * Turns the keep-alive service on or off. Its whole point is a notification the user can see,
     * and from Android 13 that needs a permission nothing else may have asked for yet.
     */
    fun setKeepRunning(enabled: Boolean) {
        // Ask first and switch on when the prompt is answered, so the service posts its
        // notification with the permission already settled. A second try never waits again,
        // and neither does a prompt that could not be shown.
        if (enabled && needsNotificationGrant() && !keepRunningWaits.value) {
            keepRunningWaits.value = true
            if (requestNotificationPermission()) return
        }
        keepRunningWaits.value = false
        IslandSettingsStore.update { it.copy(persistentService = enabled) }
    }

    /** The runtime prompt answered. When Android no longer shows it, the app's own settings are the way in. */
    fun onNotificationPermissionResult(granted: Boolean) {
        AppAccess.refresh(context)
        if (keepRunningWaits.value) {
            // The service keeps Island alive either way; without the permission Android only hides its notification.
            keepRunningWaits.value = false
            IslandSettingsStore.update { it.copy(persistentService = true) }
            return
        }
        if (granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val activity = context.findActivity()
        if (activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false) {
            openAppNotifications()
        } else {
            AppAccess.wantsTimerAlerts = false
        }
    }

    private fun needsNotificationGrant(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun openAppNotifications() {
        open(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
        )
    }

    fun openExactAlarms() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        open(
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri),
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM),
        )
    }

    fun openBatteryOptimisation() {
        open(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
        )
    }

    fun openAppInfo() {
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
    }

    /** Tries each intent in turn. Some phones ship without the more specific screens. */
    private fun open(vararg candidates: Intent) {
        for (intent in candidates) {
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        notify("This phone does not have that settings screen. Look for Island in the Settings app instead.")
    }
}

fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

val LocalAccessActions = staticCompositionLocalOf<AccessActions> { error("AccessActions not provided") }

/** Shows a short message at the bottom of the screen. */
val LocalNotify = staticCompositionLocalOf<(String) -> Unit> { {} }
