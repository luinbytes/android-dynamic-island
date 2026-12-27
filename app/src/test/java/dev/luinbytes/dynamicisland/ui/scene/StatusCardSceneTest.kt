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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.sources.DeviceSignalSnapshot
import dev.luinbytes.dynamicisland.sources.NearbyNetwork
import dev.luinbytes.dynamicisland.sources.PairedDevice
import dev.luinbytes.dynamicisland.sources.StatusCard
import dev.luinbytes.dynamicisland.sources.StatusPanels
import dev.luinbytes.dynamicisland.sources.WifiNames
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
    private var frame by mutableStateOf(HEIGHT)
    private var settings = IslandSettings()
    private val actions = RecordingActions()
    private val pill = BarFacts("0:38", BarBattery(48), signal = 4, network = "5G+", ringer = BarRinger.VIBRATE, apps = listOf("com.chat"))
    private val phone = pill.copy(time = "", apps = emptyList(), carrier = "Vodafone", wifiOn = false, bluetoothOn = true, alarmAt = 1L)
    private val device = DeviceSignalSnapshot(plugType = 0, torchEnabled = false)
    private val standup = IslandGlance.Event("Standup", "10:30")

    private fun open(bar: BarFacts = phone, device: DeviceSignalSnapshot = this.device, headphones: Int? = 82, alarm: String? = "07:30", event: IslandGlance.Event? = null, panel: IslandGlance.Panel? = null) {
        val source = IslandGlance("Sun 27 Dec", event, status = StatusCard.of(bar, device, headphones, alarm, panel = panel)).source(1L)
        snapshot = IslandSamples.snapshot(SampleState.IDLE).copy(glance = source).withRestCard(source)
    }

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(generation) {
                SceneFrame(display, snapshot, settings, actions, locked = locked, status = pill.takeUnless { locked }, fontScale = fontScale, heightPx = frame)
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

    private fun volume(id: String, label: String, value: Int) = IslandGlance.Slider(id, label, IslandLevel(value, 10))

    private val torch = StatusPanels.torch(device.copy(torchEnabled = true, torchLevel = 27, torchMaxLevel = 45))
    private val sound = StatusPanels.sound(listOf(volume("media", "Media", 4), volume("ring", "Ring", 7), volume("alarm", "Alarm", 8)))
    private val nearby = listOf("Home 5G" to false, "Home 2.4" to false, "Cafe Guest" to true, "The Neighbours Upstairs" to false)
        .mapIndexed { index, (name, open) -> NearbyNetwork(name, -50 - index, open) }
    private val networks = StatusPanels.wifi(phone.copy(wifi = 3, wifiOn = true), WifiNames.Known("Home 5G", nearby, setOf("Home 5G", "Home 2.4")))
    private val devices = StatusPanels.bluetooth(
        phone,
        listOf(PairedDevice("Pixel Buds Pro", true, audio = true, percent = 82), PairedDevice("Pixel Watch", true, audio = false), PairedDevice("Car", false, audio = true)),
    )
    private val focus = StatusPanels.doNotDisturb(on = true, session = null, timed = true, alarmAt = 1L)
    private val panels = listOf(torch, networks, devices, focus, sound)

    @Test
    fun aHoldOpensTheControlsAndNeverFlipsTheSwitch() {
        open()
        start()
        val ids = listOf("wifi", "bluetooth", "dnd", "sound", "torch", "airplane")
        names.forEachIndexed { index, name ->
            assertEquals(listOf("hold:glance:now:${ids[index]}"), after { switch(name).performTouchInput { longClick() } })
        }
    }

    @Test
    fun aSwitchThatCannotBeFlippedStillOpensItsControls() {
        open(phone.copy(doNotDisturb = true, ringer = BarRinger.SILENT))
        start()
        assertEquals(emptyList<String>(), after { switch("Sound").performTouchInput { click() } })
        assertEquals(listOf("hold:glance:now:sound"), after { switch("Sound").performTouchInput { longClick() } })
    }

    @Test
    fun aTapOnTheHeldSwitchFoldsItsControlsAndAnotherStillFlips() {
        open(panel = sound)
        start()
        assertEquals("Hide controls", switch("Sound").fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        assertEquals(listOf("hold:glance:now:sound"), after { switch("Sound").performTouchInput { click() } })
        assertEquals(listOf("action:glance:now:torch"), after { switch("Flashlight").performTouchInput { click() } })
    }

    @Test
    fun theVolumesAreDraggedOneByOneAndTheBlackBetweenThemIsNotTheCard() {
        open(panel = sound)
        start()
        val ring = compose.onNodeWithContentDescription("Ring")
        val heard = after { ring.performTouchInput { swipe(Offset(width * 0.3f, centerY), Offset(width * 0.9f, centerY), 300L) } }
        assertTrue("$heard", heard.isNotEmpty() && heard.all { it.startsWith("slider:glance:now:ring:") })
        assertEquals("slider:glance:now:ring:9", heard.last())
        val title = compose.onNode(hasContentDescription("Sound") and !SemanticsMatcher.keyIsDefined(SemanticsProperties.Role))
        assertEquals(emptyList<String>(), after { title.performTouchInput { click() } })
    }

    @Test
    fun choicesAndTheSettingsLinkReportWhatTheyAre() {
        open(panel = focus)
        start()
        val chosen = compose.onNodeWithContentDescription("Until I turn it off").fetchSemanticsNode()
        assertEquals("Chosen", chosen.config[SemanticsProperties.StateDescription])
        assertEquals(listOf("action:glance:now:dnd:hour"), after { compose.onNodeWithContentDescription("1 hour").performTouchInput { click() } })
        assertEquals(listOf("action:glance:now:dnd:settings"), after { compose.onNodeWithContentDescription("Settings").performTouchInput { click() } })
    }

    @Test
    fun aLockedPhoneNamesNoNetworkAndLinksNowhere() {
        open(panel = networks)
        locked = true
        start()
        compose.onNodeWithContentDescription("Unlock to see").assertExists()
        compose.onNodeWithContentDescription("Home 5G", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Settings").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = TALL_WINDOW)
    fun theControlsFitUnderTheSwitchesOnEveryPhone() {
        open(panel = sound)
        frame = 2_000
        start()
        val last = mapOf("torch" to "Brightness", "wifi" to "The Neighbours Upstairs, Secured", "bluetooth" to "Car, Paired", "dnd" to "Until alarm", "sound" to "Alarm")
        for (preset in DevicePresets.all) for (scale in listOf(1f, 1.3f)) for (panel in panels) {
            display = preset
            fontScale = scale
            open(event = standup, panel = panel)
            generation++
            rest()
            val layout = IslandLayouts.target(snapshot, display.copy(fontScale = scale), settings, false, status = pill)
            val bounds = compose.onNodeWithContentDescription(last.getValue(panel.id)).fetchSemanticsNode().boundsInRoot
            val told = "${preset.name} at $scale: ${panel.id} at $bounds in ${layout.pill}"
            assertTrue(told, bounds.bottom <= layout.pill.bottom && bounds.left >= layout.pill.left && bounds.right <= layout.pill.right)
            assertTrue(told, bounds.top > switch("Wi-Fi").fetchSemanticsNode().boundsInRoot.bottom)
            if (panel.id == "sound") assertTrue("$told is tall enough for a finger", bounds.height / layout.density >= 36f)
        }
    }

    @Test
    fun onAShortPhoneTurnedSidewaysTheVolumesTheSwitchesAndTheDateAreAllOnScreen() {
        settings = IslandSettings(landscapeMode = LandscapeMode.FULL)
        display = DevicePresets.landscape(DevicePresets.compactPhone)
        fontScale = 1.15f
        open(event = standup, panel = sound)
        start()
        val layout = IslandLayouts.target(snapshot, display.copy(fontScale = fontScale), settings, false, status = pill)
        assertTrue("the date and the alarm at ${layout.leading}", layout.leading.top >= 0f && layout.leading.bottom <= layout.body.top)
        assertTrue("${layout.pill} in ${display.heightPx}", layout.pill.top >= 0f && layout.pill.bottom <= display.heightPx)
        val shown = names.map(::switch) + listOf("Media", "Ring", "Alarm").map { compose.onNodeWithContentDescription(it) }
        for (part in shown) {
            val node = part.fetchSemanticsNode()
            val top = node.positionInRoot.y
            assertTrue("$top and ${node.size} in ${layout.body}", top >= layout.body.top - 1f && top + node.size.height <= layout.body.bottom + 1f)
        }
        val heard = after { shown.last().performTouchInput { swipe(Offset(width * 0.3f, centerY), Offset(width * 0.9f, centerY), 300L) } }
        assertEquals("slider:glance:now:alarm:9", heard.last())
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/status-panels.png`. */
    @Test
    @Config(qualifiers = TALL_WINDOW)
    fun renderPanels() {
        assumeTrue("Pass -Pisland.gallery to render the controls", System.getProperty("island.gallery") == "true")
        start()
        val dim = StatusPanels.torch(device.copy(torchEnabled = true))
        val unnamed = StatusPanels.wifi(phone.copy(wifi = 3, wifiOn = true), WifiNames.NotAllowed)
        val on = phone.copy(wifi = 3, wifiOn = true, doNotDisturb = true)
        render("status-panels.png", TALL, (panels + dim + unnamed).map { panel -> { open(on, device.copy(torchEnabled = true), panel = panel) } })
    }

    @Test
    fun theBatteryEndOfThePillOpensItForAScreenReaderToo() {
        start()
        val end = compose.onNodeWithContentDescription("5G+, Vibrate, Battery 48%")
        assertEquals(OPEN_STATUS_CARD, end.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        assertEquals(listOf("status"), after { end.performSemanticsAction(SemanticsActions.OnClick) })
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
        render("status-card.png", HEIGHT, cards)
    }

    private fun render(name: String, height: Int, cards: List<() -> Unit>) {
        val sheet = Bitmap.createBitmap(display.widthPx, height * cards.size, Bitmap.Config.ARGB_8888)
        frame = height
        cards.forEachIndexed { index, show ->
            show()
            repeat(3) {
                rest(1_000L)
                Thread.sleep(100)
            }
            val bitmap = Bitmap.createBitmap(display.widthPx, height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(compose.activity.window, Rect(0, 0, bitmap.width, bitmap.height), bitmap, {}, Handler(Looper.getMainLooper()))
            shadowOf(Looper.getMainLooper()).idle()
            Canvas(sheet).drawBitmap(bitmap, 0f, (height * index).toFloat(), null)
        }
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, name).outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val HEIGHT = 900
        const val TALL = 1500

        /** The card with its controls open is taller than the window the other tests need. */
        const val TALL_WINDOW = "w1900dp-h2000dp-mdpi"
    }
}
