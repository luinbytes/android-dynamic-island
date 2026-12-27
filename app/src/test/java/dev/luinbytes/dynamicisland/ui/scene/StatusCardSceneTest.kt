package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.sources.DeviceSignalSnapshot
import dev.luinbytes.dynamicisland.sources.StatusCard
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.BarRinger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The status card on screen: what it says, its switches, and that all of it fits on every phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class StatusCardSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.pixel9ProXl)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var fontScale by mutableStateOf(1f)
    private var locked by mutableStateOf(false)
    private var generation by mutableStateOf(0)
    private val settings = IslandSettings()
    private val actions = RecordingActions()
    private val pill = BarFacts("0:38", BarBattery(48), signal = 4, network = "5G+", ringer = BarRinger.VIBRATE, apps = listOf("com.chat"))
    private val phone = pill.copy(time = "", apps = emptyList(), carrier = "Vodafone", wifiOn = false, bluetoothOn = true, alarmAt = 1L)
    private val device = DeviceSignalSnapshot(plugType = 0, torchEnabled = false)
    private val standup = IslandGlance.Event("Standup", "10:30")

    private fun open(bar: BarFacts = phone, device: DeviceSignalSnapshot = this.device, headphones: Int? = 82, alarm: String? = "07:30", event: IslandGlance.Event? = null) {
        val source = IslandGlance("Sun 27 Dec", event, status = StatusCard.of(bar, device, headphones, alarm)).source(1L)
        snapshot = IslandSamples.snapshot(SampleState.IDLE).copy(glance = source).withRestCard(source)
    }

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(generation) {
                SceneFrame(display, snapshot, settings, actions, locked = locked, status = pill.takeUnless { locked }, fontScale = fontScale, heightPx = HEIGHT)
            }
        }
        rest()
    }

    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private fun after(act: () -> Unit): List<String> {
        rest()
        actions.events.clear()
        act()
        rest(300L)
        return actions.events.toList()
    }

    private val names = listOf("Wi-Fi", "Bluetooth", "Do Not Disturb", "Sound", "Flashlight", "Airplane mode")

    private fun switch(name: String) = compose.onNode(hasContentDescription(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))

    @Test
    fun everySwitchIsPressedAndSaysWhereItStands() {
        open()
        start()
        val ids = listOf("wifi", "bluetooth", "dnd", "sound", "torch", "airplane")
        val states = listOf("Off", "On", "Off", "Vibrate", "Off", "Off")
        names.forEachIndexed { index, name ->
            assertEquals(states[index], switch(name).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            assertEquals(listOf("action:glance:now:${ids[index]}"), after { switch(name).performTouchInput { click() } })
        }
    }

    @Test
    fun oneThatWaitsTakesNoPressAndLetsNoneThrough() {
        val source = IslandGlance("Sun 27 Dec", status = StatusCard.of(phone, device, null, null, waiting = setOf("wifi"))).source(1L)
        snapshot = IslandSamples.snapshot(SampleState.IDLE).copy(glance = source).withRestCard(source)
        start()
        assertEquals(emptyList<String>(), after { switch("Wi-Fi").performTouchInput { click() } })
    }

    @Test
    fun theBlackBetweenTwoSwitchesIsNotTheCard() {
        open()
        start()
        for ((left, right) in names.zipWithNext()) {
            val a = switch(left).fetchSemanticsNode().boundsInRoot
            val b = switch(right).fetchSemanticsNode().boundsInRoot
            assertEquals("$left to $right", a.right, b.left, 1.5f)
        }
    }

    @Test
    fun aScreenReaderHearsEveryLine() {
        open(event = standup)
        start()
        val said = "Sun 27 Dec, Alarm 07:30, Standup 10:30, Battery 48%, 5G+ Vodafone Wi-Fi off, Headphones 82%"
        compose.onNodeWithContentDescription(said).assertExists()
    }

    @Test
    fun aLockedPhoneShowsOnlyTheSwitchesThatWork() {
        open()
        locked = true
        start()
        for (name in listOf("Do Not Disturb", "Sound", "Flashlight")) switch(name).assertExists()
        for (name in listOf("Wi-Fi", "Bluetooth", "Airplane mode")) switch(name).assertDoesNotExist()
    }

    @Test
    fun itFitsAndIsNeverAsWideAsThePhoneOnEveryPhone() {
        open(event = standup)
        start()
        for (preset in DevicePresets.all) for (scale in listOf(1f, 1.3f)) {
            display = preset
            fontScale = scale
            generation++
            rest()
            val layout = IslandLayouts.target(snapshot, display.copy(fontScale = scale), settings, false, status = pill)
            assertTrue("${preset.name} is a card", layout.pill.width < display.widthPx - 1f)
            assertTrue("${preset.name} lets out no more than a card", layout.pill.width / layout.density <= IslandSizing.CARD_MAX_WIDTH_DP + 0.5f)
            for (name in names) {
                val bounds = switch(name).fetchSemanticsNode().boundsInRoot
                assertTrue("${preset.name} at $scale: $name at $bounds in ${layout.pill}", bounds.bottom <= layout.pill.bottom && bounds.left >= layout.pill.left && bounds.right <= layout.pill.right)
                assertTrue("${preset.name}: $name is a finger wide", bounds.width / layout.density >= 44f)
            }
        }
    }

    @Test
    fun theBatteryEndOfThePillOpensItForAScreenReaderToo() {
        start()
        val end = compose.onNodeWithContentDescription("Vibrate, Battery 48%")
        assertEquals(OPEN_STATUS_CARD, end.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        assertEquals(listOf("swipe:DOWN"), after { end.performSemanticsAction(SemanticsActions.OnClick) })
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/status-card.png`. */
    @Test
    fun renderCard() {
        assumeTrue("Pass -Pisland.gallery to render the card", System.getProperty("island.gallery") == "true")
        start()
        val charging = phone.copy(battery = BarBattery(48, charging = true), wifi = 3, wifiOn = true, ringer = BarRinger.NORMAL)
        val cards = listOf<() -> Unit>(
            { open() },
            { open(charging, device.copy(plugType = 1, chargeTimeRemainingMs = 40 * 60_000L, torchEnabled = true), event = standup) },
            { open(phone.copy(airplane = true, signal = null, battery = BarBattery(14), doNotDisturb = true, ringer = BarRinger.SILENT, alarmAt = null), headphones = null, alarm = null) },
        )
        val sheet = Bitmap.createBitmap(display.widthPx, HEIGHT * cards.size, Bitmap.Config.ARGB_8888)
        cards.forEachIndexed { index, show ->
            show()
            repeat(3) {
                rest(1_000L)
                Thread.sleep(100)
            }
            val bitmap = Bitmap.createBitmap(display.widthPx, HEIGHT, Bitmap.Config.ARGB_8888)
            PixelCopy.request(compose.activity.window, Rect(0, 0, bitmap.width, bitmap.height), bitmap, {}, Handler(Looper.getMainLooper()))
            shadowOf(Looper.getMainLooper()).idle()
            Canvas(sheet).drawBitmap(bitmap, 0f, (HEIGHT * index).toFloat(), null)
        }
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, "status-card.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val HEIGHT = 900
    }
}
