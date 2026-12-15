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
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The ready answers under a message that was pulled open, as they are drawn and tapped. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class ReplyChipsSceneTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private var display by mutableStateOf(DevicePresets.centerHole)
    private var snapshot by mutableStateOf(IslandSamples.snapshot(SampleState.IDLE))
    private var locked by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var generation by mutableStateOf(0)
    private val settings = IslandSettings()

    private val replies = ArrayList<String>()
    private val presses = ArrayList<String>()
    private val actions = object : IslandSceneActions by RecordingActions() {
        override fun onAction(sourceId: String, actionId: String) { presses += "$sourceId/$actionId" }
        override fun onReply(sourceId: String, actionId: String, text: String, fromChoice: Boolean) {
            replies += "$sourceId/$actionId/$text/$fromChoice"
        }
    }

    private fun opened(alert: IslandAlert, open: Boolean = true): IslandSnapshot =
        Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = alert.copy(sourceId = "case:chat")).copy(alertOpened = open)

    private fun show(next: IslandSnapshot, on: DisplaySpec = DevicePresets.centerHole, scale: Float = 1f, isLocked: Boolean = false) {
        display = on
        snapshot = next
        fontScale = scale
        locked = isLocked
        generation++
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2_000L)
    }

    private fun start() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            key(generation) { SceneFrame(display, snapshot, settings, actions, locked, backdrop = false, fontScale = fontScale) }
        }
    }

    private fun bounds(label: String): Rect? =
        compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().singleOrNull()?.boundsInRoot

    private fun chip(text: String) = "$REPLY_CHIP_SPOKEN $text"

    @Test
    fun aTapOnAnAnswerSendsThatAnswerThroughTheReplyButtonAndPressesNothingElse() {
        start()
        show(opened(IslandSamples.messageWithReplies()))
        compose.onNodeWithContentDescription(chip("Sounds good")).performTouchInput { click() }
        assertEquals(listOf("case:chat/action:0/Sounds good/true"), replies)
        assertTrue(presses.isEmpty())
    }

    @Test
    fun theAnswersStandInOrderOnTheSharedLeftEdgeBetweenTheTextAndTheButtons() {
        start()
        for ((name, preset) in listOf("pixel9ProXl" to DevicePresets.pixel9ProXl, "leftHole" to DevicePresets.leftHole, "compactPhone" to DevicePresets.compactPhone)) {
            show(opened(IslandSamples.messageWithReplies()), preset)
            val body = IslandLayouts.target(snapshot, display, settings).body
            val density = display.density
            val first = bounds(chip("On my way"))
            val second = bounds(chip("Sounds good"))
            val reply = bounds("Reply")
            assertNotNull(name, first)
            assertNotNull(name, second)
            assertNotNull(name, reply)
            assertEquals("$name: the first answer starts where the text starts", body.left, first!!.left, 1.5f)
            assertTrue("$name: in order", second!!.left >= first.right)
            assertEquals("$name: a small gap", IslandCards.REPLY_CHIP_GAP_DP * density, second.left - first.right, 1.5f)
            assertTrue("$name: above the buttons", first.bottom <= reply!!.top + 0.5f)
            assertTrue("$name: a finger's height", first.height >= 40f * density - 1f)
        }
    }

    @Test
    fun everyPresetKeepsEveryDrawnAnswerInsideTheCard() {
        start()
        for (preset in listOf(DevicePresets.pixel9ProXl, DevicePresets.leftHole, DevicePresets.compactPhone, DevicePresets.wideNotch, DevicePresets.foldableInner)) {
            for (scale in listOf(1f, 1.15f)) {
                show(opened(IslandSamples.messageWithReplies()), preset, scale)
                val body = IslandLayouts.target(snapshot, display.copy(fontScale = scale), settings).body
                val drawn = listOf("On my way", "Sounds good", "Can't talk now").mapNotNull { bounds(chip(it)) }
                assertTrue("at least one answer fits", drawn.isNotEmpty())
                drawn.forEach { assertTrue("${it.right} within ${body.right}", it.left >= body.left - 1.5f && it.right <= body.right + 1.5f) }
            }
        }
    }

    @Test
    fun thereAreNoAnswersBeforeThePopUpIsPulledOpenAndNoneOnALockedPhone() {
        start()
        show(opened(IslandSamples.messageWithReplies(), open = false))
        assertNull(bounds(chip("On my way")))
        show(opened(IslandSamples.messageWithReplies()), isLocked = true)
        assertNull(bounds(chip("On my way")))
        assertNotNull("the buttons of a public message stay", bounds("Mark as read"))
    }
}
