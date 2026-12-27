package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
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
import kotlin.math.roundToInt

private class SeenApp(val packageName: String, val label: String, val icon: ImageBitmap?)

private enum class AppRule { AUTOMATIC, ALWAYS, NEVER }

private val AppRules = listOf(
    Choice(AppRule.AUTOMATIC, "Automatic", "Island decides."),
    Choice(AppRule.ALWAYS, "Always show", "Every ongoing notification from it, as long as Live activities is on."),
    Choice(AppRule.NEVER, "Never show", "Nothing from it."),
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

/** Notification access, for the switches that need it, or null once it is given. */
@Composable
private fun accessNote(): (@Composable () -> Unit)? {
    val actions = LocalAccessActions.current
    if (AppAccess.state.listener) return null
    return { InlineNote("Needs notification access", onClick = actions::openListener) }
}

/** Music and media, and everything that belongs to the music card. */
@Composable
internal fun MusicRows(settings: IslandSettings) {
    SwitchRow(
        Setting.MUSIC.title,
        settings.mediaEnabled,
        { on -> update { it.copy(mediaEnabled = on) } },
        description = "What is playing, with playback controls.",
        footer = accessNote().takeIf { settings.mediaEnabled },
    )
    SwitchRow(
        Setting.SONG_PEEK.title,
        settings.mediaSongPeek,
        { on -> update { it.copy(mediaSongPeek = on) } },
        description = "When the track changes, the pill widens for a moment to show the song and the artist.",
        enabled = settings.mediaEnabled,
    )
    TickRow(
        Setting.MUSIC_CARD.title,
        listOf(
            Tick(Setting.PLAYER_BUTTONS.title, settings.mediaExtraButtons, "Like, shuffle and other buttons your player offers.") { on ->
                update { it.copy(mediaExtraButtons = on) }
            },
            Tick(Setting.SOUND_OUTPUT.title, settings.mediaOutputButton, "Opens your phone's output switcher.") { on ->
                update { it.copy(mediaOutputButton = on) }
            },
            Tick(Setting.CAST_VOLUME.title, settings.mediaCastVolume, "The volume of the TV or speaker you play on.") { on ->
                update { it.copy(mediaCastVolume = on) }
            },
        ),
        enabled = settings.mediaEnabled,
    )
}

/** Pop ups, how long they stay and what a message offers. */
@Composable
internal fun MessageRows(settings: IslandSettings) {
    val popUps = settings.notificationAlertsEnabled
    SwitchRow(
        Setting.POP_UPS.title,
        popUps,
        { on -> update { it.copy(notificationAlertsEnabled = on) } },
        description = "A brief banner for new messages and alerts.",
        footer = accessNote().takeIf { popUps },
    )
    // Not tied to the switch: the pop ups of calls and of the phone itself scale with it too.
    TuneRow(
        Setting.POP_UP_TIME.title,
        settings.popUpSeconds.toFloat(),
        SHORTEST_SECONDS.toFloat()..LONGEST_SECONDS.toFloat(),
        step = 1f,
        default = IslandSettings().popUpSeconds.toFloat(),
        valueText = "${settings.popUpSeconds} s",
        onChange = { value -> update { it.copy(popUpSeconds = value.roundToInt()) } },
        note = "Quick ones like charging are a little shorter, calls longer. A pop up never leaves while you are touching it.",
    )
    TickRow(
        Setting.MESSAGE_EXTRAS.title,
        listOf(
            Tick(Setting.QUICK_REPLY.title, settings.quickReply, "Sent through the app's own Reply button, never on a locked phone.") { on ->
                update { it.copy(quickReply = on) }
            },
            Tick(
                Setting.SUGGESTED_REPLIES.title,
                settings.suggestedReplies,
                "Answers your phone suggests, beside the ones the app offers. Needs Reply.",
                enabled = settings.quickReply,
            ) { on -> update { it.copy(suggestedReplies = on) } },
            Tick(Setting.COPY_CODES.title, settings.copyCodes, "A Copy button for a sign in or verification code. Never on a locked phone.") { on ->
                update { it.copy(copyCodes = on) }
            },
        ),
        enabled = popUps,
    )
    SwitchRow(
        Setting.UNREAD.title,
        settings.unreadStack,
        { on -> update { it.copy(unreadStack = on) } },
        description = "Messages you let pass without opening stay beside the pill as a small stack of faces. Pull down to read, reply or clear them.",
        enabled = popUps,
    )
}

/** Live activities, calls and alarms from other apps. */
@Composable
internal fun LiveRows(settings: IslandSettings) {
    val note = accessNote()
    SwitchRow(
        Setting.LIVE_ACTIVITIES.title,
        settings.liveNotificationsEnabled,
        { on -> update { it.copy(liveNotificationsEnabled = on) } },
        description = "Ongoing things such as navigation, downloads, rides and deliveries.",
        footer = note.takeIf { settings.liveNotificationsEnabled },
    )
    SwitchRow(
        Setting.IMPORTANT_UPDATES.title,
        settings.alertingUpdates,
        { on -> update { it.copy(alertingUpdates = on) } },
        description = "When a running activity reaches a new stage, or a turn is close, the Island opens for a moment.",
        enabled = settings.liveNotificationsEnabled,
    )
    SwitchRow(
        Setting.CALLS.title,
        settings.callsEnabled,
        { on -> update { it.copy(callsEnabled = on) } },
        description = "Incoming and ongoing calls, with a way to hang up.",
        footer = note.takeIf { settings.callsEnabled },
    )
    SwitchRow(
        Setting.ALARMS.title,
        settings.alarmsEnabled,
        { on -> update { it.copy(alarmsEnabled = on) } },
        description = "Opens with your clock app's own buttons, such as Stop and Snooze.",
        footer = note.takeIf { settings.alarmsEnabled },
    )
}

/** What the phone itself reports: power, sound, the flashlight. */
@Composable
internal fun PhoneRows(settings: IslandSettings) {
    TickRow(
        Setting.PHONE_POP_UPS.title,
        listOf(
            Tick(Setting.CHARGING.title, settings.chargingAlerts, "The battery level when you plug in, or that the phone is holding its charge.") { on ->
                update { it.copy(chargingAlerts = on) }
            },
            Tick(Setting.LOW_BATTERY.title, settings.batteryAlerts, "When the battery runs low.") { on ->
                update { it.copy(batteryAlerts = on) }
            },
            Tick(Setting.BATTERY_SAVER.title, settings.batterySaverAlerts, "Turning on or off.") { on ->
                update { it.copy(batterySaverAlerts = on) }
            },
            Tick(Setting.RINGER.title, settings.ringerAlerts, "Switching between ring, vibrate and silent.") { on ->
                update { it.copy(ringerAlerts = on) }
            },
            Tick(Setting.AUDIO_DEVICES.title, settings.audioDeviceAlerts, "Connecting or disconnecting.") { on ->
                update { it.copy(audioDeviceAlerts = on) }
            },
            // From Android 15 on, Bedtime, Driving and other modes use the same switch. Android does
            // not say which one it was, so neither does the pop up.
            Tick(if (DeviceSource.modesEra) Setting.FOCUS.title else "Do Not Disturb", settings.focusAlerts, "Starting or ending.") { on ->
                update { it.copy(focusAlerts = on) }
            },
            Tick(Setting.AIRPLANE.title, settings.airplaneAlerts, "Turning on or off.") { on ->
                update { it.copy(airplaneAlerts = on) }
            },
            // Bluetooth can only be read without a permission from Android 12 on.
            Tick(
                if (DeviceSource.bluetoothSwitch) Setting.CONNECTIVITY.title else "Wi-Fi",
                settings.connectivityAlerts,
                if (DeviceSource.bluetoothSwitch) "Only the switch, never the network or device." else "Only the switch, never the network.",
            ) { on -> update { it.copy(connectivityAlerts = on) } },
        ),
    )
    TickRow(
        Setting.PHONE_STAYS.title,
        listOf(
            Tick(Setting.CHARGING.title, settings.chargingActivity, "For as long as the phone is charging.") { on ->
                update { it.copy(chargingActivity = on) }
            },
            Tick(Setting.FLASHLIGHT.title, settings.torchActivity, "So you do not leave it running.") { on ->
                update { it.copy(torchActivity = on) }
            },
            Tick(Setting.RECORDING.title, settings.recordingActivity, "Your phone's own recorder, with its Stop button. Needs notification access.") { on ->
                update { it.copy(recordingActivity = on) }
            },
        ),
        footer = accessNote().takeIf { settings.recordingActivity },
    )
    AccessoryBatteryRow(settings)
    ScreenshotShelfRow(settings)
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
        Setting.HEADPHONE_BATTERY.title,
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
                { InlineNote("Nearby devices is not allowed, so ${withoutPermission(on)}. Allow it for Island in the Settings app", onClick = actions::openAppInfo) }
            }
            on -> {
                { InlineNote("Allow Nearby devices", onClick = request) }
            }
            else -> null
        },
    )
}

/** One rule for each app that has shown something in the Island. */
@Composable
internal fun AppsPage(settings: IslandSettings, header: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    // Apps the user already made a choice for stay listed even if the registry forgot them.
    val packages = IslandAppRegistry.seenPackages + settings.blockedPackages + settings.alwaysShowPackages
    val apps by produceState<List<SeenApp>?>(initialValue = null, packages) {
        value = withContext(Dispatchers.IO) { loadApps(context, packages) }
    }
    val loaded = apps
    ScreenList {
        item(key = "header") {
            header()
            SectionTitle(
                Setting.APP_RULES.title,
                topGap = 8.dp,
                note = when {
                    loaded == null -> "Looking for apps."
                    loaded.isEmpty() -> "Apps appear here once they show something in the Island. " +
                        "Then you can decide which ones always show and which never do."
                    else -> "An app appears here once it has shown something in the Island."
                },
            )
        }
        items(loaded.orEmpty(), key = { "app:${it.packageName}" }) { app -> AppRow(app, settings, Modifier.animateItem()) }
    }
}

@Composable
private fun AppRow(app: SeenApp, settings: IslandSettings, modifier: Modifier = Modifier) {
    val name = app.packageName
    ChoiceRow(
        app.label,
        AppRules,
        selected = when (name) {
            in settings.blockedPackages -> AppRule.NEVER
            in settings.alwaysShowPackages -> AppRule.ALWAYS
            else -> AppRule.AUTOMATIC
        },
        onSelect = { choice ->
            update {
                it.copy(
                    blockedPackages = if (choice == AppRule.NEVER) it.blockedPackages + name else it.blockedPackages - name,
                    alwaysShowPackages = if (choice == AppRule.ALWAYS) it.alwaysShowPackages + name else it.alwaysShowPackages - name,
                )
            }
        },
        modifier = modifier,
        leading = {
            if (app.icon != null) {
                Image(app.icon, contentDescription = null, modifier = Modifier.size(36.dp))
            } else {
                StatusDot(Ink.Muted, Modifier.padding(14.dp))
            }
        },
    )
}
