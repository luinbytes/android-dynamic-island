package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.luinbytes.dynamicisland.core.IslandAppRegistry
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.sources.DeviceSource
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class SeenApp(val packageName: String, val label: String, val icon: ImageBitmap?)

private enum class AppRule { AUTOMATIC, ALWAYS, NEVER }

private val AppRuleOptions = listOf(
    AppRule.AUTOMATIC to "Automatic",
    AppRule.ALWAYS to "Always show",
    AppRule.NEVER to "Never show",
)

private const val ICON_PX = 96

/** Reads names and icons. Slow on some phones, so never on the main thread. */
private fun loadApps(context: Context, packages: Set<String>): List<SeenApp> {
    val manager = context.packageManager
    return packages.mapNotNull { name ->
        try {
            val info = manager.getApplicationInfo(name, 0)
            val icon = try {
                val drawable = manager.getApplicationIcon(info)
                val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, ICON_PX, ICON_PX)
                drawable.draw(Canvas(bitmap))
                bitmap.asImageBitmap()
            } catch (_: RuntimeException) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
            SeenApp(name, manager.getApplicationLabel(info).toString().ifBlank { name }, icon)
        } catch (_: PackageManager.NameNotFoundException) {
            // Uninstalled, or not visible to Island any more.
            null
        } catch (_: RuntimeException) {
            null
        }
    }.sortedBy { it.label.lowercase() }
}

private fun update(transform: (IslandSettings) -> IslandSettings) = IslandSettingsStore.update(transform)

@Composable
fun ActivitiesScreen() {
    val settings = IslandSettingsStore.settings
    val listenerOff = !AppAccess.state.listener
    val actions = LocalAccessActions.current
    val context = LocalContext.current.applicationContext

    // Apps the user already made a choice for stay listed even if the registry forgot them.
    val packages = IslandAppRegistry.seenPackages + settings.blockedPackages + settings.alwaysShowPackages
    val apps by produceState<List<SeenApp>?>(initialValue = null, packages) {
        value = withContext(Dispatchers.IO) { loadApps(context, packages) }
    }

    val accessNote: (@Composable () -> Unit)? = if (listenerOff) {
        { InlineNote("Needs notification access", onClick = actions::openListener) }
    } else {
        null
    }

    ScreenList {
        item(key = "title") { ScreenTitle("Activities", subtitle = "Choose what is allowed to appear in the Island.") }

        // One function per section, so a row added to one never touches the others.
        item(key = "from-apps") {
            SectionTitle("From your apps")
            MusicSection(settings, accessNote)
            PopUpsAndActivitiesSection(settings, accessNote)
        }

        item(key = "this-phone") {
            SectionTitle("This phone")
            ThisPhoneSection(settings)
        }

        item(key = "calendar") {
            SectionTitle("Calendar")
            NextUpSection(settings)
        }

        val loaded = apps
        item(key = "apps-title") {
            SectionTitle(
                "Apps",
                note = when {
                    loaded == null -> "Looking for apps."
                    loaded.isEmpty() -> "Apps appear here once they show something in the Island. " +
                        "Then you can decide which ones always show and which never do."
                    else -> "Automatic lets Island decide. Always show brings in every ongoing notification from an app, as long as Live activities is on."
                },
            )
        }
        items(loaded.orEmpty(), key = { "app:${it.packageName}" }) { app ->
            AppRow(app, settings, Modifier.animateItem())
        }
    }
}

/** Music and media, and everything that belongs to the music card. */
@Composable
private fun MusicSection(settings: IslandSettings, accessNote: (@Composable () -> Unit)?) {
    SwitchRow(
        "Music and media",
        settings.mediaEnabled,
        { on -> update { it.copy(mediaEnabled = on) } },
        description = "What is playing, with playback controls.",
        footer = accessNote.takeIf { settings.mediaEnabled },
    )
    SwitchRow(
        "Extra player buttons",
        settings.mediaExtraButtons,
        { on -> update { it.copy(mediaExtraButtons = on) } },
        description = "Like, shuffle and other buttons your player offers.",
        enabled = settings.mediaEnabled,
    )
    SwitchRow(
        "Sound output button",
        settings.mediaOutputButton,
        { on -> update { it.copy(mediaOutputButton = on) } },
        description = "Opens your phone's output switcher from the music card.",
        enabled = settings.mediaEnabled,
    )
    SwitchRow(
        "Volume bar when casting",
        settings.mediaCastVolume,
        { on -> update { it.copy(mediaCastVolume = on) } },
        description = "Set the volume of the TV or speaker from the music card.",
        enabled = settings.mediaEnabled,
    )
    SwitchRow(
        "Peek at new songs",
        settings.mediaSongPeek,
        { on -> update { it.copy(mediaSongPeek = on) } },
        description = "When the track changes, the pill widens for a moment to show the song and the artist.",
        enabled = settings.mediaEnabled,
    )
}

/** Live activities, pop ups and calls from other apps. */
@Composable
private fun PopUpsAndActivitiesSection(settings: IslandSettings, accessNote: (@Composable () -> Unit)?) {
    SwitchRow(
        "Live activities",
        settings.liveNotificationsEnabled,
        { on -> update { it.copy(liveNotificationsEnabled = on) } },
        description = "Ongoing things such as navigation, downloads, rides and deliveries.",
        footer = accessNote.takeIf { settings.liveNotificationsEnabled },
    )
    SwitchRow(
        "Open on important updates",
        settings.alertingUpdates,
        { on -> update { it.copy(alertingUpdates = on) } },
        description = "When a running activity reaches a new stage, or a turn is close, the Island opens for a moment.",
        enabled = settings.liveNotificationsEnabled,
    )
    SwitchRow(
        "Pop ups",
        settings.notificationAlertsEnabled,
        { on -> update { it.copy(notificationAlertsEnabled = on) } },
        description = "A brief banner for new messages and alerts.",
        footer = accessNote.takeIf { settings.notificationAlertsEnabled },
    )
    SwitchRow(
        "Reply from pop ups",
        settings.quickReply,
        { on -> update { it.copy(quickReply = on) } },
        description = "Ready answers under a message you pull open. Sent through the app's own Reply button, never on a locked phone.",
        enabled = settings.notificationAlertsEnabled,
    )
    SwitchRow(
        "Show the phone's suggested replies",
        settings.suggestedReplies,
        { on -> update { it.copy(suggestedReplies = on) } },
        description = "Answers your phone suggests for a message, beside the ones the app offers.",
        enabled = settings.notificationAlertsEnabled && settings.quickReply,
    )
    SwitchRow(
        "Copy codes from pop ups",
        settings.copyCodes,
        { on -> update { it.copy(copyCodes = on) } },
        description = "A sign in or verification code in a message shows on its pop up with a Copy button. Never on a locked phone.",
        enabled = settings.notificationAlertsEnabled,
    )
    SwitchRow(
        "Keep unread messages",
        settings.unreadStack,
        { on -> update { it.copy(unreadStack = on) } },
        description = "Messages you let pass without opening stay beside the pill as a small stack of faces. Pull down to read, reply or clear them.",
        enabled = settings.notificationAlertsEnabled,
    )
    SwitchRow(
        "Calls",
        settings.callsEnabled,
        { on -> update { it.copy(callsEnabled = on) } },
        description = "Incoming and ongoing calls, with a way to hang up.",
        footer = accessNote.takeIf { settings.callsEnabled },
    )
    SwitchRow(
        "Alarms and timers going off",
        settings.alarmsEnabled,
        { on -> update { it.copy(alarmsEnabled = on) } },
        description = "Opens with your clock app's own buttons, such as Stop and Snooze.",
        footer = accessNote.takeIf { settings.alarmsEnabled },
    )
    SwitchRow(
        "Screen recording",
        settings.recordingActivity,
        { on -> update { it.copy(recordingActivity = on) } },
        description = "Shows while your phone's screen recorder is running, with its Stop button.",
        footer = accessNote.takeIf { settings.recordingActivity },
    )
}

/** What the phone itself reports: power, sound, the flashlight. */
@Composable
private fun ThisPhoneSection(settings: IslandSettings) {
    SwitchRow(
        "Charging pop up",
        settings.chargingAlerts,
        { on -> update { it.copy(chargingAlerts = on) } },
        description = "A brief banner with the battery level when you plug in. " +
            "It says so when the phone is plugged in but holding its charge.",
    )
    SwitchRow(
        "Keep charging visible",
        settings.chargingActivity,
        { on -> update { it.copy(chargingActivity = on) } },
        description = "Stays in the Island for as long as the phone is charging.",
    )
    SwitchRow(
        "Battery warnings",
        settings.batteryAlerts,
        { on -> update { it.copy(batteryAlerts = on) } },
        description = "A pop up when the battery runs low.",
    )
    SwitchRow(
        "Battery Saver",
        settings.batterySaverAlerts,
        { on -> update { it.copy(batterySaverAlerts = on) } },
        description = "A pop up when Battery Saver turns on or off.",
    )
    SwitchRow(
        "Flashlight",
        settings.torchActivity,
        { on -> update { it.copy(torchActivity = on) } },
        description = "Shows while the flashlight is on, so you do not leave it running.",
    )
    SwitchRow(
        "Ring and silent changes",
        settings.ringerAlerts,
        { on -> update { it.copy(ringerAlerts = on) } },
        description = "A pop up when you switch between ring, vibrate and silent.",
    )
    SwitchRow(
        "Headphones and speakers",
        settings.audioDeviceAlerts,
        { on -> update { it.copy(audioDeviceAlerts = on) } },
        description = "A pop up when an audio device connects or disconnects.",
    )
    AccessoryBatteryRow(settings)
    ScreenshotShelfRow(settings)
    // From Android 15 on, Bedtime, Driving and other modes use the same switch. Android does
    // not say which one it was, so neither does the pop up.
    SwitchRow(
        if (DeviceSource.modesEra) "Do Not Disturb and modes" else "Do Not Disturb",
        settings.focusAlerts,
        { on -> update { it.copy(focusAlerts = on) } },
        description = if (DeviceSource.modesEra) {
            "A pop up when Do Not Disturb or a mode starts or ends."
        } else {
            "A pop up when Do Not Disturb turns on or off."
        },
    )
    SwitchRow(
        "Airplane mode",
        settings.airplaneAlerts,
        { on -> update { it.copy(airplaneAlerts = on) } },
        description = "A pop up when airplane mode turns on or off.",
    )
    // Off unless asked for. Bluetooth can only be read without a permission from Android 12 on.
    SwitchRow(
        if (DeviceSource.bluetoothSwitch) "Wi-Fi and Bluetooth" else "Wi-Fi",
        settings.connectivityAlerts,
        { on -> update { it.copy(connectivityAlerts = on) } },
        description = if (DeviceSource.bluetoothSwitch) {
            "A pop up when one of them turns on or off. Only the switch, never the network or device."
        } else {
            "A pop up when Wi-Fi turns on or off. Only the switch, never the network."
        },
    )
}

/**
 * The one switch that needs a permission of its own. Android is asked for Nearby devices only
 * when this is switched on, never at setup, and the switch stays off when the answer is no.
 * Not shown before Android 12, where the level cannot be heard without the old Bluetooth permission.
 */
@Composable
private fun AccessoryBatteryRow(settings: IslandSettings) {
    if (!AccessoryBattery.supported) return
    val context = LocalContext.current
    val app = context.applicationContext
    val actions = LocalAccessActions.current
    var permitted by remember { mutableStateOf(AccessoryBattery.permitted(app)) }
    var refused by rememberSaveable { mutableStateOf(false) }
    // The answer may change in the Settings app while this screen is out of sight.
    val owner = context as? LifecycleOwner
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permitted = AccessoryBattery.permitted(app)
                if (permitted) refused = false
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        IslandLog.log("device", "nearby devices permission asked, granted=$granted")
        permitted = granted
        refused = !granted
        if (granted) update { it.copy(accessoryBattery = true) }
    }
    val request = {
        try {
            ask.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } catch (_: RuntimeException) {
            refused = true
        }
    }
    val on = settings.accessoryBattery
    SwitchRow(
        "Show headphone battery",
        on,
        { wanted ->
            when {
                !wanted -> {
                    refused = false
                    update { it.copy(accessoryBattery = false) }
                }
                permitted -> update { it.copy(accessoryBattery = true) }
                // The switch moves only once Android has said yes.
                else -> request()
            }
        },
        description = "Adds the battery level when headphones connect. Needs the Nearby devices permission, used only for this.",
        enabled = settings.audioDeviceAlerts,
        footer = when {
            permitted || !settings.audioDeviceAlerts -> null
            refused -> {
                { InlineNote("Nearby devices is not allowed, so this stays off. Allow it for Island in the Settings app", onClick = actions::openAppInfo) }
            }
            on -> {
                { InlineNote("Allow Nearby devices", onClick = request) }
            }
            else -> null
        },
    )
}

@Composable
private fun AppRow(app: SeenApp, settings: IslandSettings, modifier: Modifier = Modifier) {
    val rule = when (app.packageName) {
        in settings.blockedPackages -> AppRule.NEVER
        in settings.alwaysShowPackages -> AppRule.ALWAYS
        else -> AppRule.AUTOMATIC
    }
    Column(modifier.fillMaxWidth().gutter().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (app.icon != null) {
                Image(app.icon, contentDescription = null, modifier = Modifier.size(32.dp))
            } else {
                StatusDot(Ink.Muted, Modifier.padding(12.dp))
            }
            Text(
                app.label,
                style = Type.Row,
                color = Ink.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        Segmented(
            options = AppRuleOptions,
            selected = rule,
            onSelect = { choice ->
                val name = app.packageName
                update {
                    it.copy(
                        blockedPackages = if (choice == AppRule.NEVER) it.blockedPackages + name else it.blockedPackages - name,
                        alwaysShowPackages = if (choice == AppRule.ALWAYS) it.alwaysShowPackages + name else it.alwaysShowPackages - name,
                    )
                }
            },
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}
