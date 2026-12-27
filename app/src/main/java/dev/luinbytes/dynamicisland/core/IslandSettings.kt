package dev.luinbytes.dynamicisland.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Which window type draws the Island. */
enum class IslandLayer {
    /** Display over other apps. Sits under the status bar icons and cannot show on the lock screen. */
    OVERLAY,

    /** Accessibility overlay. Sits above the status bar and can show on the lock screen. */
    ACCESSIBILITY,
}

/** Where the Island sits relative to the camera cutout. */
enum class IslandPlacement {
    /** Wrap the cutout wherever it is; float under the top edge when there is none. */
    AUTO,

    /** Always centred at the top, ignoring an off-centre cutout. */
    CENTER,
}

enum class IslandTapAction {
    EXPAND,
    OPEN_APP,
}

/** What the Island does while an app hides the status bar, such as a video or a game. */
enum class FullscreenMode {
    /** Nothing shows. */
    HIDE,

    /** Only what cannot wait shows, such as a call. */
    IMPORTANT,

    /** Everything shows as usual. */
    SHOW,
}

/** What the Island does on a phone turned on its side. Tablets and unfolded foldables never count. */
enum class LandscapeMode {
    /** Nothing shows. */
    HIDE,

    /**
     * A slim upright capsule around a punch hole camera on the short edge: the icon on one side
     * of the camera, a ring or a dot on the other. Nothing shows on a phone without such a camera.
     */
    SLIM,

    /** The pill floats under the top edge, as on a phone with no camera there. */
    FULL;

    companion object {
        /** What the older "Hide in landscape" switch meant: on hid, off showed the floating pill. */
        fun fromOlderSwitch(hide: Boolean): LandscapeMode = if (hide) HIDE else FULL
    }
}

/**
 * How much the Island moves. The levels are in order: each one gives up everything the one
 * before it gives up, and more, so "at least this calm" is a comparison.
 */
enum class IslandMotion {
    /** Springs, blur, rolling digits and dancing bars. */
    FULL,

    /** Fades between states instead of stretching and bouncing. Bars rest, digits change in place. */
    REDUCED,

    /**
     * Reduced, and nothing on the pill moves on its own, to save battery: no glow, clocks read to
     * the minute ("5 min") and change once a minute, colours a little dimmer. An open card still
     * counts the seconds, because it is drawn only while it is open.
     */
    STILL;

    /** Fades instead of springs, no blur, no rolling, no bouncing bars. */
    val calm: Boolean get() = this >= REDUCED

    val still: Boolean get() = this == STILL

    companion object {
        /** What the older "Reduce motion" switch meant. */
        fun fromOlderSwitch(reduce: Boolean): IslandMotion = if (reduce) REDUCED else FULL
    }
}

/** How the battery of Island's own status bar is drawn. */
enum class BatteryStyle(/** It is nothing but its number, so it cannot go without it. */ val numberOnly: Boolean = false) {
    /** The number with the level as a thin bar under it. */
    LINE,

    /** The number, then a small battery filled as far as it is charged. */
    BESIDE,

    /** The number inside a ring that shows the level. */
    RING,

    /** A dark number on a badge in the battery's colour. */
    BADGE(numberOnly = true),

    /** "36%" in the battery's colour. */
    NUMBER(numberOnly = true),

    /** A battery with the number over its fill, as Island first drew it. */
    CLASSIC,
}

/**
 * Every user preference. Immutable; change it through [IslandSettingsStore.update].
 * Defaults are what a new install gets.
 */
data class IslandSettings(
    /** Master switch. */
    val enabled: Boolean = false,
    val layer: IslandLayer = IslandLayer.OVERLAY,
    val onboardingDone: Boolean = false,

    // Appearance
    val placement: IslandPlacement = IslandPlacement.AUTO,
    /** Fine adjustment in dp, added to the automatic position. */
    val offsetXDp: Int = 0,
    val offsetYDp: Int = 0,
    /** Multiplies the compact pill's width beyond the cutout. 0.8 to 1.4. */
    val widthScale: Float = 1f,
    /** Multiplies the compact pill's height. 0.8 to 1.4. */
    val heightScale: Float = 1f,
    /** Draw a resting black pill around the cutout when nothing is active. */
    val showIdlePill: Boolean = false,
    /**
     * Around a centred camera, both sides of the pill reach equally far, so the camera sits in
     * the exact middle. Off lets each side end where its own content does, with a little more
     * room on the shorter one.
     */
    val balancedSides: Boolean = true,
    /** A subtle accent-coloured edge around the pill. Without it the edge is a plain hairline. */
    val accentGlow: Boolean = false,
    /**
     * Buttons and tracks take the phone's own Material You colours, so the Island matches the
     * system theme. Has an effect from Android 12; older phones always get the neutral greys.
     */
    val matchPhoneColours: Boolean = true,
    /**
     * How much the Island moves, as the user chose it. A frame can be drawn calmer than this:
     * see [frameSettings].
     */
    val motion: IslandMotion = IslandMotion.FULL,
    /** The Island is still while Battery Saver is on, whatever [motion] says. */
    val stillWithBatterySaver: Boolean = false,
    /**
     * A side bubble comes out of the pill like a drop, and goes back the same way. Android 13
     * and newer; older phones and calm motion (Reduced or Still) always get the plain scale in.
     */
    val liquidMerge: Boolean = true,

    // Behaviour
    val tapAction: IslandTapAction = IslandTapAction.EXPAND,
    /**
     * With nothing live, a pull down or a hold on the camera opens a small card with the date,
     * the next event and the batteries. See [IslandSnapshot.glance].
     */
    val pullDownGlance: Boolean = true,
    val haptics: Boolean = true,
    /** Seconds before an expanded card collapses on its own. 0 keeps it open. */
    val autoCollapseSeconds: Int = 8,
    /** Seconds a message pop up stays. Shorter and longer kinds of pop up scale with it. */
    val popUpSeconds: Int = 6,
    /** New installs get [LandscapeMode.HIDE]; an install with the older on or off switch keeps its choice. */
    val landscapeMode: LandscapeMode = LandscapeMode.HIDE,
    /** New installs get [FullscreenMode.IMPORTANT]; an install with the older on or off switch keeps its choice. */
    val fullscreenMode: FullscreenMode = FullscreenMode.IMPORTANT,
    /** Accessibility layer only. */
    val showOnLockScreen: Boolean = true,
    /**
     * Island draws the clock, notification icons, battery and the rest of the status bar around
     * itself, in place of the phone's. Needs Shizuku, so off until the user asks for it.
     */
    val replaceStatusBar: Boolean = false,
    /** How the battery of Island's status bar is drawn. */
    val statusBarBatteryStyle: BatteryStyle = BatteryStyle.LINE,
    /** That battery has its percentage written in or beside it. A style that is only a number always has. */
    val statusBarBatteryNumber: Boolean = true,
    /** Island's status bar shows the apps with notifications beside its clock. */
    val statusBarApps: Boolean = true,
    /** The clock of Island's status bar counts seconds. */
    val statusBarSeconds: Boolean = false,
    /** The icons the user took off Island's status bar, by the name of their `BarItem`. */
    val statusBarHiddenIcons: Set<String> = emptySet(),
    /** Keeps the Island out of screenshots and screen recordings. */
    val hideFromCapture: Boolean = false,
    /** Runs a foreground service so aggressive battery managers do not stop the Island. */
    val persistentService: Boolean = false,

    // Sources
    val mediaEnabled: Boolean = true,
    val liveNotificationsEnabled: Boolean = true,
    val notificationAlertsEnabled: Boolean = true,
    val callsEnabled: Boolean = true,
    val chargingAlerts: Boolean = true,
    val chargingActivity: Boolean = false,
    val batteryAlerts: Boolean = true,
    val torchActivity: Boolean = true,
    val ringerAlerts: Boolean = true,
    val audioDeviceAlerts: Boolean = true,
    /**
     * The battery level on the pop up for headphones that connect. Needs the Nearby devices
     * permission, asked for only when this is switched on. Off unless the user asks for it.
     */
    val accessoryBattery: Boolean = false,
    /**
     * The screenshot shelf: a screenshot just taken, with Share, Edit and Delete. Needs the
     * photos permission, asked for only when this is switched on. Off until the user allows it.
     */
    val screenshotShelf: Boolean = false,
    val focusAlerts: Boolean = true,
    /** A running activity opens briefly when something important about it changes. */
    val alertingUpdates: Boolean = true,
    /** Alarms and clock timers that are going off, with the clock app's own buttons. */
    val alarmsEnabled: Boolean = true,
    /** Answer a message from its opened pop up, through the app's own reply button. */
    val quickReply: Boolean = true,
    /**
     * Ready answers on an opened message pop up, the phone's own suggestions included. On by
     * the owner's decision of 14 December 2026.
     */
    val suggestedReplies: Boolean = true,
    /** A message pop up that holds a one time code shows the code with a Copy button. */
    val copyCodes: Boolean = true,
    /**
     * Messages whose pop up went by without being opened, answered or swiped away stay on the
     * far side of the pill as a small stack of faces, until they are read or cleared.
     */
    val unreadStack: Boolean = true,
    /** A button on the music card that opens the phone's sound output switcher. */
    val mediaOutputButton: Boolean = true,
    /** A volume bar on the music card while playing on a TV or speaker. */
    val mediaCastVolume: Boolean = true,
    /** Like, shuffle and whatever other buttons the player itself offers. */
    val mediaExtraButtons: Boolean = true,
    /** When the track changes, the music pill widens for a moment to name the new one. */
    val mediaSongPeek: Boolean = true,
    val airplaneAlerts: Boolean = true,
    val batterySaverAlerts: Boolean = true,
    /** Wi-Fi and Bluetooth turning on or off. Off unless the user asks for it. */
    val connectivityAlerts: Boolean = false,
    /** Shows while Android's own screen recorder runs, with its Stop button. */
    val recordingActivity: Boolean = true,
    /**
     * The next calendar event, for the 15 minutes before it starts. Needs the Calendar
     * permission, asked for only when this is switched on. Off until the user allows it.
     */
    val nextUp: Boolean = false,
    /** Calendars the user left out of [nextUp], by the calendar provider's ID. Every other visible one counts. */
    val nextUpSkippedCalendars: Set<Long> = emptySet(),
    /** Apps that may never appear in the Island. */
    val blockedPackages: Set<String> = emptySet(),
    /** Apps whose every ongoing notification is shown, beyond the automatic rules. */
    val alwaysShowPackages: Set<String> = emptySet(),
) {
    /**
     * True when the Island steps aside whole while an app is fullscreen. "Important only" does
     * not: there the engine keeps out everything under a priority floor and the rest still shows.
     */
    val hideInFullscreen: Boolean get() = fullscreenMode == FullscreenMode.HIDE

    /**
     * True when nothing at all shows on a phone turned on its side. [LandscapeMode.SLIM] is not
     * that, although it too shows nothing on a phone without a punch hole on the short edge.
     */
    val hideInLandscape: Boolean get() = landscapeMode == LandscapeMode.HIDE

    fun isBlocked(packageName: String): Boolean = packageName in blockedPackages
}

/** Process-wide settings holder backed by app-private SharedPreferences. Main thread only. */
object IslandSettingsStore {
    private const val PREFS = "island_settings_v2"
    private const val LEGACY_PREFS = "island_settings_v1"

    private var prefs: SharedPreferences? = null
    private val listeners = LinkedHashSet<(IslandSettings, IslandSettings) -> Unit>()

    /** Observable by Compose. */
    var settings by mutableStateOf(IslandSettings())
        private set

    fun initialize(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        val known = store.contains(Keys.ENABLED)
        if (!known) IslandLog.log("settings", "no saved settings, starting from the previous version's or the defaults")
        settings = if (known) read(store) else migrate(context, store)
    }

    /** Applies [transform], persists the result and notifies listeners when something changed. */
    fun update(transform: (IslandSettings) -> IslandSettings) {
        val previous = settings
        val next = transform(previous).sanitized()
        if (next == previous) return
        settings = next
        prefs?.let { write(it, next) }
        listeners.toList().forEach { it(previous, next) }
    }

    /** Listener receives (previous, current). Returns a handle that removes it. */
    fun addListener(listener: (IslandSettings, IslandSettings) -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    /** Test hook: replace the in-memory settings without touching storage. */
    internal fun setForTest(value: IslandSettings) {
        settings = value.sanitized()
    }

    /** Test hook: forget the storage, so [initialize] reads again. */
    internal fun resetForTest() {
        prefs = null
        listeners.clear()
        settings = IslandSettings()
    }

    private fun IslandSettings.sanitized(): IslandSettings = copy(
        offsetXDp = offsetXDp.coerceIn(-200, 200),
        offsetYDp = offsetYDp.coerceIn(-40, 200),
        widthScale = widthScale.coerceIn(0.8f, 1.4f),
        heightScale = heightScale.coerceIn(0.8f, 1.4f),
        autoCollapseSeconds = autoCollapseSeconds.coerceIn(0, 60),
        popUpSeconds = popUpSeconds.coerceIn(2, 30),
    )

    private fun migrate(context: Context, store: SharedPreferences): IslandSettings {
        val legacy = context.applicationContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val d = IslandSettings()
        val migrated = IslandSettings(
            enabled = legacy.getBoolean("overlay_enabled", false),
            mediaEnabled = if (legacy.contains("media_enabled")) legacy.getBoolean("media_enabled", true) else true,
            chargingActivity = legacy.getBoolean("charging_source_enabled", false),
            torchActivity = if (legacy.contains("torch_source_enabled")) {
                legacy.getBoolean("torch_source_enabled", true)
            } else {
                true
            },
            onboardingDone = legacy.contains("overlay_enabled"),
            // The first version always hid in fullscreen apps. Someone coming from it keeps that.
            fullscreenMode = if (legacy.contains("overlay_enabled")) FullscreenMode.HIDE else d.fullscreenMode,
        )
        write(store, migrated)
        return migrated
    }

    private fun read(p: SharedPreferences): IslandSettings {
        val d = IslandSettings()
        return IslandSettings(
            enabled = p.getBoolean(Keys.ENABLED, d.enabled),
            layer = enumOr(p.getString(Keys.LAYER, null), d.layer),
            onboardingDone = p.getBoolean(Keys.ONBOARDING, d.onboardingDone),
            placement = enumOr(p.getString(Keys.PLACEMENT, null), d.placement),
            offsetXDp = p.getInt(Keys.OFFSET_X, d.offsetXDp),
            offsetYDp = p.getInt(Keys.OFFSET_Y, d.offsetYDp),
            widthScale = p.getFloat(Keys.WIDTH_SCALE, d.widthScale),
            heightScale = p.getFloat(Keys.HEIGHT_SCALE, d.heightScale),
            showIdlePill = p.getBoolean(Keys.IDLE_PILL, d.showIdlePill),
            balancedSides = p.getBoolean(Keys.BALANCED_SIDES, d.balancedSides),
            accentGlow = p.getBoolean(Keys.GLOW, d.accentGlow),
            matchPhoneColours = p.getBoolean(Keys.MATCH_PHONE_COLOURS, d.matchPhoneColours),
            motion = motion(p, d.motion),
            stillWithBatterySaver = p.getBoolean(Keys.STILL_WITH_BATTERY_SAVER, d.stillWithBatterySaver),
            liquidMerge = p.getBoolean(Keys.LIQUID_MERGE, d.liquidMerge),
            tapAction = enumOr(p.getString(Keys.TAP_ACTION, null), d.tapAction),
            pullDownGlance = p.getBoolean(Keys.PULL_DOWN_GLANCE, d.pullDownGlance),
            haptics = p.getBoolean(Keys.HAPTICS, d.haptics),
            autoCollapseSeconds = p.getInt(Keys.AUTO_COLLAPSE, d.autoCollapseSeconds),
            popUpSeconds = p.getInt(Keys.POP_UP_SECONDS, d.popUpSeconds),
            landscapeMode = landscapeMode(p, d.landscapeMode),
            fullscreenMode = fullscreenMode(p, d.fullscreenMode),
            showOnLockScreen = p.getBoolean(Keys.LOCK_SCREEN, d.showOnLockScreen),
            replaceStatusBar = p.getBoolean(Keys.REPLACE_STATUS_BAR, d.replaceStatusBar),
            statusBarBatteryStyle = enumOr(p.getString(Keys.STATUS_BAR_BATTERY_STYLE, null), d.statusBarBatteryStyle),
            statusBarBatteryNumber = p.getBoolean(Keys.STATUS_BAR_BATTERY_NUMBER, d.statusBarBatteryNumber),
            statusBarApps = p.getBoolean(Keys.STATUS_BAR_APPS, d.statusBarApps),
            statusBarSeconds = p.getBoolean(Keys.STATUS_BAR_SECONDS, d.statusBarSeconds),
            statusBarHiddenIcons = p.getStringSet(Keys.STATUS_BAR_HIDDEN_ICONS, emptySet())?.toSet().orEmpty(),
            hideFromCapture = p.getBoolean(Keys.HIDE_CAPTURE, d.hideFromCapture),
            persistentService = p.getBoolean(Keys.PERSISTENT, d.persistentService),
            mediaEnabled = p.getBoolean(Keys.MEDIA, d.mediaEnabled),
            liveNotificationsEnabled = p.getBoolean(Keys.LIVE_NOTIFICATIONS, d.liveNotificationsEnabled),
            notificationAlertsEnabled = p.getBoolean(Keys.NOTIFICATION_ALERTS, d.notificationAlertsEnabled),
            callsEnabled = p.getBoolean(Keys.CALLS, d.callsEnabled),
            chargingAlerts = p.getBoolean(Keys.CHARGING_ALERTS, d.chargingAlerts),
            chargingActivity = p.getBoolean(Keys.CHARGING_ACTIVITY, d.chargingActivity),
            batteryAlerts = p.getBoolean(Keys.BATTERY_ALERTS, d.batteryAlerts),
            torchActivity = p.getBoolean(Keys.TORCH, d.torchActivity),
            ringerAlerts = p.getBoolean(Keys.RINGER, d.ringerAlerts),
            audioDeviceAlerts = p.getBoolean(Keys.AUDIO_DEVICES, d.audioDeviceAlerts),
            accessoryBattery = p.getBoolean(Keys.ACCESSORY_BATTERY, d.accessoryBattery),
            screenshotShelf = p.getBoolean(Keys.SCREENSHOT_SHELF, d.screenshotShelf),
            focusAlerts = p.getBoolean(Keys.FOCUS, d.focusAlerts),
            alertingUpdates = p.getBoolean(Keys.ALERTING_UPDATES, d.alertingUpdates),
            alarmsEnabled = p.getBoolean(Keys.ALARMS, d.alarmsEnabled),
            quickReply = p.getBoolean(Keys.QUICK_REPLY, d.quickReply),
            suggestedReplies = p.getBoolean(Keys.SUGGESTED_REPLIES, d.suggestedReplies),
            copyCodes = p.getBoolean(Keys.COPY_CODES, d.copyCodes),
            unreadStack = p.getBoolean(Keys.UNREAD_STACK, d.unreadStack),
            mediaOutputButton = p.getBoolean(Keys.MEDIA_OUTPUT, d.mediaOutputButton),
            mediaCastVolume = p.getBoolean(Keys.MEDIA_CAST_VOLUME, d.mediaCastVolume),
            mediaExtraButtons = p.getBoolean(Keys.MEDIA_EXTRA_BUTTONS, d.mediaExtraButtons),
            mediaSongPeek = p.getBoolean(Keys.MEDIA_SONG_PEEK, d.mediaSongPeek),
            airplaneAlerts = p.getBoolean(Keys.AIRPLANE, d.airplaneAlerts),
            batterySaverAlerts = p.getBoolean(Keys.BATTERY_SAVER, d.batterySaverAlerts),
            connectivityAlerts = p.getBoolean(Keys.CONNECTIVITY, d.connectivityAlerts),
            recordingActivity = p.getBoolean(Keys.RECORDING, d.recordingActivity),
            nextUp = p.getBoolean(Keys.NEXT_UP, d.nextUp),
            nextUpSkippedCalendars = p.getStringSet(Keys.NEXT_UP_SKIPPED, emptySet()).orEmpty().mapNotNull(String::toLongOrNull).toSet(),
            blockedPackages = p.getStringSet(Keys.BLOCKED, emptySet())?.toSet().orEmpty(),
            alwaysShowPackages = p.getStringSet(Keys.ALWAYS_SHOW, emptySet())?.toSet().orEmpty(),
        ).sanitized()
    }

    /**
     * The fullscreen choice. An install from before the three way choice has only the old switch
     * stored: on meant hide and off meant show, and it keeps exactly that. Only an install with
     * neither gets the new default.
     */
    private fun fullscreenMode(p: SharedPreferences, fallback: FullscreenMode): FullscreenMode {
        if (p.contains(Keys.FULLSCREEN_MODE)) return enumOr(p.getString(Keys.FULLSCREEN_MODE, null), fallback)
        if (!p.contains(Keys.HIDE_FULLSCREEN)) return fallback
        val mode = if (p.getBoolean(Keys.HIDE_FULLSCREEN, true)) FullscreenMode.HIDE else FullscreenMode.SHOW
        IslandLog.log("settings", "fullscreen choice taken from the older switch: $mode")
        // Saved at once, so the older switch is read this one time only.
        p.edit().putString(Keys.FULLSCREEN_MODE, mode.name).apply()
        return mode
    }

    /**
     * The landscape choice. An install from before the three way choice has only the old switch
     * stored: on meant hide and off meant the floating pill, and it keeps exactly that.
     */
    private fun landscapeMode(p: SharedPreferences, fallback: LandscapeMode): LandscapeMode {
        if (p.contains(Keys.LANDSCAPE_MODE)) return enumOr(p.getString(Keys.LANDSCAPE_MODE, null), fallback)
        if (!p.contains(Keys.HIDE_LANDSCAPE)) return fallback
        val mode = LandscapeMode.fromOlderSwitch(p.getBoolean(Keys.HIDE_LANDSCAPE, true))
        IslandLog.log("settings", "landscape choice taken from the older switch: $mode")
        // Saved at once, so the older switch is read this one time only.
        p.edit().putString(Keys.LANDSCAPE_MODE, mode.name).apply()
        return mode
    }

    /**
     * The motion choice. An install from before it has only the "Reduce motion" switch stored:
     * on becomes Reduced and off becomes Full.
     */
    private fun motion(p: SharedPreferences, fallback: IslandMotion): IslandMotion {
        if (p.contains(Keys.MOTION)) return enumOr(p.getString(Keys.MOTION, null), fallback)
        if (!p.contains(Keys.REDUCE_MOTION)) return fallback
        val motion = IslandMotion.fromOlderSwitch(p.getBoolean(Keys.REDUCE_MOTION, false))
        IslandLog.log("settings", "motion choice taken from the older switch: $motion")
        // Saved at once, so the older switch is read this one time only.
        p.edit().putString(Keys.MOTION, motion.name).apply()
        return motion
    }

    private fun write(p: SharedPreferences, s: IslandSettings) {
        p.edit()
            .putBoolean(Keys.ENABLED, s.enabled)
            .putString(Keys.LAYER, s.layer.name)
            .putBoolean(Keys.ONBOARDING, s.onboardingDone)
            .putString(Keys.PLACEMENT, s.placement.name)
            .putInt(Keys.OFFSET_X, s.offsetXDp)
            .putInt(Keys.OFFSET_Y, s.offsetYDp)
            .putFloat(Keys.WIDTH_SCALE, s.widthScale)
            .putFloat(Keys.HEIGHT_SCALE, s.heightScale)
            .putBoolean(Keys.IDLE_PILL, s.showIdlePill)
            .putBoolean(Keys.BALANCED_SIDES, s.balancedSides)
            .putBoolean(Keys.GLOW, s.accentGlow)
            .putBoolean(Keys.MATCH_PHONE_COLOURS, s.matchPhoneColours)
            .putString(Keys.MOTION, s.motion.name)
            .putBoolean(Keys.STILL_WITH_BATTERY_SAVER, s.stillWithBatterySaver)
            .putBoolean(Keys.LIQUID_MERGE, s.liquidMerge)
            .putString(Keys.TAP_ACTION, s.tapAction.name)
            .putBoolean(Keys.PULL_DOWN_GLANCE, s.pullDownGlance)
            .putBoolean(Keys.HAPTICS, s.haptics)
            .putInt(Keys.AUTO_COLLAPSE, s.autoCollapseSeconds)
            .putInt(Keys.POP_UP_SECONDS, s.popUpSeconds)
            .putString(Keys.LANDSCAPE_MODE, s.landscapeMode.name)
            .putString(Keys.FULLSCREEN_MODE, s.fullscreenMode.name)
            .putBoolean(Keys.LOCK_SCREEN, s.showOnLockScreen)
            .putBoolean(Keys.REPLACE_STATUS_BAR, s.replaceStatusBar)
            .putString(Keys.STATUS_BAR_BATTERY_STYLE, s.statusBarBatteryStyle.name)
            .putBoolean(Keys.STATUS_BAR_BATTERY_NUMBER, s.statusBarBatteryNumber)
            .putBoolean(Keys.STATUS_BAR_APPS, s.statusBarApps)
            .putBoolean(Keys.STATUS_BAR_SECONDS, s.statusBarSeconds)
            .putStringSet(Keys.STATUS_BAR_HIDDEN_ICONS, s.statusBarHiddenIcons)
            .putBoolean(Keys.HIDE_CAPTURE, s.hideFromCapture)
            .putBoolean(Keys.PERSISTENT, s.persistentService)
            .putBoolean(Keys.MEDIA, s.mediaEnabled)
            .putBoolean(Keys.LIVE_NOTIFICATIONS, s.liveNotificationsEnabled)
            .putBoolean(Keys.NOTIFICATION_ALERTS, s.notificationAlertsEnabled)
            .putBoolean(Keys.CALLS, s.callsEnabled)
            .putBoolean(Keys.CHARGING_ALERTS, s.chargingAlerts)
            .putBoolean(Keys.CHARGING_ACTIVITY, s.chargingActivity)
            .putBoolean(Keys.BATTERY_ALERTS, s.batteryAlerts)
            .putBoolean(Keys.TORCH, s.torchActivity)
            .putBoolean(Keys.RINGER, s.ringerAlerts)
            .putBoolean(Keys.AUDIO_DEVICES, s.audioDeviceAlerts)
            .putBoolean(Keys.ACCESSORY_BATTERY, s.accessoryBattery)
            .putBoolean(Keys.SCREENSHOT_SHELF, s.screenshotShelf)
            .putBoolean(Keys.FOCUS, s.focusAlerts)
            .putBoolean(Keys.ALERTING_UPDATES, s.alertingUpdates)
            .putBoolean(Keys.ALARMS, s.alarmsEnabled)
            .putBoolean(Keys.QUICK_REPLY, s.quickReply)
            .putBoolean(Keys.SUGGESTED_REPLIES, s.suggestedReplies)
            .putBoolean(Keys.COPY_CODES, s.copyCodes)
            .putBoolean(Keys.UNREAD_STACK, s.unreadStack)
            .putBoolean(Keys.MEDIA_OUTPUT, s.mediaOutputButton)
            .putBoolean(Keys.MEDIA_CAST_VOLUME, s.mediaCastVolume)
            .putBoolean(Keys.MEDIA_EXTRA_BUTTONS, s.mediaExtraButtons)
            .putBoolean(Keys.MEDIA_SONG_PEEK, s.mediaSongPeek)
            .putBoolean(Keys.AIRPLANE, s.airplaneAlerts)
            .putBoolean(Keys.BATTERY_SAVER, s.batterySaverAlerts)
            .putBoolean(Keys.CONNECTIVITY, s.connectivityAlerts)
            .putBoolean(Keys.RECORDING, s.recordingActivity)
            .putBoolean(Keys.NEXT_UP, s.nextUp)
            .putStringSet(Keys.NEXT_UP_SKIPPED, s.nextUpSkippedCalendars.map(Long::toString).toSet())
            .putStringSet(Keys.BLOCKED, s.blockedPackages)
            .putStringSet(Keys.ALWAYS_SHOW, s.alwaysShowPackages)
            .apply()
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    private object Keys {
        const val ENABLED = "enabled"
        const val LAYER = "layer"
        const val ONBOARDING = "onboarding_done"
        const val PLACEMENT = "placement"
        const val OFFSET_X = "offset_x_dp"
        const val OFFSET_Y = "offset_y_dp"
        const val WIDTH_SCALE = "width_scale"
        const val HEIGHT_SCALE = "height_scale"
        const val IDLE_PILL = "idle_pill"
        // Not "accent_glow": that key holds the old default of on for every earlier install, and
        // the glow is now something to opt in to.
        const val BALANCED_SIDES = "balanced_sides"
        const val LIQUID_MERGE = "liquid_merge"
        const val GLOW = "subtle_glow"
        const val MATCH_PHONE_COLOURS = "match_phone_colours"
        // The on or off switch from before the motion choice. Read once, never written again.
        const val REDUCE_MOTION = "reduce_motion"
        const val MOTION = "motion"
        const val STILL_WITH_BATTERY_SAVER = "still_with_battery_saver"
        const val TAP_ACTION = "tap_action"
        const val PULL_DOWN_GLANCE = "pull_down_glance"
        const val HAPTICS = "haptics"
        const val AUTO_COLLAPSE = "auto_collapse_seconds"
        const val POP_UP_SECONDS = "pop_up_seconds"
        // The on or off switch from before the three way choice. Read once, never written again.
        const val HIDE_LANDSCAPE = "hide_in_landscape"
        const val LANDSCAPE_MODE = "landscape_mode"
        // The on or off switch from before the three way choice. Read once, never written again.
        const val HIDE_FULLSCREEN = "hide_in_fullscreen"
        const val FULLSCREEN_MODE = "fullscreen_mode"
        const val LOCK_SCREEN = "show_on_lock_screen"
        const val REPLACE_STATUS_BAR = "replace_status_bar"
        const val STATUS_BAR_BATTERY_STYLE = "status_bar_battery_style"
        const val STATUS_BAR_BATTERY_NUMBER = "status_bar_battery_number"
        const val STATUS_BAR_APPS = "status_bar_apps"
        const val STATUS_BAR_SECONDS = "status_bar_seconds"
        const val STATUS_BAR_HIDDEN_ICONS = "status_bar_hidden_icons"
        const val HIDE_CAPTURE = "hide_from_capture"
        const val PERSISTENT = "persistent_service"
        const val MEDIA = "media"
        const val LIVE_NOTIFICATIONS = "live_notifications"
        const val NOTIFICATION_ALERTS = "notification_alerts"
        const val CALLS = "calls"
        const val CHARGING_ALERTS = "charging_alerts"
        const val CHARGING_ACTIVITY = "charging_activity"
        const val BATTERY_ALERTS = "battery_alerts"
        const val TORCH = "torch_activity"
        const val RINGER = "ringer_alerts"
        const val AUDIO_DEVICES = "audio_device_alerts"
        const val ACCESSORY_BATTERY = "accessory_battery"
        const val SCREENSHOT_SHELF = "screenshot_shelf"
        const val FOCUS = "focus_alerts"
        const val ALERTING_UPDATES = "alerting_updates"
        const val ALARMS = "clock_alarms"
        const val QUICK_REPLY = "quick_reply"
        const val SUGGESTED_REPLIES = "suggested_replies"
        const val COPY_CODES = "copy_codes"
        const val UNREAD_STACK = "unread_stack"
        const val MEDIA_OUTPUT = "media_output"
        const val MEDIA_CAST_VOLUME = "media_cast_volume"
        const val MEDIA_EXTRA_BUTTONS = "media_extra_buttons"
        const val MEDIA_SONG_PEEK = "media_song_peek"
        const val AIRPLANE = "airplane_alerts"
        const val BATTERY_SAVER = "battery_saver_alerts"
        const val CONNECTIVITY = "connectivity_alerts"
        const val RECORDING = "recording_activity"
        const val NEXT_UP = "next_up"
        const val NEXT_UP_SKIPPED = "next_up_skipped_calendars"
        const val BLOCKED = "blocked_packages"
        const val ALWAYS_SHOW = "always_show_packages"
    }
}
