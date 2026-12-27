package dev.luinbytes.dynamicisland.ui.app

import androidx.annotation.DrawableRes
import dev.luinbytes.dynamicisland.R
import dev.luinbytes.dynamicisland.core.FullscreenMode
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.IslandPlacement
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandTapAction
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.sources.ScreenshotSource
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import kotlin.math.roundToInt

/** Where a page is listed: under one of the two headings of the Settings tab, or on the Setup tab. */
enum class PageGroup(val title: String) {
    PILL("The pill"),
    SHOWS("What it shows"),
    HELP("Help"),
}

/** One short page of settings, opened from a list. */
enum class SettingsPage(val title: String, val group: PageGroup, @param:DrawableRes val icon: Int) {
    POSITION("Size and position", PageGroup.PILL, R.drawable.ic_page_size),
    COLOUR("Colour and motion", PageGroup.PILL, R.drawable.ic_page_colour),
    STATUS_BAR("Status bar", PageGroup.PILL, R.drawable.ic_page_status_bar),
    TOUCH("Touch", PageGroup.PILL, R.drawable.ic_page_touch),
    VISIBILITY("When it shows", PageGroup.PILL, R.drawable.ic_page_visible),
    MUSIC("Music", PageGroup.SHOWS, R.drawable.ic_page_music),
    MESSAGES("Messages and pop ups", PageGroup.SHOWS, R.drawable.ic_page_messages),
    LIVE("Live activities and calls", PageGroup.SHOWS, R.drawable.ic_page_live),
    PHONE("Phone alerts", PageGroup.SHOWS, R.drawable.ic_page_phone),
    CALENDAR("Calendar", PageGroup.SHOWS, R.drawable.ic_page_calendar),
    APPS("Apps", PageGroup.SHOWS, R.drawable.ic_page_apps),
    DIAGNOSTICS("Diagnostics", PageGroup.HELP, R.drawable.ic_page_diagnostics),
    ABOUT("About and privacy", PageGroup.HELP, R.drawable.ic_page_about),
    ;

    /** The page's line in the list: how it is set now, so that a look at the list is often enough. */
    fun summary(settings: IslandSettings): String = when (this) {
        POSITION -> (if (settings.placement == IslandPlacement.AUTO) "Around the camera" else "Centred") +
            ", ${(settings.widthScale * 100f).roundToInt()}% wide"
        COLOUR -> when (settings.motion) {
            IslandMotion.FULL -> "Full motion"
            IslandMotion.REDUCED -> "Reduced motion"
            IslandMotion.STILL -> "Still"
        } + if (settings.matchPhoneColours) ", phone colours" else ""
        STATUS_BAR -> if (settings.replaceStatusBar) "In the pill" else "The phone's own"
        TOUCH -> if (settings.tapAction == IslandTapAction.EXPAND) "A tap opens the card" else "A tap opens the app"
        VISIBILITY -> when (settings.landscapeMode) {
            LandscapeMode.HIDE -> "Hidden sideways"
            LandscapeMode.SLIM -> "Slim sideways"
            LandscapeMode.FULL -> "Full sideways"
        } + when (settings.fullscreenMode) {
            FullscreenMode.HIDE -> ", hidden in fullscreen"
            FullscreenMode.IMPORTANT -> ", less in fullscreen"
            FullscreenMode.SHOW -> ", shown in fullscreen"
        }
        MUSIC -> onOff(settings.mediaEnabled)
        MESSAGES -> if (settings.notificationAlertsEnabled) "On, for ${settings.popUpSeconds} s" else "Off"
        LIVE -> listOfNotNull(
            "activities".takeIf { settings.liveNotificationsEnabled },
            "calls".takeIf { settings.callsEnabled },
            "alarms".takeIf { settings.alarmsEnabled },
        ).joinToString(", ").replaceFirstChar(Char::uppercase).ifEmpty { "Off" }
        PHONE -> {
            val popUps = with(settings) {
                listOf(
                    chargingAlerts, batteryAlerts, batterySaverAlerts, ringerAlerts,
                    audioDeviceAlerts, focusAlerts, airplaneAlerts, connectivityAlerts,
                ).count { it }
            }
            val stays = with(settings) { listOf(chargingActivity, torchActivity, recordingActivity).count { it } }
            "$popUps pop ups, $stays that stay"
        }
        CALENDAR -> if (settings.nextUp) "Next up is on" else "Off"
        APPS -> when (val own = (settings.blockedPackages + settings.alwaysShowPackages).size) {
            0 -> "Island decides for each"
            1 -> "1 app has its own rule"
            else -> "$own apps have their own rule"
        }
        DIAGNOSTICS -> "Status and debug report"
        ABOUT -> "What stays on your phone"
    }
}

/**
 * Everything the user can change, by the name it has on its page. The rows take their titles from
 * here, so search finds a setting by exactly what the page calls it.
 *
 * @property page where it is, or null for the Setup tab itself
 * @property words what else someone might call it
 */
enum class Setting(val title: String, val page: SettingsPage?, val words: String = "") {
    PLACEMENT("Where it sits", SettingsPage.POSITION, "placement auto centre center camera cutout"),
    WIDTH("Width", SettingsPage.POSITION, "size wide narrow scale"),
    HEIGHT("Height", SettingsPage.POSITION, "size tall short scale"),
    MOVE_SIDEWAYS("Move sideways", SettingsPage.POSITION, "position offset left right"),
    MOVE_DOWN("Move up or down", SettingsPage.POSITION, "position offset"),
    BALANCED_SIDES("Balanced sides", SettingsPage.POSITION, "symmetry even middle"),
    RESTING_PILL("Resting pill", SettingsPage.POSITION, "idle always show nothing"),

    PHONE_COLOURS("Match phone colours", SettingsPage.COLOUR, "color theme wallpaper material you"),
    ACCENT_GLOW("Accent glow", SettingsPage.COLOUR, "color edge border"),
    MOTION("Motion", SettingsPage.COLOUR, "animation reduce still full"),
    STILL_WITH_SAVER("Still with Battery Saver", SettingsPage.COLOUR, "animation motion"),
    LIQUID_BUBBLES("Liquid bubbles", SettingsPage.COLOUR, "animation drop merge"),

    REPLACE_STATUS_BAR("Replace the status bar", SettingsPage.STATUS_BAR, "shizuku clock signal wifi"),
    BATTERY_STYLE("Battery style", SettingsPage.STATUS_BAR, "ring badge line number icon classic look"),
    BATTERY_PERCENTAGE("Battery percentage", SettingsPage.STATUS_BAR, "number"),
    NOTIFICATION_ICONS("Notification icons", SettingsPage.STATUS_BAR, "apps clock"),
    CLOCK_SECONDS("Seconds on the clock", SettingsPage.STATUS_BAR, "time"),
    STATUS_ICONS("Icons to show", SettingsPage.STATUS_BAR, "alarm bluetooth vpn hotspot 5g data saver vibrate do not disturb"),

    TAP("When you tap the Island", SettingsPage.TOUCH, "press open expand card app"),
    CLOSE_CARD("Close an open card after", SettingsPage.TOUCH, "collapse time seconds never"),
    GLANCE("Pull down for a glance", SettingsPage.TOUCH, "date swipe hold"),
    HAPTICS("Haptics", SettingsPage.TOUCH, "vibrate vibration feel"),

    LANDSCAPE("Phone turned sideways", SettingsPage.VISIBILITY, "landscape rotate slim hide"),
    FULLSCREEN("Fullscreen apps", SettingsPage.VISIBILITY, "video game hide important"),
    LOCK_SCREEN("Show on lock screen", SettingsPage.VISIBILITY, "locked private"),
    HIDE_FROM_CAPTURE("Hide from screenshots and recordings", SettingsPage.VISIBILITY, "capture"),

    MUSIC("Music and media", SettingsPage.MUSIC, "player song spotify"),
    SONG_PEEK("Peek at new songs", SettingsPage.MUSIC, "track change"),
    MUSIC_CARD("On the music card", SettingsPage.MUSIC),
    PLAYER_BUTTONS("Player buttons", SettingsPage.MUSIC, "like shuffle extra"),
    SOUND_OUTPUT("Sound output", SettingsPage.MUSIC, "speaker headphones switcher"),
    CAST_VOLUME("Volume when casting", SettingsPage.MUSIC, "tv speaker"),

    POP_UPS("Pop ups", SettingsPage.MESSAGES, "notifications banner alerts"),
    POP_UP_TIME("Keep pop ups for", SettingsPage.MESSAGES, "time seconds duration length"),
    MESSAGE_EXTRAS("On a message you open", SettingsPage.MESSAGES),
    QUICK_REPLY("Reply", SettingsPage.MESSAGES, "answer message"),
    SUGGESTED_REPLIES("Suggested replies", SettingsPage.MESSAGES, "smart answers"),
    COPY_CODES("Copy codes", SettingsPage.MESSAGES, "otp verification sign in"),
    UNREAD("Keep unread messages", SettingsPage.MESSAGES, "stack faces"),

    LIVE_ACTIVITIES("Live activities", SettingsPage.LIVE, "navigation maps downloads rides deliveries ongoing"),
    IMPORTANT_UPDATES("Open on important updates", SettingsPage.LIVE, "navigation turn stage"),
    CALLS("Calls", SettingsPage.LIVE, "phone ringing hang up"),
    ALARMS("Alarms and timers going off", SettingsPage.LIVE, "clock snooze stop"),

    PHONE_POP_UPS("Pop up when this changes", SettingsPage.PHONE),
    CHARGING("Charging", SettingsPage.PHONE, "battery plug cable pop up"),
    LOW_BATTERY("Low battery", SettingsPage.PHONE, "warning"),
    BATTERY_SAVER("Battery Saver", SettingsPage.PHONE),
    RINGER("Ring and silent", SettingsPage.PHONE, "ringer vibrate mute"),
    AUDIO_DEVICES("Headphones and speakers", SettingsPage.PHONE, "bluetooth audio connect"),
    FOCUS("Do Not Disturb and modes", SettingsPage.PHONE, "dnd focus bedtime"),
    AIRPLANE("Airplane mode", SettingsPage.PHONE, "flight"),
    CONNECTIVITY("Wi-Fi and Bluetooth", SettingsPage.PHONE, "wifi network"),
    PHONE_STAYS("Stay in the Island while on", SettingsPage.PHONE, "keep charging visible"),
    FLASHLIGHT("Flashlight", SettingsPage.PHONE, "torch light"),
    RECORDING("Screen recording", SettingsPage.PHONE, "recorder stop"),
    HEADPHONE_BATTERY("Show headphone battery", SettingsPage.PHONE, "earbuds level bluetooth"),
    SCREENSHOTS("Screenshots", SettingsPage.PHONE, "photos share edit delete shelf"),

    NEXT_UP("Next up", SettingsPage.CALENDAR, "calendar event meeting join"),
    CALENDARS("Calendars that count", SettingsPage.CALENDAR, "account"),

    APP_RULES("Which apps may show", SettingsPage.APPS, "block always never automatic notifications"),

    LAYER("How Island is drawn", null, "standard system layer accessibility overlay"),
    PERMISSIONS("Permissions", null, "access allow notification calendar photos overlay"),
    BATTERY_OPTIMISATION("Battery optimisation", null, "stops vanishes killed background"),
    KEEP_RUNNING("Keep running in the background", null, "service stops vanishes killed"),
    DEBUG_REPORT("Share debug report", SettingsPage.DIAGNOSTICS, "log problem bug help"),
    ;

    /** Where a search result says the setting is. */
    val where: String get() = page?.title ?: "Setup"

    /** False while its page leaves it out: this Android cannot do it, or what it belongs to is off. */
    fun offered(settings: IslandSettings): Boolean = when (this) {
        BATTERY_STYLE, BATTERY_PERCENTAGE, NOTIFICATION_ICONS, CLOCK_SECONDS, STATUS_ICONS -> settings.replaceStatusBar
        HEADPHONE_BATTERY -> AccessoryBattery.supported
        SCREENSHOTS -> ScreenshotSource.supported
        CALENDARS -> settings.nextUp
        else -> true
    }
}

/**
 * The settings [query] may mean: every word of it starts a word of the title, the page's title or
 * the other names. Those whose title matches come first, then the order of the pages.
 */
internal fun findSettings(query: String, settings: IslandSettings): List<Setting> {
    val asked = query.words()
    if (asked.isEmpty()) return emptyList()
    fun matches(text: String): Boolean {
        val words = text.words()
        return asked.all { part -> words.any { it.startsWith(part) } }
    }
    return Setting.entries
        .filter { it.offered(settings) && matches("${it.title} ${it.where} ${it.words}") }
        .sortedBy { if (matches(it.title)) 0 else 1 }
}

/** Lower case words, with "Wi-Fi" as "wifi", so that either way of typing it finds it. */
private fun String.words(): List<String> =
    lowercase().replace("-", "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

internal fun onOff(on: Boolean) = if (on) "On" else "Off"
