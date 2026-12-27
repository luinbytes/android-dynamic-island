package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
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
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import org.junit.Assert.assertEquals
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

/** The phone's status bar in the resting pill and beside an activity. */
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
    fun itStandsAtTheEndsOfThePillAndGoesWhileACardIsOpen() {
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

        snapshot = IslandSamples.snapshot(SampleState.COMPACT_MEDIA)
        rest()
        compose.onNodeWithContentDescription(start).assertExists()
        compose.onNodeWithContentDescription("Battery 30%, charging", substring = true).assertExists()
    }

    @Test
    fun softPaddingMovesTheClockOutWithItsSideAndTouchesStillPartAtTheCamera() {
        val soft = IslandSettings(balancedSides = false)
        val facts = quiet.copy(apps = listOf("a", "b"))
        val actions = RecordingActions()
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, IslandSamples.snapshot(SampleState.IDLE), soft, actions, backdrop = false, status = facts) }
        fun click(x: Float): List<String> {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000L)
            actions.events.clear()
            compose.onRoot().performTouchInput { click(Offset(x, 100f)) }
            compose.mainClock.advanceTimeBy(100L)
            return actions.events.toList()
        }
        val pill = IslandLayouts.home(display, soft, facts).pill
        val camera = IslandLayouts.home(display, soft, facts).sensor!!
        val gap = IslandSizing.CONTENT_GAP_DP * display.density
        val pad = IslandSizing.STATUS_PAD_DP * display.density
        click(camera.centerX)
        val clock = compose.onNodeWithContentDescription("22:41, notifications from 2 apps").fetchSemanticsNode().boundsInRoot
        val battery = compose.onNodeWithContentDescription("Battery 30%, charging", substring = true).fetchSemanticsNode().boundsInRoot
        assertEquals("the clock is at the end of the pill", pill.left + pad, clock.left, 1.5f)
        assertEquals("the battery's side is as it was, at the end", pill.right - pad, battery.right, 1.5f)
        assertEquals("and against the camera", camera.right + gap, battery.left, 1.5f)
        val spare = camera.left - gap - clock.right
        assertTrue("the spare room is between the clock and the camera: $spare", spare > GestureRules.HIT_SLOP_DP * display.density)

        assertEquals("the pill answers up to its end", listOf("clock"), click(pill.left + 2f))
        assertEquals("as does the spare room", listOf("clock"), click(clock.right + spare / 2f))
        assertEquals("the clock's side ends at the camera", listOf("clock"), click(camera.centerX - 4f))
        assertEquals(listOf("swipe:DOWN"), click(camera.centerX + 4f))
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
    fun theRestingPillAnswersAsAStatusBar() {
        val actions = RecordingActions()
        val glance = IslandGlance(date = "Sun 27 Dec", batteries = listOf(IslandGlance.Battery(IslandGlance.Device.PHONE, 48)))
        val snapshot = IslandSamples.snapshot(SampleState.IDLE).copy(glance = glance.source(1L))
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), actions, backdrop = false, status = busy) }
        fun gesture(touch: TouchInjectionScope.() -> Unit): List<String> {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(2_000L)
            actions.events.clear()
            compose.onRoot().performTouchInput(touch)
            compose.mainClock.advanceTimeBy(100L)
            return actions.events.toList()
        }
        val clock = Offset(480f, 100f)
        val battery = Offset(900f, 100f)
        assertEquals("a tap opens the Island, never the phone's shade", listOf("clock"), gesture { click(clock) })
        assertEquals(listOf("swipe:DOWN"), gesture { click(battery) })
        assertEquals("before the finger lifts", listOf("swipe:DOWN"), gesture { down(battery); moveBy(Offset(0f, 70f)) })
        assertEquals(emptyList<String>(), gesture { up() })
        assertEquals(listOf("swipe:LEFT"), gesture { swipe(battery, clock, durationMillis = 100L) })
        assertEquals("a push up is nothing", emptyList<String>(), gesture { swipe(clock, clock.copy(y = 5f), durationMillis = 100L) })
        assertEquals("a pull that Android takes away", listOf("swipe:DOWN"), gesture { down(battery); moveBy(Offset(0f, 40f)); cancel() })
        assertEquals("on the clock's side every touch is for the notifications", listOf("clock"), gesture { down(clock); moveBy(Offset(0f, 70f)) })
        assertEquals(emptyList<String>(), gesture { up() })
        assertEquals(listOf("clock"), gesture { swipe(clock, battery, durationMillis = 100L) })
        assertEquals(listOf("clock"), gesture { down(clock); moveBy(Offset(0f, 40f)); cancel() })
        assertEquals("a touch that Android takes away", emptyList<String>(), gesture { down(clock); cancel() })
    }

    @Test
    fun theSecondTapOfADoubleTapDoesNotLandOnTheCardTheBarOpened() {
        val glance = IslandGlance(date = "Sun 27 Dec", batteries = listOf(IslandGlance.Battery(IslandGlance.Device.PHONE, 48)))
        val resting = IslandSamples.snapshot(SampleState.IDLE).copy(glance = glance.source(1L))
        var snapshot by mutableStateOf(resting)
        val recorded = RecordingActions()
        // As the app does it: the card is there at once.
        val actions = object : IslandSceneActions by recorded {
            override fun onClockTap() {
                recorded.onClockTap()
                snapshot = resting.withRestCard(resting.glance!!)
            }

            override fun onSwipe(direction: IslandSwipe) = recorded.onSwipe(direction).also { snapshot = resting.withRestCard(resting.glance!!) }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent { SceneFrame(display, snapshot, IslandSettings(), actions, backdrop = false, status = busy) }
        fun rest(millis: Long) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(millis)
            ShadowSystemClock.advanceBy(Duration.ofMillis(millis))
            compose.waitForIdle()
        }
        val clock = Offset(480f, 100f)
        val battery = Offset(900f, 100f)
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
        assertEquals("a tap", listOf("swipe:DOWN"), thenTap(battery, 100L) { click(battery) })
        assertEquals("a pull", listOf("swipe:DOWN"), thenTap(battery, 100L) { down(battery); moveBy(Offset(0f, 70f)); up() })
        assertEquals("a swipe sideways", listOf("swipe:LEFT"), thenTap(battery, 100L) { swipe(battery, clock, durationMillis = 100L) })
        assertEquals("a tap on the clock's side", listOf("clock"), thenTap(clock, 100L) { click(clock) })
        assertEquals("a later tap is one on the card", listOf("swipe:DOWN", "tap"), thenTap(battery, 3_000L) { click(battery) })
    }

    /** For looking at. Run with `-Pisland.gallery` and open `build/island-status-bar/pills.png`. */
    @Test
    fun renderPills() {
        assumeTrue("Pass -Pisland.gallery to render the pills", System.getProperty("island.gallery") == "true")
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        listOf(0xFF5865F2, 0xFF25D366, 0xFFE0457B, 0xFFF38020).forEachIndexed { index, colour ->
            packages.setApplicationIcon("abcd"[index].toString(), ColorDrawable(colour.toInt()))
        }
        val shots: List<Pair<IslandSnapshot, BarFacts>> = listOf(
            IslandSamples.snapshot(SampleState.IDLE) to quiet,
            IslandSamples.snapshot(SampleState.IDLE) to busy,
            IslandSamples.snapshot(SampleState.COMPACT_MEDIA) to busy,
            IslandSamples.snapshot(SampleState.COMPACT_TIMER) to busy.copy(battery = BarBattery(64)),
            IslandSamples.snapshot(SampleState.MULTIPLE) to busy.copy(battery = BarBattery(12)),
            IslandSamples.snapshot(SampleState.IDLE) to busy.copy(bluetooth = false, hotspot = true, network = "4G"),
            IslandSamples.snapshot(SampleState.IDLE) to busy.copy(bluetooth = false, noService = true, wifi = 3, wifiOnline = false, dataSaver = true, battery = BarBattery(48)),
        )
        val row = 200
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Column {
                for ((snapshot, facts) in shots) {
                    Box(Modifier.height(row.dp).clipToBounds().wrapContentHeight(Alignment.Top, unbounded = true)) {
                        SceneFrame(display, snapshot, IslandSettings(), RecordingActions(), status = facts)
                    }
                }
            }
        }
        repeat(4) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_000L)
            Thread.sleep(100)
        }
        val window = compose.activity.window
        val bitmap = Bitmap.createBitmap(display.widthPx, row * shots.size, Bitmap.Config.ARGB_8888)
        PixelCopy.request(window, Rect(0, 0, bitmap.width, bitmap.height), bitmap, {}, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val out = File("build/island-status-bar").apply { mkdirs() }
        File(out, "pills.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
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
            actions.events.clear()
            compose.onRoot().performTouchInput(touch)
            compose.mainClock.advanceTimeBy(100L)
            return actions.events.toList()
        }
        val (clock, battery) = layout.status!!.capsules
        assertEquals(listOf("clock"), gesture { click(Offset(clock.centerX, clock.centerY)) })
        assertEquals(listOf("status"), gesture { click(Offset(battery.centerX, battery.centerY)) })
        assertEquals("up to its edge the pill is the activity's", listOf("tap"), gesture { click(Offset(layout.pill.left + 2f, layout.pill.centerY)) })
        assertEquals(listOf("tap"), gesture { click(Offset(layout.pill.right - 2f, layout.pill.centerY)) })
        assertEquals("not a touch outside", 0, actions.outsides)

        val end = compose.onNodeWithContentDescription("Battery 30%, charging", substring = true)
        assertEquals(OPEN_STATUS_CARD, end.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
    }
}
