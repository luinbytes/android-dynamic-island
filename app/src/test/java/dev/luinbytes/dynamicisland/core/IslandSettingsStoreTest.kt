package dev.luinbytes.dynamicisland.core

import android.app.Application
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings as they are saved and read back, and what an older install finds after an update. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IslandSettingsStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun prefs() = context.getSharedPreferences("island_settings_v2", Context.MODE_PRIVATE)
    private fun legacy() = context.getSharedPreferences("island_settings_v1", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        IslandSettingsStore.resetForTest()
        IslandLog.clear()
    }

    @After
    fun tearDown() {
        IslandSettingsStore.resetForTest()
        IslandLog.clear()
    }

    private fun load(): IslandSettings {
        IslandSettingsStore.resetForTest()
        IslandSettingsStore.initialize(context)
        return IslandSettingsStore.settings
    }

    @Test
    fun aNewInstallGetsTheDefaults() {
        val settings = load()

        assertEquals(IslandSettings(), settings)
        assertEquals(FullscreenMode.IMPORTANT, settings.fullscreenMode)
        assertTrue(settings.alertingUpdates)
        assertTrue(settings.alarmsEnabled)
        assertTrue(settings.quickReply)
        assertTrue(settings.suggestedReplies)
        assertTrue(settings.copyCodes)
        assertTrue(settings.unreadStack)
        assertTrue(settings.mediaOutputButton)
        assertTrue(settings.mediaCastVolume)
        assertTrue(settings.mediaExtraButtons)
        assertTrue(settings.mediaSongPeek)
        assertTrue(settings.pullDownGlance)
        assertTrue(settings.airplaneAlerts)
        assertTrue(settings.batterySaverAlerts)
        assertTrue(settings.recordingActivity)
        // The weakest of the phone's own pop ups waits to be asked for.
        assertFalse(settings.connectivityAlerts)
        // It takes the phone's own icons away and needs Shizuku.
        assertFalse(settings.replaceStatusBar)
    }

    @Test
    fun everyNewSettingIsSavedAndReadBack() {
        load()
        val changed = IslandSettings(
            enabled = true,
            fullscreenMode = FullscreenMode.SHOW,
            alertingUpdates = false,
            alarmsEnabled = false,
            quickReply = false,
            suggestedReplies = false,
            copyCodes = false,
            unreadStack = false,
            mediaOutputButton = false,
            mediaCastVolume = false,
            mediaExtraButtons = false,
            mediaSongPeek = false,
            pullDownGlance = false,
            airplaneAlerts = false,
            batterySaverAlerts = false,
            connectivityAlerts = true,
            recordingActivity = false,
            replaceStatusBar = true,
            statusBarBatteryStyle = BatteryStyle.RING,
            statusBarBatteryNumber = false,
            statusBarApps = false,
            statusBarSeconds = true,
            statusBarHiddenIcons = setOf("ALARM", "VPN"),
        )
        IslandSettingsStore.update { changed }

        assertEquals(changed, load())
        for (mode in FullscreenMode.entries) {
            IslandSettingsStore.update { it.copy(fullscreenMode = mode) }
            assertEquals(mode, load().fullscreenMode)
        }
    }

    @Test
    fun anInstallWithTheOlderFullscreenSwitchKeepsItsChoice() {
        // What the version before wrote: every key it knew, and none of the new ones.
        prefs().edit().putBoolean("enabled", true).putBoolean("hide_in_fullscreen", true).commit()
        assertEquals(FullscreenMode.HIDE, load().fullscreenMode)
        assertTrue(IslandSettingsStore.settings.hideInFullscreen)
        assertTrue(IslandLog.lines().joinToString("\n").contains("fullscreen choice taken from the older switch: HIDE"))
        // Taken over once: the choice now stands on its own key.
        assertEquals("HIDE", prefs().getString("fullscreen_mode", null))

        prefs().edit().clear().putBoolean("enabled", true).putBoolean("hide_in_fullscreen", false).commit()
        assertEquals(FullscreenMode.SHOW, load().fullscreenMode)
        assertFalse(IslandSettingsStore.settings.hideInFullscreen)

        // The new settings it never had come up at their defaults.
        val d = IslandSettings()
        assertEquals(d.alertingUpdates, IslandSettingsStore.settings.alertingUpdates)
        assertEquals(d.connectivityAlerts, IslandSettingsStore.settings.connectivityAlerts)
        assertEquals(d.suggestedReplies, IslandSettingsStore.settings.suggestedReplies)
    }

    @Test
    fun aLaterChoiceWinsOverTheOlderSwitch() {
        prefs().edit().putBoolean("enabled", true).putBoolean("hide_in_fullscreen", true).commit()
        load()
        IslandSettingsStore.update { it.copy(fullscreenMode = FullscreenMode.IMPORTANT) }

        // The older key is still on disk and says hide. It is not asked again.
        assertTrue(prefs().getBoolean("hide_in_fullscreen", false))
        assertEquals(FullscreenMode.IMPORTANT, load().fullscreenMode)
    }

    @Test
    fun aSavedInstallWithNeitherKeyGetsTheNewDefault() {
        prefs().edit().putBoolean("enabled", true).commit()
        assertEquals(FullscreenMode.IMPORTANT, load().fullscreenMode)
    }

    @Test
    fun anInstallFromBeforeTheBatteryStylesGetsTheLineAndKeepsItsNumberChoice() {
        prefs().edit().putBoolean("enabled", true).putBoolean("replace_status_bar", true).putBoolean("status_bar_battery_number", false).commit()
        assertEquals(BatteryStyle.LINE, load().statusBarBatteryStyle)
        assertFalse(IslandSettingsStore.settings.statusBarBatteryNumber)
        for (style in BatteryStyle.entries) {
            IslandSettingsStore.update { it.copy(statusBarBatteryStyle = style) }
            assertEquals(style, load().statusBarBatteryStyle)
        }
    }

    @Test
    fun anUnknownStoredModeFallsBackToTheDefault() {
        prefs().edit().putBoolean("enabled", true).putString("fullscreen_mode", "SOMETHING").commit()
        assertEquals(FullscreenMode.IMPORTANT, load().fullscreenMode)
    }

    @Test
    fun someoneComingFromTheFirstVersionKeepsHidingInFullscreen() {
        legacy().edit().putBoolean("overlay_enabled", true).commit()
        val settings = load()
        assertTrue(settings.enabled)
        assertEquals(FullscreenMode.HIDE, settings.fullscreenMode)
        assertEquals("HIDE", prefs().getString("fullscreen_mode", null))
    }

    @Test
    fun onlyHideTakesTheWholeIslandAwayInFullscreen() {
        // The rule changed here, as its old name said it would. This pinned "Important only
        // hides like before" until the engine could filter by importance. It can now, so that
        // mode no longer hides the whole Island.
        assertTrue(IslandSettings(fullscreenMode = FullscreenMode.HIDE).hideInFullscreen)
        assertFalse(IslandSettings(fullscreenMode = FullscreenMode.IMPORTANT).hideInFullscreen)
        assertFalse(IslandSettings(fullscreenMode = FullscreenMode.SHOW).hideInFullscreen)
    }

    @Test
    fun theLogNamesANewSettingWhenItChanges() {
        val before = IslandSettings()
        val after = before.copy(fullscreenMode = FullscreenMode.SHOW, connectivityAlerts = true, quickReply = false)

        val change = IslandLog.describeChange(before, after)

        assertTrue(change, change.contains("fullscreenMode IMPORTANT to SHOW"))
        assertTrue(change, change.contains("connectivityAlerts false to true"))
        assertTrue(change, change.contains("quickReply true to false"))
        val all = IslandLog.describe(after)
        for (name in listOf(
            "fullscreenMode=SHOW", "alertingUpdates=", "alarmsEnabled=", "quickReply=", "suggestedReplies=", "copyCodes=", "unreadStack=", "mediaOutputButton=",
            "mediaCastVolume=", "mediaExtraButtons=", "mediaSongPeek=", "pullDownGlance=", "airplaneAlerts=", "batterySaverAlerts=", "connectivityAlerts=", "recordingActivity=",
        )) {
            assertTrue("$name in $all", all.contains(name))
        }
    }

    @Test
    fun nextUpIsOffUntilAskedForAndTheCalendarsLeftOutAreSavedAsACount() {
        // It needs the Calendar permission, so nobody gets it without switching it on.
        assertFalse(load().nextUp)
        assertTrue(load().nextUpSkippedCalendars.isEmpty())

        IslandSettingsStore.update { it.copy(nextUp = true, nextUpSkippedCalendars = setOf(3L, 12L)) }
        val loaded = load()
        assertTrue(loaded.nextUp)
        assertEquals(setOf(3L, 12L), loaded.nextUpSkippedCalendars)
        assertTrue(IslandLog.describeChange(IslandSettings(), loaded).contains("nextUpSkippedCalendars 0 calendars to 2 calendars"))
        assertTrue(IslandLog.describe(loaded).contains("nextUpSkippedCalendars=2 calendars"))
    }

    @Test
    fun theAccessoryBatteryIsOffUntilAskedForAndIsSavedAndReadBack() {
        // It needs a permission of its own, so nobody gets it without switching it on.
        assertFalse(load().accessoryBattery)
        assertFalse(prefs().getBoolean("accessory_battery", false))

        IslandSettingsStore.update { it.copy(accessoryBattery = true) }
        assertTrue(load().accessoryBattery)
        assertTrue(prefs().getBoolean("accessory_battery", false))
        assertTrue(IslandLog.describeChange(IslandSettings(), IslandSettings(accessoryBattery = true)).contains("accessoryBattery false to true"))
    }

    @Test
    fun landscapeHidesOnANewInstallAndEveryChoiceIsSavedAndReadBack() {
        assertEquals(LandscapeMode.HIDE, load().landscapeMode)
        assertTrue(IslandSettingsStore.settings.hideInLandscape)
        for (mode in LandscapeMode.entries) {
            IslandSettingsStore.update { it.copy(landscapeMode = mode) }
            assertEquals(mode, load().landscapeMode)
            assertEquals(mode == LandscapeMode.HIDE, IslandSettingsStore.settings.hideInLandscape)
            assertEquals(mode.name, prefs().getString("landscape_mode", null))
        }
    }

    @Test
    fun anInstallWithTheOlderLandscapeSwitchKeepsItsChoice() {
        // On meant hide.
        prefs().edit().putBoolean("enabled", true).putBoolean("hide_in_landscape", true).commit()
        assertEquals(LandscapeMode.HIDE, load().landscapeMode)
        assertTrue(IslandLog.lines().joinToString("\n").contains("landscape choice taken from the older switch: HIDE"))
        assertEquals("HIDE", prefs().getString("landscape_mode", null))

        // Off meant the floating pill, never the new capsule.
        prefs().edit().clear().putBoolean("enabled", true).putBoolean("hide_in_landscape", false).commit()
        assertEquals(LandscapeMode.FULL, load().landscapeMode)
        assertFalse(IslandSettingsStore.settings.hideInLandscape)
        assertEquals("FULL", prefs().getString("landscape_mode", null))
    }

    @Test
    fun aLaterLandscapeChoiceWinsOverTheOlderSwitch() {
        prefs().edit().putBoolean("enabled", true).putBoolean("hide_in_landscape", false).commit()
        load()
        IslandSettingsStore.update { it.copy(landscapeMode = LandscapeMode.SLIM) }

        // The older key is still on disk and says show. It is not asked again, and not written again.
        assertFalse(prefs().getBoolean("hide_in_landscape", true))
        assertEquals(LandscapeMode.SLIM, load().landscapeMode)
    }

    @Test
    fun aSavedInstallWithNoLandscapeKeyOrAnUnknownOneHides() {
        prefs().edit().putBoolean("enabled", true).commit()
        assertEquals(LandscapeMode.HIDE, load().landscapeMode)
        prefs().edit().putString("landscape_mode", "SOMETHING").commit()
        assertEquals(LandscapeMode.HIDE, load().landscapeMode)
    }

    @Test
    fun aLandscapeChangeIsNamedInTheDebugLog() {
        val change = IslandLog.describeChange(IslandSettings(), IslandSettings(landscapeMode = LandscapeMode.SLIM))
        assertEquals("landscapeMode HIDE to SLIM", change)
    }

    @Test
    fun motionIsFullAndNotStillOnANewInstallAndEveryChoiceIsSavedAndReadBack() {
        val fresh = load()
        assertEquals(IslandMotion.FULL, fresh.motion)
        assertFalse(fresh.stillWithBatterySaver)
        for (motion in IslandMotion.entries) {
            for (withSaver in listOf(true, false)) {
                IslandSettingsStore.update { it.copy(motion = motion, stillWithBatterySaver = withSaver) }
                val read = load()
                assertEquals(motion, read.motion)
                assertEquals(withSaver, read.stillWithBatterySaver)
            }
        }
    }

    @Test
    fun anInstallWithTheOlderReduceMotionSwitchKeepsItsChoice() {
        prefs().edit().putBoolean("enabled", true).putBoolean("reduce_motion", true).commit()
        assertEquals(IslandMotion.REDUCED, load().motion)
        assertTrue(IslandLog.lines().joinToString("\n").contains("motion choice taken from the older switch: REDUCED"))
        assertEquals("REDUCED", prefs().getString("motion", null))

        prefs().edit().clear().putBoolean("enabled", true).putBoolean("reduce_motion", false).commit()
        assertEquals(IslandMotion.FULL, load().motion)
        assertFalse("Battery Saver is not something the older switch knew of", load().stillWithBatterySaver)
    }

    @Test
    fun aLaterMotionChoiceWinsOverTheOlderSwitch() {
        prefs().edit().putBoolean("enabled", true).putBoolean("reduce_motion", true).commit()
        load()
        IslandSettingsStore.update { it.copy(motion = IslandMotion.STILL) }
        assertEquals(IslandMotion.STILL, load().motion)
        IslandSettingsStore.update { it.copy(motion = IslandMotion.FULL) }
        assertEquals("the older switch, still stored as on, is not read again", IslandMotion.FULL, load().motion)
    }
}
