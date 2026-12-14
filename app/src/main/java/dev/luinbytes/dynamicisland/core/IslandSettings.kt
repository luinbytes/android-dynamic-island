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
     * the exact middle. Off lets each side end where its own content does.
     */
    val balancedSides: Boolean = true,
    /** A subtle accent-coloured edge around the pill. Without it the edge is a plain hairline. */
    val accentGlow: Boolean = false,
    /**
     * Buttons and tracks take the phone's own Material You colours, so the Island matches the
     * system theme. Has an effect from Android 12; older phones always get the neutral greys.
     */
    val matchPhoneColours: Boolean = true,
    val reduceMotion: Boolean = false,

    // Behaviour
    val tapAction: IslandTapAction = IslandTapAction.EXPAND,
    val haptics: Boolean = true,
    /** Seconds before an expanded card collapses on its own. 0 keeps it open. */
    val autoCollapseSeconds: Int = 8,
    /** Seconds a message pop up stays. Shorter and longer kinds of pop up scale with it. */
    val popUpSeconds: Int = 6,
    val hideInLandscape: Boolean = true,
    val hideInFullscreen: Boolean = true,
    /** Accessibility layer only. */
    val showOnLockScreen: Boolean = true,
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
    val focusAlerts: Boolean = true,
    val timerSound: Boolean = true,
    /** Apps that may never appear in the Island. */
    val blockedPackages: Set<String> = emptySet(),
    /** Apps whose every ongoing notification is shown, beyond the automatic rules. */
    val alwaysShowPackages: Set<String> = emptySet(),
) {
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
            reduceMotion = p.getBoolean(Keys.REDUCE_MOTION, d.reduceMotion),
            tapAction = enumOr(p.getString(Keys.TAP_ACTION, null), d.tapAction),
            haptics = p.getBoolean(Keys.HAPTICS, d.haptics),
            autoCollapseSeconds = p.getInt(Keys.AUTO_COLLAPSE, d.autoCollapseSeconds),
            popUpSeconds = p.getInt(Keys.POP_UP_SECONDS, d.popUpSeconds),
            hideInLandscape = p.getBoolean(Keys.HIDE_LANDSCAPE, d.hideInLandscape),
            hideInFullscreen = p.getBoolean(Keys.HIDE_FULLSCREEN, d.hideInFullscreen),
            showOnLockScreen = p.getBoolean(Keys.LOCK_SCREEN, d.showOnLockScreen),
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
            focusAlerts = p.getBoolean(Keys.FOCUS, d.focusAlerts),
            timerSound = p.getBoolean(Keys.TIMER_SOUND, d.timerSound),
            blockedPackages = p.getStringSet(Keys.BLOCKED, emptySet())?.toSet().orEmpty(),
            alwaysShowPackages = p.getStringSet(Keys.ALWAYS_SHOW, emptySet())?.toSet().orEmpty(),
        ).sanitized()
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
            .putBoolean(Keys.REDUCE_MOTION, s.reduceMotion)
            .putString(Keys.TAP_ACTION, s.tapAction.name)
            .putBoolean(Keys.HAPTICS, s.haptics)
            .putInt(Keys.AUTO_COLLAPSE, s.autoCollapseSeconds)
            .putInt(Keys.POP_UP_SECONDS, s.popUpSeconds)
            .putBoolean(Keys.HIDE_LANDSCAPE, s.hideInLandscape)
            .putBoolean(Keys.HIDE_FULLSCREEN, s.hideInFullscreen)
            .putBoolean(Keys.LOCK_SCREEN, s.showOnLockScreen)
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
            .putBoolean(Keys.FOCUS, s.focusAlerts)
            .putBoolean(Keys.TIMER_SOUND, s.timerSound)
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
        const val GLOW = "subtle_glow"
        const val MATCH_PHONE_COLOURS = "match_phone_colours"
        const val REDUCE_MOTION = "reduce_motion"
        const val TAP_ACTION = "tap_action"
        const val HAPTICS = "haptics"
        const val AUTO_COLLAPSE = "auto_collapse_seconds"
        const val POP_UP_SECONDS = "pop_up_seconds"
        const val HIDE_LANDSCAPE = "hide_in_landscape"
        const val HIDE_FULLSCREEN = "hide_in_fullscreen"
        const val LOCK_SCREEN = "show_on_lock_screen"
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
        const val FOCUS = "focus_alerts"
        const val TIMER_SOUND = "timer_sound"
        const val BLOCKED = "blocked_packages"
        const val ALWAYS_SHOW = "always_show_packages"
    }
}
