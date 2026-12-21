package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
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

/** The unread stack on screen: its faces beside a live activity or alone, its card, and what a tap on each does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class UnreadSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.centerHole)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var locked by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var generation by mutableStateOf(0)
    private val settings = IslandSettings()
    private val actions = RecordingActions()

    private fun start(initial: IslandSnapshot, on: DisplaySpec = DevicePresets.centerHole) {
        compose.mainClock.autoAdvance = false
        display = on
        snapshot = initial
        compose.setContent {
            key(generation) { SceneFrame(display, snapshot, settings, actions, locked, backdrop = false, fontScale = fontScale) }
        }
        rest()
    }

    private fun show(next: IslandSnapshot, on: DisplaySpec = display, scale: Float = fontScale) {
        display = on
        snapshot = next
        fontScale = scale
        generation++
        rest()
    }

    private fun rest(millis: Long = 2_000L) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
    }

    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    private fun label(text: String) = compose.onNode(state(text)).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()

    private fun layout() = IslandLayouts.target(snapshot, display.copy(fontScale = fontScale), settings, locked)

    private fun faces() = compose.onNodeWithContentDescription("${snapshot.unreadStack!!.content.unread.size} unread").fetchSemanticsNode().boundsInRoot

    @Test
    fun besideMusicTheFacesSitOnTheFarSideAndATapOnThemOpensTheStack() {
        start(IslandSamples.withUnread(IslandSamples.unreadStack(), beside = IslandSamples.media()))

        val faces = faces()
        val pill = layout().pill
        assertTrue("on the far side of the camera: $faces in $pill", faces.left > pill.centerX)
        assertTrue("inside the pill: $faces in $pill", faces.right <= pill.right + 0.5f && faces.left >= pill.left - 0.5f)
        assertTrue(label("Compact"), label("Compact").endsWith("3 unread"))

        compose.onNodeWithContentDescription("3 unread").performTouchInput { click() }
        assertEquals(listOf("bubble:sample:unread"), actions.events)
    }

    @Test
    fun aloneTheStackIsItsOwnPillAndATapAnywhereOpensIt() {
        start(IslandSamples.withUnread(IslandSamples.unreadStack()))
        assertEquals("3 unread", label("Compact"))
        compose.onNode(state("Compact")).performTouchInput { click() }
        assertEquals(listOf("tap"), actions.events)
    }

    @Test
    fun afterThreeFacesTheRestAreANumberThatStillFitsThePill() {
        start(IslandSamples.withUnread(IslandSamples.unreadStack(), beside = IslandSamples.media()))
        val three = faces()
        show(IslandSamples.withUnread(IslandSamples.unreadStack("Mia", "Jordan", "Sam", "Alex", "Robin"), beside = IslandSamples.media()))
        val five = faces()
        assertTrue("room for +2 after the same three faces: $three then $five", five.width > three.width + 8f)
        assertTrue("$five in ${layout().pill}", five.right <= layout().pill.right + 0.5f)
        assertTrue(label("Compact"), label("Compact").endsWith("5 unread"))
    }

    private fun logos(count: Int) =
        compose.onAllNodesWithTag(FACE_LOGO_TAG, useUnmergedTree = true).assertCountEquals(count)

    @Test
    fun everyFaceSaysItsAppUnlessThePillAlreadyLeadsWithTheOnlyOne() {
        // The samples take turns between two apps.
        val two = IslandSamples.unreadStack(photo = true)
        val one = IslandSamples.unreadStack("Dana")
        start(IslandSamples.withUnread(two, beside = IslandSamples.media()))
        logos(3)
        show(IslandSamples.withUnread(two))
        logos(3)
        show(IslandSamples.withUnread(two, expanded = true))
        logos(3)

        show(IslandSamples.withUnread(one, beside = IslandSamples.media()))
        logos(1)
        show(IslandSamples.withUnread(one))
        logos(0)
        show(IslandSamples.withUnread(one, expanded = true))
        logos(1)
    }

    @Test
    fun theCardListsEachConversationAndATapOnARowOpensIt() {
        val stack = IslandSamples.unreadStack()
        start(IslandSamples.withUnread(stack, expanded = true))

        compose.onNodeWithContentDescription("Mia, Running 5 late, order me one?").assertExists()
        compose.onNodeWithContentDescription("Sam, are we still on for Friday").assertExists()
        compose.onNodeWithContentDescription("Reply to Mia").assertExists()
        compose.onNodeWithContentDescription("Clear").assertExists()

        compose.onNodeWithContentDescription("Jordan, Sent you the photos").performTouchInput { click() }
        val jordan = stack.unread.single { it.content.title == "Jordan" }
        assertEquals(listOf("action:sample:unread:${jordan.id}"), actions.events)
    }

    @Test
    fun theCardKeepsEveryRowAndItsButtonsInsideTheBodyOnEveryPhone() {
        start(IslandSamples.snapshot(SampleState.IDLE))
        val stack = IslandSamples.unreadStack("Mia", "Jordan", "Sam", "Alex")
        for (preset in DevicePresets.all) for (scale in listOf(1f, 1.15f)) {
            show(IslandSamples.withUnread(stack, expanded = true), preset, scale)
            val body = layout().body
            val name = "${preset.name} at $scale"
            val parts = listOf("Mia, Running 5 late, order me one?", "Jordan, Sent you the photos", "Sam, are we still on for Friday", "Reply to Mia", "Clear")
            for (part in parts) {
                val bounds = compose.onNodeWithContentDescription(part).fetchSemanticsNode().boundsInRoot
                assertTrue("$name: $part at $bounds in $body", bounds.bottom <= body.bottom + 0.5f && bounds.top >= body.top - 0.5f)
            }
            compose.onAllNodesWithContentDescription("Alex", substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun onALockedPhoneAPrivateConversationShowsNeitherNameNorWords() {
        locked = true
        val stack = IslandSamples.unreadStack(private = true)
        start(IslandSamples.withUnread(stack, beside = IslandSamples.media()))
        compose.onNodeWithContentDescription("3 unread").assertExists()

        show(IslandSamples.withUnread(stack, expanded = true))
        compose.onAllNodesWithContentDescription("Chat", substring = true).assertCountEquals(stack.unread.size)
        for (row in stack.unread) {
            compose.onAllNodesWithContentDescription(row.content.title, substring = true).assertCountEquals(0)
            compose.onAllNodesWithContentDescription(row.content.subtitle!!, substring = true).assertCountEquals(0)
        }
        compose.onAllNodesWithContentDescription("Reply to Mia").assertCountEquals(0)
    }
}
