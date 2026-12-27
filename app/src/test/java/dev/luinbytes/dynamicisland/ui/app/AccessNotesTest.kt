package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.ui.scene.registered
import dev.luinbytes.dynamicisland.ui.scene.sceneRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the app says about an access that is missing. The window is tall enough to hold a whole tab. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h6000dp-mdpi", application = Application::class)
class AccessNotesTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    @Before
    fun setUp() {
        IslandStateEngine.threadGuard = {}
        IslandStateEngine.reset()
    }

    @After
    fun tearDown() {
        IslandStateEngine.reset()
        IslandSettingsStore.resetForTest()
    }

    private fun rest() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
    }

    private fun show(settings: IslandSettings, screen: @Composable () -> Unit) {
        IslandSettingsStore.setForTest(settings)
        AppAccess.refresh(ApplicationProvider.getApplicationContext<Application>())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IslandTheme {
                val context = LocalContext.current
                val waits = remember { mutableStateOf(false) }
                CompositionLocalProvider(LocalAccessActions provides remember { AccessActions(context, {}, waits) }) { screen() }
            }
        }
        rest()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private val nothing = IslandSettings(
        mediaEnabled = false, liveNotificationsEnabled = false, notificationAlertsEnabled = false, callsEnabled = false,
        alarmsEnabled = false, recordingActivity = false,
    )

    private fun homeAsks(settings: IslandSettings): Boolean {
        show(settings) { HomeScreen() }
        assertTrue("Home is drawn", shows("Show a test activity"))
        return shows("Allow notification access")
    }

    @Test
    fun homeAsksForNothingWhenNothingNeedsIt() = assertFalse(homeAsks(nothing))

    @Test
    fun homeAsksForNotificationAccessForAlarmsAlone() = assertTrue(homeAsks(nothing.copy(alarmsEnabled = true)))

    @Test
    fun homeAsksForNotificationAccessForScreenRecordingAlone() = assertTrue(homeAsks(nothing.copy(recordingActivity = true)))

    private fun refuseCalendar(on: Boolean) {
        show(IslandSettings(nextUp = on)) { Column { NextUpSection(IslandSettingsStore.settings) } }
        compose.onNodeWithText(if (on) "Allow Calendar" else Setting.NEXT_UP.title).performClick()
        rest()
        val asked = shadowOf(compose.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.READ_CALENDAR), asked.requestedPermissions.toList())
        compose.runOnUiThread {
            compose.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
        }
        rest()
    }

    @Test
    fun aRefusalUnderASwitchThatIsOnDoesNotSayItStaysOff() {
        refuseCalendar(on = true)
        assertTrue(shows("Calendar is not allowed, so this does not work."))
        assertFalse(shows("stays off"))
    }

    @Test
    fun aRefusalUnderASwitchThatIsOffSaysItStaysOff() {
        refuseCalendar(on = false)
        assertTrue(shows("Calendar is not allowed, so this stays off."))
    }
}
