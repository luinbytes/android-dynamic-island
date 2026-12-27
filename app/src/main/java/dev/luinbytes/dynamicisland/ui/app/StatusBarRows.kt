package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.sources.PanelPhone
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import dev.luinbytes.dynamicisland.statusbar.BarItem
import dev.luinbytes.dynamicisland.statusbar.ShizukuState
import dev.luinbytes.dynamicisland.statusbar.StatusBarControl
import dev.luinbytes.dynamicisland.statusbar.StatusBarReplacement

private const val SHIZUKU = "moe.shizuku.privileged.api"

/** What stands between the switch and Island's own status bar, the first thing to fix first. */
internal enum class StatusBarNeed { NOTHING, SHIZUKU_RUNNING, SHIZUKU_ALLOWED }

internal fun statusBarNeed(shizuku: ShizukuState): StatusBarNeed = when (shizuku) {
    ShizukuState.NOT_RUNNING -> StatusBarNeed.SHIZUKU_RUNNING
    ShizukuState.NOT_ALLOWED -> StatusBarNeed.SHIZUKU_ALLOWED
    else -> StatusBarNeed.NOTHING
}

/** "Replace the status bar" and whatever it still needs. */
@Composable
internal fun StatusBarSection(settings: IslandSettings) {
    val context = LocalContext.current
    val actions = LocalAccessActions.current
    val notify = LocalNotify.current
    val need = statusBarNeed(StatusBarControl.shizuku)
    var bluetoothRefused by rememberSaveable { mutableStateOf(false) }
    val askBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        AppAccess.refresh(context)
        bluetoothRefused = !granted
    }
    var locationRefused by rememberSaveable { mutableStateOf(false) }
    // Android takes a request for the exact location only together with the approximate one.
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        AppAccess.refresh(context)
        locationRefused = !PanelPhone.mayNameNetworks(context)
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
            "The pill holds your clock and notifications on its left and signal and battery on its right. " +
                "While something is live they sit in a bubble on each side of it. Needs Shizuku. Landscape and fullscreen apps keep the phone's own bar, and so does the lock screen unless Island shows there."
        } else {
            "Needs Android 12 or newer."
        },
        enabled = StatusBarReplacement.supported,
        footer = when {
            !on || !StatusBarReplacement.supported -> null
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
            !PanelPhone.mayNameNetworks(context) -> {
                {
                    InlineNote(
                        "Allow exact Location to see network names when you hold the Wi-Fi switch",
                        onClick = if (locationRefused) actions::openAppInfo else ({
                            askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }),
                    )
                }
            }
            else -> null
        },
    )
    if (on && StatusBarReplacement.supported) StatusBarChoices(settings)
}

/** What the pill shows of the status bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusBarChoices(settings: IslandSettings) {
    val update = { change: (IslandSettings) -> IslandSettings -> IslandSettingsStore.update(change) }
    SwitchRow(
        "Battery percentage",
        settings.statusBarBatteryNumber,
        { wanted -> update { it.copy(statusBarBatteryNumber = wanted) } },
        description = "The number inside the battery.",
    )
    SwitchRow(
        "Notification icons",
        settings.statusBarApps,
        { wanted -> update { it.copy(statusBarApps = wanted) } },
        description = "The apps with notifications, beside the clock.",
    )
    SwitchRow(
        "Seconds on the clock",
        settings.statusBarSeconds,
        { wanted -> update { it.copy(statusBarSeconds = wanted) } },
        description = "Uses a little more battery.",
    )
    Text("Icons to show", style = Type.Row, color = Ink.Text, modifier = Modifier.gutter().padding(top = 12.dp))
    Text(
        "Each shows only while it applies. Battery, signal, Wi-Fi and airplane mode always show.",
        style = Type.Small,
        color = Ink.Muted,
        modifier = Modifier.gutter().padding(top = 2.dp, bottom = 10.dp),
    )
    FlowRow(
        Modifier.fillMaxWidth().gutter(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (item in BarItem.entries) {
            val label = item.optional ?: continue
            val shown = item.name !in settings.statusBarHiddenIcons
            Chip(
                label,
                onClick = { update { it.copy(statusBarHiddenIcons = if (shown) it.statusBarHiddenIcons + item.name else it.statusBarHiddenIcons - item.name) } },
                modifier = Modifier.semantics { stateDescription = if (shown) "Shown" else "Hidden" },
                selected = shown,
            )
        }
    }
}

private fun openShizuku(context: Context, notify: (String) -> Unit) {
    val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU)
    try {
        if (intent != null) context.startActivity(intent) else notify("Shizuku is not installed on this phone.")
    } catch (_: ActivityNotFoundException) {
        notify("Shizuku could not be opened.")
    }
}
