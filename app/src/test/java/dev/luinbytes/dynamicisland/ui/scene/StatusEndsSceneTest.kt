package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.graphics.Rect
import android.view.PixelCopy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.BatteryStyle
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandLayout
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.RestingClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

/** The phone's status bar beside the resting pill and beside an activity. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class StatusEndsSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val display = DevicePresets.pixel9ProXl
    private val quiet = BarFacts("22:41", BarBattery(30, charging = true), signal = 4, network = "5G+", bluetooth = true)
    private val busy = quiet.copy(apps = listOf("a", "b", "c", "d"))

    @Test
    fun itStandsBesideThePillAndGoesWhileACardIsOpen() {
        var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), RecordingActions(), backdrop = false, status = busy) }
        fun rest() {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000L)
        }
        val start = "22:41, notifications from 4 apps"
        rest()
        val camera = display.widthPx / 2f
        assertTrue(compose.onNodeWithContentDescription(start).fetchSemanticsNode().boundsInRoot.right < camera)
        assertTrue(compose.onNodeWithContentDescription("Battery 30%, charging", substring = true).fetchSemanticsNode().boundsInRoot.left > camera)

        snapshot = IslandSamples.snapshot(SampleState.EXPANDED_MEDIA)
        rest()
        compose.onAllNodesWithContentDescription(start).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Battery 30%, charging", substring = true).assertCountEquals(0)

        snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        rest()
        compose.onNodeWithContentDescription(start).assertExists()
        compose.onNodeWithContentDescription("Battery 30%, charging", substring = true).assertExists()
    }

    @Test
    fun aTouchBetweenTheBubblesIsNobodys() {
        val actions = RecordingActions()
        val rest = IslandLayouts.home(display, IslandSettings(), busy)
        val music = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), actions, backdrop = false, status = busy) }
        for ((shown, layout) in listOf(snapshot to rest, music to IslandLayouts.target(music, display, IslandSettings(), false, status = busy))) {
            snapshot = shown
            val (clock, battery) = layout.status!!.capsules
            for (x in listOf((clock.right + layout.pill.left) / 2f, (layout.pill.right + battery.left) / 2f)) {
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(2_000L)
                actions.events.clear()
                val before = actions.outsides
                compose.onRoot().performTouchInput { swipe(Offset(x, 100f), Offset(x, 200f), durationMillis = 100L) }
                compose.mainClock.advanceTimeBy(100L)
                assertEquals("$x", emptyList<String>(), actions.events.toList())
                assertEquals("$x", before + 1, actions.outsides)
            }
        }
    }

    @Test
    fun aScreenReaderHearsWhatTheIconsSay() {
        assertEquals("5G+, Bluetooth connected, Battery 30%, charging", endSpoken(quiet))
        val abroad = BarFacts("22:41", BarBattery(48), wifi = 2, wifiOnline = false, signal = 3, roaming = true, hotspot = true, dataSaver = true)
        compose.setContent { SceneFrame(display, IslandSamples.snapshot(SampleState.IDLE), IslandSettings(), RecordingActions(), backdrop = false, status = abroad.copy(apps = listOf("a"))) }
        compose.onNodeWithContentDescription("Roaming, Wi-Fi without internet, Hotspot on, Data Saver on, Battery 48%").assertExists()
        compose.onNodeWithContentDescription("22:41, notifications from 1 app").assertExists()
        assertEquals("No mobile service, Battery 48%", endSpoken(BarFacts(noService = true, battery = BarBattery(48))))
    }

    @Test
    fun theClockInThePillSpeaksForItsExtrasAndTheBubbleForTheRest() {
        var bar by mutableStateOf(quiet.copy(vpn = true))
        val actions = RecordingActions()
        compose.setContent { SceneFrame(display, IslandSamples.snapshot(SampleState.IDLE), IslandSettings(), actions, backdrop = false, status = bar) }
        compose.onNodeWithContentDescription("5G+, Battery 30%, charging").assertExists()
        val pill = compose.onNodeWithContentDescription("22:41, Bluetooth connected, VPN on").fetchSemanticsNode()
        assertEquals("with no notification", OPEN_STATUS_CARD, pill.config[SemanticsActions.OnClick].label)
        pill.config[SemanticsActions.OnClick].action!!()
        assertEquals(listOf("clock"), actions.events.toList())
        bar = bar.copy(wifi = 3, noService = true, vpn = false, apps = listOf("a"), showApps = false)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Wi-Fi, Battery 30%, charging").assertExists()
        val switchedOff = compose.onNodeWithContentDescription("22:41, No mobile service, Bluetooth connected").fetchSemanticsNode()
        assertEquals("Open notifications", switchedOff.config[SemanticsActions.OnClick].label)
    }

    @Test
    fun aNotificationSendsTheClockAndTheExtrasOutAndTheyComeBackWithoutTouching() {
        val alone = quiet.copy(vpn = true, wifi = 3)
        var bar by mutableStateOf(alone)
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, IslandSamples.snapshot(SampleState.IDLE), IslandSettings(), RecordingActions(), backdrop = false, status = bar) }
        compose.mainClock.advanceTimeBy(2_000L)
        fun bounds(says: String) = compose.onNodeWithContentDescription(says, substring = true).fetchSemanticsNode().boundsInRoot
        fun assertEveryFrame(name: String, pill: String) {
            compose.waitForIdle()
            repeat(60) { frame ->
                compose.mainClock.advanceTimeByFrame()
                val body = bounds(pill)
                val battery = bounds("Battery 30%")
                assertTrue("$name, frame $frame: $body reaches into $battery", body.right <= battery.left)
                assertTrue("$name, frame $frame: $body lets go of the camera", body.left < display.widthPx / 2f && body.right > display.widthPx / 2f)
            }
        }
        val before = bounds("Battery 30%")
        bar = alone.copy(apps = listOf("a"))
        assertEveryFrame("it arrives", "Status bar")
        val clock = bounds("22:41")
        assertTrue("the clock has its bubble", clock.right < bounds("Status bar").left)
        assertTrue("and the extras are beside the battery", bounds("Battery 30%").width > before.width)
        bar = alone
        assertEveryFrame("it clears", "VPN on")
        compose.mainClock.advanceTimeBy(2_000L)
        assertEquals(before, bounds("Battery 30%"))
        compose.onAllNodesWithContentDescription("22:41", substring = true).assertCountEquals(1)
    }

    @Test
    fun aNewMinuteOrIconDoesNotMakeTheClockInThePillBlink() {
        var bar by mutableStateOf(quiet)
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, IslandSamples.snapshot(SampleState.IDLE), IslandSettings(), RecordingActions(), backdrop = false, status = bar) }
        val slot = IslandLayouts.home(display, IslandSettings(), quiet).leading
        fun brightest(): Int {
            compose.waitForIdle()
            val part = Bitmap.createBitmap(slot.width.toInt(), slot.height.toInt(), Bitmap.Config.ARGB_8888)
            val from = Rect(slot.left.toInt(), slot.top.toInt(), slot.left.toInt() + part.width, slot.top.toInt() + part.height)
            PixelCopy.request(compose.activity.window, from, part, {}, Handler(Looper.getMainLooper()))
            shadowOf(Looper.getMainLooper()).idle()
            val pixels = IntArray(part.width * part.height).also { part.getPixels(it, 0, part.width, 0, 0, part.width, part.height) }
            return pixels.maxOf { it and 0xFF }
        }
        compose.mainClock.advanceTimeBy(2_000L)
        val full = brightest()
        assertTrue("$full", full > 200)
        for (next in listOf(quiet.copy(time = "22:42"), quiet.copy(time = "22:42", vpn = true))) {
            bar = next
            repeat(20) { frame ->
                assertEquals("$next, frame $frame", full, brightest())
                compose.mainClock.advanceTimeByFrame()
            }
        }
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/clock-moves.png`: a frame in each row. */
    @Test
    fun renderTheClockMoving() {
        assumeTrue("Pass -Pisland.gallery to render the frames", System.getProperty("island.gallery") == "true")
        shadowOf(RuntimeEnvironment.getApplication().packageManager).setApplicationIcon("a", ColorDrawable(0xFF25D366.toInt()))
        val alone = quiet.copy(vpn = true, wifi = 3, battery = BarBattery(84))
        var bar by mutableStateOf(alone.copy(apps = listOf("a")))
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, IslandSamples.snapshot(SampleState.IDLE), IslandSettings(), RecordingActions(), status = bar) }
        // The icon is loaded off the main thread.
        repeat(4) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_000L)
            Thread.sleep(100)
        }
        val row = 170
        val ways = listOf(alone, alone.copy(apps = listOf("a")))
        val frames = 14
        val bitmap = Bitmap.createBitmap(display.widthPx * 2, row * frames, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        ways.forEachIndexed { column, next ->
            bar = next
            repeat(frames) { frame ->
                val part = Bitmap.createBitmap(display.widthPx, row, Bitmap.Config.ARGB_8888)
                PixelCopy.request(compose.activity.window, Rect(0, 0, part.width, part.height), part, {}, Handler(Looper.getMainLooper()))
                shadowOf(Looper.getMainLooper()).idle()
                canvas.drawBitmap(part, (column * display.widthPx).toFloat(), (frame * row).toFloat(), null)
                compose.mainClock.advanceTimeBy(if (frame < frames - 3) 32L else 300L)
            }
            compose.mainClock.advanceTimeBy(2_000L)
        }
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, "clock-moves.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun theRestingPillAnswersAsAStatusBar() {
        val actions = RecordingActions()
        val glance = IslandGlance(date = "Sun 27 Dec", batteries = listOf(IslandGlance.Battery(IslandGlance.Device.PHONE, 48)))
        val snapshot = IslandSamples.snapshot(SampleState.IDLE).copy(glance = glance.source(1L))
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), actions, backdrop = false, status = busy) }
        fun gesture(touch: TouchInjectionScope.() -> Unit): List<String> {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000L)
            // A hold that opens nothing here must not swallow the tap after it.
            ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
            actions.events.clear()
            compose.onRoot().performTouchInput(touch)
            compose.mainClock.advanceTimeBy(100L)
            return actions.events.toList()
        }
        val rest = IslandLayouts.home(display, IslandSettings(), busy)
        val (clock, battery) = rest.status!!.capsules.map { Offset(it.centerX, it.centerY) }
        val apps = Offset(rest.leading.centerX, 100f)
        val spare = Offset(rest.pill.right - 4f, 100f)
        // Each part of the bar opens one card, whichever way the finger goes on. None is the phone's shade.
        for ((at, opens) in listOf(clock to "clock", apps to "clock", battery to "status")) {
            assertEquals("a tap", listOf(opens), gesture { click(at) })
            assertEquals("as far above and below as the pill", listOf(opens), gesture { click(at.copy(y = rest.pill.bottom + 10f)) })
            assertEquals("a pull, before the finger lifts", listOf(opens), gesture { down(at); moveBy(Offset(0f, 70f)) })
            assertEquals(emptyList<String>(), gesture { up() })
            assertEquals("a swipe", listOf(opens), gesture { swipe(at, at.copy(x = display.widthPx / 2f), durationMillis = 100L) })
            assertEquals("a hold", listOf(opens), gesture { down(at); advanceEventTime(1_000L); move(); up() })
            assertEquals("a pull that Android takes away", listOf(opens), gesture { down(at); moveBy(Offset(0f, 40f)); cancel() })
            assertEquals("a push up is nothing", emptyList<String>(), gesture { swipe(at, at.copy(y = 5f), durationMillis = 100L) })
        }
        assertEquals("the pill right of the camera", listOf("swipe:DOWN"), gesture { click(spare) })
        assertEquals(listOf("swipe:DOWN"), gesture { down(spare); moveBy(Offset(0f, 70f)) })
        assertEquals(emptyList<String>(), gesture { up() })
        assertEquals("up to the camera it is the app icons'", listOf("clock"), gesture { click(Offset(rest.sensor!!.centerX - 4f, 100f)) })
        assertEquals("a touch that Android takes away", emptyList<String>(), gesture { down(clock); cancel() })
    }

    @Test
    fun theClocksSideOfThePillIsTheClocksAndTheRestOpensTheStatusCard() {
        val actions = RecordingActions()
        compose.mainClock.autoAdvance = false
        for (on in listOf(display, DevicePresets.leftHole, DevicePresets.rightHole)) {
            val rest = IslandLayouts.home(on, IslandSettings(), quiet)
            assertTrue("${on.name}: the clock and an extra", (rest.status!!.resting as RestingClock).extras != null)
            assertEquals(1, rest.status!!.capsules.size)
        }
        compose.setContent { SceneFrame(display, IslandSamples.snapshot(SampleState.IDLE), IslandSettings(), actions, backdrop = false, status = quiet) }
        fun gesture(touch: TouchInjectionScope.() -> Unit): List<String> {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000L)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
            actions.events.clear()
            compose.onRoot().performTouchInput(touch)
            compose.mainClock.advanceTimeBy(100L)
            return actions.events.toList()
        }
        val rest = IslandLayouts.home(display, IslandSettings(), quiet)
        val clock = Offset(rest.leading.centerX, 100f)
        val extras = Offset(rest.trailing.centerX, 100f)
        val battery = rest.status!!.endCapsule!!
        for ((at, opens) in listOf(clock to "clock", extras to "swipe:DOWN", Offset(battery.centerX, 100f) to "status")) {
            assertEquals("a tap", listOf(opens), gesture { click(at) })
            assertEquals("a pull", listOf(opens), gesture { down(at); moveBy(Offset(0f, 70f)) })
            assertEquals(emptyList<String>(), gesture { up() })
        }
        assertEquals("up to the camera", listOf("clock"), gesture { click(Offset(rest.sensor!!.centerX - 4f, 100f)) })
        assertEquals("a hold", listOf("clock"), gesture { down(clock); advanceEventTime(1_000L); move(); up() })
        assertEquals("a swipe", listOf("clock"), gesture { swipe(clock, extras, durationMillis = 100L) })
        assertEquals("the gap is nobody's", emptyList<String>(), gesture { click(Offset((rest.pill.right + battery.left) / 2f, 100f)) })
    }

    @Test
    fun theSecondTapOfADoubleTapDoesNotLandOnTheCardTheBarOpened() {
        val lines = listOf(IslandGlance.Line(IslandGlance.LineKind.BATTERY, "Phone", "48%"))
        val glance = IslandGlance(date = "Sun 27 Dec", batteries = emptyList(), status = IslandGlance.Status(alarm = null, lines, switches = emptyList(), busy))
        val resting = IslandSamples.snapshot(SampleState.IDLE).copy(glance = glance.source(1L))
        var snapshot by mutableStateOf(resting)
        val recorded = RecordingActions()
        // As the app does it: the card is there at once.
        val actions = object : IslandSceneActions by recorded {
            override fun onClockTap() {
                recorded.onClockTap()
                snapshot = resting.withRestCard(resting.glance!!)
            }

            override fun onStatusTap() {
                recorded.onStatusTap()
                snapshot = resting.withRestCard(resting.glance!!)
            }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), actions, backdrop = false, status = busy) }
        fun rest(millis: Long) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(millis)
            ShadowSystemClock.advanceBy(Duration.ofMillis(millis))
            compose.waitForIdle()
        }
        val rest = IslandLayouts.home(display, IslandSettings(), busy)
        val (clock, battery) = rest.status!!.capsules.map { Offset(it.centerX, it.centerY) }
        fun thenTap(at: Offset, afterMillis: Long, first: TouchInjectionScope.() -> Unit): List<String> {
            snapshot = resting
            rest(3_000L)
            recorded.events.clear()
            compose.onRoot().performTouchInput(first)
            rest(afterMillis)
            compose.onRoot().performTouchInput { click(at) }
            rest(100L)
            return recorded.events.toList()
        }
        assertEquals("a tap", listOf("status"), thenTap(battery, 100L) { click(battery) })
        assertEquals("a pull", listOf("status"), thenTap(battery, 100L) { down(battery); moveBy(Offset(0f, 70f)); up() })
        assertEquals("a swipe sideways", listOf("status"), thenTap(battery, 100L) { swipe(battery, clock, durationMillis = 100L) })
        assertEquals("a tap on the clock", listOf("clock"), thenTap(clock, 100L) { click(clock) })
        assertEquals("a later tap is one on the card", listOf("status", "tap"), thenTap(battery, 3_000L) { click(battery) })
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/pills.png`. */
    @Test
    fun renderPills() {
        assumeTrue("Pass -Pisland.gallery to render the pills", System.getProperty("island.gallery") == "true")
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        listOf(0xFF5865F2, 0xFF25D366, 0xFFE0457B, 0xFFF38020).forEachIndexed { index, colour ->
            packages.setApplicationIcon("abcd"[index].toString(), ColorDrawable(colour.toInt()))
        }
        val rest = IslandSamples.snapshot(SampleState.IDLE)
        val connected = quiet.copy(bluetooth = false, wifi = 4, network = "5G", battery = BarBattery(93, style = BatteryStyle.LINE))
        val phone = display
        val hugging = IslandSettings(balancedSides = false)
        class Shot(val snapshot: IslandSnapshot, val facts: BarFacts, val settings: IslandSettings = IslandSettings(), val display: DisplaySpec = phone)
        val extras = connected.copy(vpn = true, bluetooth = true, battery = BarBattery(84))
        val shots = listOf(
            Shot(rest, extras),
            Shot(rest, extras.copy(wifi = null)),
            Shot(rest, connected.copy(wifi = null)),
            Shot(rest, extras.copy(apps = listOf("a", "b"))),
            Shot(rest, extras.copy(apps = listOf("a", "b"), showApps = false), hugging),
            Shot(rest, extras.copy(airplane = true, wifi = null)),
            Shot(rest, extras.copy(noService = true, wifi = null)),
            Shot(rest, extras, display = DevicePresets.leftHole),
            Shot(rest, extras, display = DevicePresets.rightHole),
            Shot(rest, extras, display = DevicePresets.wideNotch),
            Shot(rest, extras, display = DevicePresets.teardrop),
            Shot(rest, extras, display = DevicePresets.noCutout),
            Shot(rest, connected),
            Shot(rest, connected.copy(apps = listOf("a"))),
            Shot(rest, connected.copy(apps = listOf("a", "b", "c"))),
            Shot(rest, connected.copy(apps = listOf("a", "b", "c", "d"))),
            Shot(rest, connected.copy(apps = listOf("a", "b", "c", "d")), hugging),
            Shot(IslandSamples.snapshot(SampleState.COMPACT_MEDIA), connected.copy(apps = listOf("a", "b", "c", "d"))),
            Shot(IslandSamples.snapshot(SampleState.COMPACT_TIMER), busy.copy(battery = BarBattery(64))),
            Shot(IslandSamples.snapshot(SampleState.MULTIPLE), busy.copy(battery = BarBattery(12))),
            Shot(rest, busy.copy(network = "4G", hotspot = true)),
            Shot(rest, busy.copy(bluetooth = false, noService = true, wifi = 3, wifiOnline = false, dataSaver = true, battery = BarBattery(48))),
            Shot(rest, connected.copy(apps = listOf("a", "b", "c", "d")), display = DevicePresets.leftHole),
            Shot(rest, connected.copy(apps = listOf("a", "b", "c", "d")), display = DevicePresets.rightHole),
            Shot(rest, connected.copy(apps = listOf("a", "b", "c", "d")), display = DevicePresets.teardrop),
            Shot(rest, connected.copy(apps = listOf("a", "b", "c", "d")), display = DevicePresets.wideNotch),
            Shot(rest, connected.copy(apps = listOf("a", "b", "c", "d")), display = DevicePresets.noCutout),
        )
        val row = 200
        // The window holds this many rows at once.
        val pages = shots.chunked(5)
        var page by mutableStateOf(pages.first())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Column {
                for (shot in page) key(shot) {
                    Box(Modifier.height(row.dp).clipToBounds().wrapContentHeight(Alignment.Top, unbounded = true)) {
                        SceneFrame(shot.display, shot.snapshot, shot.settings, RecordingActions(), status = shot.facts)
                    }
                }
            }
        }
        val bitmap = Bitmap.createBitmap(display.widthPx, row * shots.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        pages.forEachIndexed { index, shown ->
            page = shown
            repeat(4) {
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(1_000L)
                Thread.sleep(100)
            }
            val part = Bitmap.createBitmap(display.widthPx, row * shown.size, Bitmap.Config.ARGB_8888)
            PixelCopy.request(compose.activity.window, Rect(0, 0, part.width, part.height), part, {}, Handler(Looper.getMainLooper()))
            shadowOf(Looper.getMainLooper()).idle()
            canvas.drawBitmap(part, 0f, (index * 5 * row).toFloat(), null)
        }
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, "pills.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun allOfItGoesTogetherWhenThePhoneShowsItsOwnBar() {
        var bar by mutableStateOf<BarFacts?>(busy)
        var settled: IslandLayout? = null
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, IslandSamples.snapshot(SampleState.IDLE), IslandSettings(showIdlePill = false), RecordingActions(), backdrop = false, status = bar) { settled = it } }
        fun rest() {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000L)
        }
        rest()
        assertEquals(2, settled!!.detached)
        bar = null
        rest()
        assertFalse(settled!!.visible)
        assertEquals("no bubble is left behind", 0, settled!!.detached)
        for (says in listOf("22:41", "Battery")) compose.onAllNodesWithContentDescription(says, substring = true).assertCountEquals(0)
    }

    @Test
    fun theCapsulesBesideAnActivityOpenTheirCardsAndLeaveThePillItsTouches() {
        val actions = RecordingActions()
        val snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        val layout = IslandLayouts.target(snapshot, display, IslandSettings(), false, status = busy)
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), actions, backdrop = false, status = busy) }
        fun gesture(touch: TouchInjectionScope.() -> Unit): List<String> {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000L)
            // A hold that opens nothing here must not swallow the tap after it.
            ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
            actions.events.clear()
            compose.onRoot().performTouchInput(touch)
            compose.mainClock.advanceTimeBy(100L)
            return actions.events.toList()
        }
        val (clock, battery) = layout.status!!.capsules
        assertEquals(listOf("clock"), gesture { click(Offset(clock.centerX, clock.centerY)) })
        assertEquals(listOf("status"), gesture { click(Offset(battery.centerX, battery.centerY)) })
        assertEquals("a pull is no pull on the activity", listOf("clock"), gesture { swipe(Offset(clock.centerX, 100f), Offset(clock.centerX, 300f), durationMillis = 100L) })
        assertEquals("nor is a hold", listOf("status"), gesture { down(Offset(battery.centerX, 100f)); advanceEventTime(1_000L); move(); up() })
        assertEquals("up to its edge the pill is the activity's", listOf("tap"), gesture { click(Offset(layout.pill.left + 2f, layout.pill.centerY)) })
        assertEquals(listOf("tap"), gesture { click(Offset(layout.pill.right - 2f, layout.pill.centerY)) })
        assertEquals("not a touch outside", 0, actions.outsides)

        val end = compose.onNodeWithContentDescription("Battery 30%, charging", substring = true)
        assertEquals(OPEN_STATUS_CARD, end.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
    }
}
