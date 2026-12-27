package dev.luinbytes.dynamicisland.ui.app

import android.app.Application
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.sources.device.FocusSession
import dev.luinbytes.dynamicisland.ui.scene.registered
import dev.luinbytes.dynamicisland.ui.scene.sceneRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The pages of the Settings tab as a user goes through them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-420dpi", application = Application::class)
class SettingsPagesTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val settings get() = IslandSettingsStore.settings

    @Before
    fun setUp() = IslandSettingsStore.setForTest(IslandSettings(onboardingDone = true))

    @After
    fun tearDown() {
        IslandSettingsStore.resetForTest()
        allowDoNotDisturb(false)
    }

    private fun allowDoNotDisturb(allowed: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(allowed)
        AppAccess.refresh(app)
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo()
        press(text)
    }

    /** For what stands outside a list, such as the buttons over a drop down's choices. */
    private fun press(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    /** One screen on its own, without the navigation around it. */
    private fun show(content: @Composable () -> Unit) = compose.setContent {
        IslandTheme {
            val context = LocalContext.current
            val actions = remember { AccessActions(context, notify = {}, mutableStateOf(false)) }
            CompositionLocalProvider(LocalAccessActions provides actions, content = content)
        }
    }

    private fun openPage(page: SettingsPage) {
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForIdle()
        tap(page.title)
    }

    /** What a page shows, its drop downs opened one after the other. */
    private fun onPage(page: SettingsPage): Set<Setting> {
        val here = Setting.entries.filter { it.page == page }
        fun seen() = here.filter { compose.onAllNodesWithText(it.title).fetchSemanticsNodes().isNotEmpty() }
        val found = seen().toMutableSet()
        val dropDowns = here.filter { it in setOf(Setting.MUSIC_CARD, Setting.MESSAGE_EXTRAS, Setting.PHONE_POP_UPS, Setting.PHONE_STAYS) }
        for (dropDown in dropDowns) {
            tap(dropDown.title)
            found += seen()
            compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        return found
    }

    /** Search promises that each setting is on the page it names, under the name it shows. */
    @Test
    @Config(qualifiers = WHOLE_PAGE)
    fun everySettingIsOnThePageSearchSendsTheUserTo() {
        // The calendars need the Calendar permission, and the bar's choices the switch above them.
        val elsewhere = setOf(Setting.CALENDARS)
        IslandSettingsStore.update { it.copy(replaceStatusBar = true) }
        var page by mutableStateOf(SettingsPage.POSITION)
        show { key(page) { SettingsPageScreen(page, onBack = {}, onOpenSetup = {}) } }
        for (next in SettingsPage.entries) {
            page = next
            compose.waitForIdle()
            val expected = Setting.entries.filter { it.page == next && it !in elsewhere }.toSet()
            assertEquals(next.title, emptySet<Setting>(), expected - onPage(next))
        }
    }

    @Test
    fun aDropDownSwitchesSeveralAtOnceAndStaysOpen() {
        compose.setContent { IslandApp() }
        openPage(SettingsPage.PHONE)
        tap(Setting.PHONE_POP_UPS.title)
        tap(Setting.LOW_BATTERY.title)
        tap(Setting.AIRPLANE.title)
        assertFalse(settings.batteryAlerts)
        assertFalse(settings.airplaneAlerts)
        press("None")
        assertFalse(settings.chargingAlerts || settings.ringerAlerts || settings.audioDeviceAlerts || settings.focusAlerts)
        press("All")
        assertTrue(settings.batteryAlerts && settings.airplaneAlerts && settings.connectivityAlerts)
        // The other drop down on the page has a Charging of its own.
        assertFalse(settings.chargingActivity)
    }

    @Test
    fun hidingAStatusIconKeepsTheOthers() {
        IslandSettingsStore.update { it.copy(replaceStatusBar = true) }
        compose.setContent { IslandApp() }
        openPage(SettingsPage.STATUS_BAR)
        tap(Setting.STATUS_ICONS.title)
        tap("Alarm")
        assertEquals(setOf("ALARM"), settings.statusBarHiddenIcons)
        press("None")
        press("All")
        assertEquals(emptySet<String>(), settings.statusBarHiddenIcons)
    }

    @Test
    fun suggestedRepliesNeedReply() {
        compose.setContent { IslandApp() }
        openPage(SettingsPage.MESSAGES)
        tap(Setting.MESSAGE_EXTRAS.title)
        tap(Setting.QUICK_REPLY.title)
        assertFalse(settings.quickReply)
        tap(Setting.SUGGESTED_REPLIES.title)
        // Kept as it was for when Reply is on again.
        assertTrue(settings.suggestedReplies)
    }

    @Test
    fun theLastPlaceOnTheSliderKeepsACardOpen() {
        compose.setContent { IslandApp() }
        openPage(SettingsPage.TOUCH)
        compose.onNodeWithText("8 s").assertIsDisplayed()
        compose.onNode(hasContentDescription(Setting.CLOSE_CARD.title)).performSemanticsAction(SemanticsActions.SetProgress) { it(NEVER.toFloat()) }
        compose.waitForIdle()
        assertEquals(0, settings.autoCollapseSeconds)
        compose.onNodeWithText("Never").assertIsDisplayed()
    }

    @Test
    fun searchOpensThePageAndBackReturnsToTheResults() {
        compose.setContent { IslandApp() }
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextInput("haptic")
        compose.waitForIdle()
        tap(Setting.HAPTICS.title)
        compose.onNodeWithText(Setting.CLOSE_CARD.title).assertIsDisplayed()
        compose.activity.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasText("haptic")).assertIsDisplayed()
        compose.activity.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText(PageGroup.PILL.title).assertIsDisplayed()
    }

    /** Written for looking at, with the rest of the gallery: `-Pisland.gallery`. */
    @Test
    @Config(qualifiers = WHOLE_PAGE)
    fun renderForTheGallery() {
        assumeTrue(System.getProperty("island.gallery") == "true")
        val out = File((System.getProperty("island.gallery.dir") ?: "build/island-gallery") + "-settings").apply { mkdirs() }
        IslandSettingsStore.update { it.copy(replaceStatusBar = true, alwaysShowPackages = setOf("android")) }
        var shown by mutableStateOf("home")
        show {
            key(shown) {
                when (shown) {
                    "home" -> HomeScreen()
                    "settings" -> SettingsScreen(onOpen = {})
                    "setup" -> SetupScreen(onOpen = {})
                    else -> SettingsPageScreen(SettingsPage.valueOf(shown), onBack = {}, onOpenSetup = {})
                }
            }
        }
        for (name in listOf("home", "settings", "setup") + SettingsPage.entries.map { it.name }) {
            shown = name
            compose.waitForIdle()
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(compose.activity.window, Rect(0, 0, view.width, view.height), bitmap, { }, Handler(Looper.getMainLooper()))
            shadowOf(Looper.getMainLooper()).idle()
            File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test
    fun doNotDisturbStartsForAsLongAsTheSliderSays() {
        allowDoNotDisturb(true)
        show { HomeScreen() }
        compose.onNodeWithContentDescription("Turn on Do Not Disturb for 1 h").assertExists()
        compose.onNode(hasContentDescription("For")).performSemanticsAction(SemanticsActions.SetProgress) { it(FocusSession.LONGEST_MIN.toFloat()) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Turn on Do Not Disturb for 4 h").assertExists()
    }
}

/** Tall enough that no list leaves out what would be below the screen. */
private const val WHOLE_PAGE = "w412dp-h2000dp-xhdpi"
