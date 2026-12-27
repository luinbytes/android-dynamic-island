package dev.luinbytes.dynamicisland.ui.app

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.luinbytes.dynamicisland.core.BatteryStyle
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.statusbar.ShizukuState
import dev.luinbytes.dynamicisland.statusbar.setShizuku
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The choices under "Replace the status bar". */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", application = Application::class)
class StatusBarRowsTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    @Before
    fun on() = IslandSettingsStore.setForTest(IslandSettings(replaceStatusBar = true))

    @After
    fun off() {
        setShizuku(ShizukuState.NOT_RUNNING)
        IslandSettingsStore.resetForTest()
    }

    private val waiting = mutableStateOf(false)

    private fun show() = compose.setContent {
        IslandTheme {
            CompositionLocalProvider(LocalAccessActions provides AccessActions(compose.activity, {}, waiting)) {
                Column(Modifier.verticalScroll(rememberScrollState())) { StatusBarSection(IslandSettingsStore.settings) }
            }
        }
    }

    private fun option(style: BatteryStyle) = compose.onNode(hasText(style.label) and hasClickAction()).performScrollTo()

    private fun number() = compose.onNode(hasText("Battery percentage") and hasClickAction()).performScrollTo()

    @Test
    fun aTapOnAStyleChoosesIt() {
        show()
        option(BatteryStyle.LINE).assertIsSelected()
        for (style in BatteryStyle.entries.asReversed()) {
            option(style).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).performClick()
            assertEquals(style, IslandSettingsStore.settings.statusBarBatteryStyle)
            for (other in BatteryStyle.entries) if (other == style) option(other).assertIsSelected() else option(other).assertIsNotSelected()
        }
    }

    @Test
    fun theNumberSwitchRestsWhileTheStyleIsOnlyANumberAndKeepsItsChoice() {
        show()
        number().assertIsEnabled().performClick()
        assertFalse(IslandSettingsStore.settings.statusBarBatteryNumber)
        for (style in BatteryStyle.entries.filter(BatteryStyle::numberOnly)) {
            option(style).performClick()
            number().assertIsNotEnabled().assertIsOn()
            assertFalse("$style leaves the choice alone", IslandSettingsStore.settings.statusBarBatteryNumber)
        }
        option(BatteryStyle.RING).performClick()
        number().assertIsEnabled().assertIsOff()
    }

    @Test
    fun everyStyleHasItsOwnNameWithoutDashes() {
        val names = BatteryStyle.entries.map { it.label }
        assertEquals(names.size, names.toSet().size)
        for (name in names) assertTrue(name, name.isNotBlank() && name.none { it in "-–—" })
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aPermissionNoteGoesAsSoonAsItsPermissionIsGiven() {
        val app = RuntimeEnvironment.getApplication()
        val nearby = "Allow Nearby devices to show the Bluetooth icon"
        val location = "Allow exact Location to see network names"
        setShizuku(ShizukuState.READY)
        show()

        compose.onNodeWithText(nearby, substring = true).performClick()
        compose.waitForIdle()
        val asked = shadowOf(compose.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.BLUETOOTH_CONNECT), asked.requestedPermissions.toList())
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        compose.runOnUiThread {
            compose.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED))
        }
        compose.waitForIdle()
        assertFalse("'$nearby' stays after it was allowed", shows(nearby))
        assertTrue("the next note takes its place", shows(location))

        // Given in the Settings app, the answer is looked for when Island comes forward again.
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        compose.runOnUiThread { AppAccess.refresh(compose.activity) }
        compose.waitForIdle()
        assertFalse("'$location' stays after it was allowed", shows(location))
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/battery-picker.png`. */
    @Test
    fun renderPicker() {
        assumeTrue("Pass -Pisland.gallery to render the picker", System.getProperty("island.gallery") == "true")
        show()
        number()
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, bitmap, {}, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, "battery-picker.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
