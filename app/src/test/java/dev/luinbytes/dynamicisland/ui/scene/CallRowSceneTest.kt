package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.core.pendingKey
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The row of a call card with the phone app's own buttons before the one that ends the call. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class CallRowSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.centerHole)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var fontScale by mutableStateOf(1f)
    private var generation by mutableStateOf(0)
    private val settings = IslandSettings()
    private val actions = RecordingActions()

    private fun card(content: IslandContent) = Cases.snapshot(IslandPresentation.EXPANDED, listOf(content))

    private fun show(next: IslandSnapshot, on: DisplaySpec = DevicePresets.centerHole, scale: Float = 1f) {
        display = on
        snapshot = next
        fontScale = scale
        generation++
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2_000L)
    }

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(generation) { SceneFrame(display, snapshot, settings, actions, backdrop = false, fontScale = fontScale) }
        }
    }

    private fun bounds(label: String): Rect? =
        compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().singleOrNull()?.boundsInRoot

    private fun body() = IslandLayouts.target(snapshot, display.copy(fontScale = fontScale), settings).body

    @Test
    fun speakerMuteAndHangUpStandInTheAppsOrderAndEndAtTheCardsEdge() {
        start()
        show(card(IslandSamples.callWithControls()))
        val speaker = bounds("Speaker")!!
        val mute = bounds("Mute")!!
        val end = bounds("End call")!!
        assertTrue(speaker.right <= mute.left + 0.5f && mute.right <= end.left + 0.5f)
        assertEquals("one row", speaker.center.y, end.center.y, 0.5f)
        val density = display.density
        // 48 dp to the finger each, and the last 40 dp circle ends on the card's right edge.
        for (button in listOf(speaker, mute, end)) assertEquals(48f * density, button.width, 1f)
        assertEquals(body().right, end.right - 4f * density, 1.5f)
    }

    @Test
    fun aPressGoesToTheButtonUnderTheFinger() {
        start()
        show(card(IslandSamples.callWithControls()))
        compose.onNodeWithContentDescription("Mute").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(100L)
        compose.onNodeWithContentDescription("End call").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(100L)
        assertEquals(listOf("action:case:0:action:1", "action:case:0:action:2"), actions.events.filter { it.startsWith("action:") })
    }

    @Test
    fun aButtonThatWaitsForThePhoneAppCannotBePressedAgain() {
        start()
        show(card(IslandSamples.callWithControls()).copy(pendingActions = setOf(pendingKey("case:0", "action:1"))))
        compose.onNodeWithContentDescription("Mute").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(100L)
        assertTrue(actions.events.none { it.startsWith("action:") })
        compose.onNodeWithContentDescription("Speaker").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(100L)
        assertEquals(listOf("action:case:0:action:0"), actions.events.filter { it.startsWith("action:") })
    }

    @Test
    fun onEveryDisplayTheRowShowsWhatFitsAndNeverLosesTheButtonThatEndsTheCall() {
        start()
        val photo = Cases.incomingCall()
        val plain = IslandSamples.callWithControls()
        val withPhoto = plain.copy(icon = photo.icon, title = photo.title)
        var checked = 0
        for (preset in DevicePresets.all) for (content in listOf(plain, withPhoto)) for (scale in listOf(1f, 1.5f)) {
            show(card(content), preset, scale)
            val body = body()
            val name = "${preset.name} photo=${content === withPhoto} scale=$scale"
            val wanted = IslandCards.callButtonCount(body.width / preset.density, content === withPhoto, 3)
            val shown = listOf("Speaker", "Mute", "End call").map(::bounds)
            assertEquals(name, wanted, shown.count { it != null })
            val end = shown.last()
            assertTrue("$name: the button that ends the call is gone", end != null)
            // Given up from the front: Speaker goes before Mute does.
            if (shown[0] != null) assertTrue(name, shown[1] != null)
            val first = shown.firstNotNullOf { it }
            assertTrue("$name: a button left the card", first.left >= body.left - 0.5f && end!!.right <= body.right + 4f * preset.density + 1.5f)
            // The name keeps its room before the first button.
            val before = first.left - body.left - (if (content === withPhoto) 52f * preset.density else 0f)
            assertTrue("$name: ${before / preset.density} dp for the name", before >= 96f * preset.density - 1.5f)
            checked++
        }
        assertTrue(checked >= 40)
    }

    @Test
    fun aRingingCallKeepsBothButtonsHoweverNarrow() {
        start()
        for (preset in DevicePresets.all) {
            show(card(Cases.incomingCall()), preset, 1.5f)
            assertTrue(preset.name, bounds("Decline") != null && bounds("Answer") != null)
        }
    }
}
