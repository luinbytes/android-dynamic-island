package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import dev.luinbytes.dynamicisland.statusbar.ShizukuState
import dev.luinbytes.dynamicisland.statusbar.StatusBarControl
import dev.luinbytes.dynamicisland.statusbar.StatusBarReplacement

private const val SHIZUKU = "moe.shizuku.privileged.api"

/** What stands between the switch and Island's own status bar, the first thing to fix first. */
internal enum class StatusBarNeed { NOTHING, OVERLAY, SHIZUKU_RUNNING, SHIZUKU_ALLOWED }

internal fun statusBarNeed(overlay: Boolean, shizuku: ShizukuState): StatusBarNeed = when {
    !overlay -> StatusBarNeed.OVERLAY
    shizuku == ShizukuState.NOT_RUNNING -> StatusBarNeed.SHIZUKU_RUNNING
    shizuku == ShizukuState.NOT_ALLOWED -> StatusBarNeed.SHIZUKU_ALLOWED
    else -> StatusBarNeed.NOTHING
}

/** "Replace the status bar" and whatever it still needs. */
@Composable
internal fun StatusBarSection(settings: IslandSettings) {
    val context = LocalContext.current
    val actions = LocalAccessActions.current
    val notify = LocalNotify.current
    val access = AppAccess.state
    val need = statusBarNeed(access.overlay, StatusBarControl.shizuku)
    var bluetoothRefused by rememberSaveable { mutableStateOf(false) }
    val askBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AppAccess.refresh(context)
        bluetoothRefused = !granted
    }
    val askShizuku = { then: () -> Unit ->
        StatusBarControl.requestPermission { granted ->
            if (granted) then() else notify("Shizuku did not allow Island. You can change that in the Shizuku app.")
        }
    }
    val on = settings.replaceStatusBar

    SectionTitle("Status bar")
    SwitchRow(
        "Replace the status bar",
        on,
        { wanted ->
            val set = { IslandSettingsStore.update { it.copy(replaceStatusBar = wanted) } }
            if (wanted && need == StatusBarNeed.SHIZUKU_ALLOWED) askShizuku(set) else set()
        },
        description = if (StatusBarReplacement.supported) {
            "Island draws the clock and notification icons on its left, and battery, signal and the rest on its right, " +
                "and they make room when it grows. Needs Shizuku. The lock screen, landscape and fullscreen apps keep the phone's own bar."
        } else {
            "Needs Android 12 or newer."
        },
        enabled = StatusBarReplacement.supported,
        footer = when {
            !on || !StatusBarReplacement.supported -> null
            need == StatusBarNeed.OVERLAY -> {
                { InlineNote("Allow display over other apps", onClick = actions::openOverlay) }
            }
            need == StatusBarNeed.SHIZUKU_RUNNING -> {
                { InlineNote("Shizuku is not running, so the phone's own bar shows. Open Shizuku and start it", onClick = { openShizuku(context, notify) }) }
            }
            need == StatusBarNeed.SHIZUKU_ALLOWED -> {
                { InlineNote("Allow Island in Shizuku", onClick = { askShizuku {} }) }
            }
            StatusBarControl.failure != null -> {
                { InlineNote("This phone did not let Island hide its status bar. Setup, Share debug report says why") }
            }
            !AccessoryBattery.permitted(context) -> {
                {
                    InlineNote(
                        "Allow Nearby devices to show the Bluetooth icon",
                        onClick = if (bluetoothRefused) actions::openAppInfo else ({ askBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT) }),
                    )
                }
            }
            else -> null
        },
    )
}

private fun openShizuku(context: Context, notify: (String) -> Unit) {
    val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU)
    try {
        if (intent != null) context.startActivity(intent) else notify("Shizuku is not installed on this phone.")
    } catch (_: ActivityNotFoundException) {
        notify("Shizuku could not be opened.")
    }
}
