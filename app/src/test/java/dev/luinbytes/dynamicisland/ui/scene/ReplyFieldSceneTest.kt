package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.CardRowKind
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** The reply field of a pulled open message, as it is drawn, typed into and sent from. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class ReplyFieldSceneTest {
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
    private val typing = ArrayList<Boolean>()
    private var closes = 0
    private val recorded = RecordingActions()
    private val actions = object : IslandSceneActions by recorded {
        override fun onAction(sourceId: String, actionId: String) { presses += "$sourceId/$actionId" }
        override fun onReply(sourceId: String, actionId: String, text: String, fromChoice: Boolean) {
            replies += "$sourceId/$actionId/$text/$fromChoice"
        }
        override fun onReplyTyping(hasText: Boolean) { typing += hasText }
        override fun onReplyClose() { closes++ }
    }

    private fun opened(alert: IslandAlert, composing: Boolean = false): IslandSnapshot =
        Cases.snapshot(IslandPresentation.ALERT, emptyList(), alert = alert.copy(sourceId = "case:chat"))
            .copy(alertOpened = true, composing = composing)

    /** Shows [next] from scratch, as a pop up that has been up for a while. */
    private fun show(next: IslandSnapshot, on: DisplaySpec = DevicePresets.centerHole, scale: Float = 1f, isLocked: Boolean = false) {
        display = on
        fontScale = scale
        locked = isLocked
        generation++
        update(next)
    }

    /** The same pop up moves on to [next]: nothing is composed afresh, so what was typed stays. */
    private fun update(next: IslandSnapshot) {
        snapshot = next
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

    private fun field() = compose.onNodeWithTag(REPLY_FIELD_TAG, useUnmergedTree = true)

    private fun fieldThere() = compose.onAllNodesWithTag(REPLY_FIELD_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun fieldText(): String =
        field().fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    private fun type(text: String) {
        field().performTextInput(text)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300L)
    }

    @Test
    fun theButtonsGiveTheirRowToTheFieldAndTheAnswersStay() {
        start()
        show(opened(IslandSamples.messageToAnswer()))
        assertNotNull(bounds("Reply"))
        assertNotNull(bounds("Mark as read"))
        assertFalse(fieldThere())

        update(opened(IslandSamples.messageToAnswer(), composing = true))
        assertTrue(fieldThere())
        assertNull("the buttons are gone while typing", bounds("Mark as read"))
        assertNotNull("the ready answers stay above", bounds("$REPLY_CHIP_SPOKEN On my way"))
        assertNotNull(bounds(REPLY_CLOSE_SPOKEN))

        update(opened(IslandSamples.messageToAnswer()))
        assertFalse(fieldThere())
        assertNotNull("and come back when the field closes", bounds("Mark as read"))
    }

    @Test
    fun theRoundButtonClosesAnEmptyFieldAndSendsOnceThereIsText() {
        start()
        show(opened(IslandSamples.messageToAnswer(), composing = true))
        assertNotNull(bounds(REPLY_CLOSE_SPOKEN))
        assertNull(bounds(REPLY_SEND_SPOKEN))
        compose.onNodeWithContentDescription(REPLY_CLOSE_SPOKEN).performTouchInput { click() }
        assertEquals(1, closes)
        assertTrue(replies.isEmpty())

        type("See you at eight")
        assertNull(bounds(REPLY_CLOSE_SPOKEN))
        assertNotNull(bounds(REPLY_SEND_SPOKEN))
        compose.onNodeWithContentDescription(REPLY_SEND_SPOKEN).performTouchInput { click() }
        assertEquals(listOf("case:chat/action:0/See you at eight/false"), replies)
        assertEquals("closing was not asked for again", 1, closes)
        assertTrue("no button of the app was pressed", presses.isEmpty())
        assertTrue("a touch on the field or its button is never a tap on the card", "tap" !in recorded.events)
    }

    @Test
    fun theSendKeyOfTheKeyboardSendsAndDoesNothingOnAnEmptyField() {
        start()
        show(opened(IslandSamples.messageToAnswer(), composing = true))
        field().performImeAction()
        assertTrue(replies.isEmpty())
        type("   ")
        field().performImeAction()
        assertTrue("blanks are nothing to send", replies.isEmpty())
        assertNotNull("and the button still closes", bounds(REPLY_CLOSE_SPOKEN))
        type("OK")
        field().performImeAction()
        assertEquals(1, replies.size)
        assertTrue(replies.single().endsWith("/false"))
    }

    @Test
    fun theHostHearsThatThereIsTextAndNeverWhatItIs() {
        start()
        show(opened(IslandSamples.messageToAnswer(), composing = true))
        assertEquals("an empty field says so as it opens", listOf(false), typing)
        type("Hi")
        assertEquals(true, typing.last())
        assertTrue(typing.size >= 2)
    }

    @Test
    fun aReadyAnswerIsStillSentAtOnceBesideAnOpenField() {
        start()
        show(opened(IslandSamples.messageToAnswer(), composing = true))
        compose.onNodeWithContentDescription("$REPLY_CHIP_SPOKEN Sounds good").performTouchInput { click() }
        assertEquals(listOf("case:chat/action:0/Sounds good/true"), replies)
    }

    @Test
    fun anAnswerItsAppWantsEditedGoesIntoTheFieldAndIsNotSent() {
        start()
        show(opened(IslandSamples.messageToAnswer(editFirst = true)))
        assertNull("it is not offered as something a tap sends", bounds("$REPLY_CHIP_SPOKEN On my way"))
        compose.onNodeWithContentDescription("$REPLY_CHIP_EDIT_SPOKEN On my way").performTouchInput { click() }
        assertTrue("nothing is sent", replies.isEmpty())
        assertEquals("the Reply button is pressed for it, which opens the field or the app", listOf("case:chat/action:0"), presses)

        // The engine opens the field: the answer is waiting in it, to be changed.
        update(opened(IslandSamples.messageToAnswer(editFirst = true), composing = true))
        assertEquals("On my way", fieldText())
        assertEquals("the host hears there is text as the field opens", true, typing.last())
        assertNotNull(bounds(REPLY_SEND_SPOKEN))
        type(", five minutes")
        compose.onNodeWithContentDescription(REPLY_SEND_SPOKEN).performTouchInput { click() }
        assertEquals(listOf("case:chat/action:0/On my way, five minutes/false"), replies)

        // With the field open another answer replaces what is in it, and still sends nothing.
        compose.onNodeWithContentDescription("$REPLY_CHIP_EDIT_SPOKEN Sounds good").performTouchInput { click() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300L)
        assertEquals("Sounds good", fieldText())
        assertEquals(1, replies.size)
        assertEquals(1, presses.size)
    }

    @Test
    fun whatWasTypedIsStillThereWhenTheFieldComesBackOnTheSamePopUp() {
        start()
        show(opened(IslandSamples.messageToAnswer(), composing = true))
        type("Half a sentence")
        update(opened(IslandSamples.messageToAnswer()))
        assertFalse(fieldThere())
        update(opened(IslandSamples.messageToAnswer(), composing = true))
        assertEquals("Half a sentence", fieldText())
    }

    @Test
    fun theFieldSharesTheCardsEdgesAndTheCardKeepsItsSize() {
        start()
        for ((name, preset) in listOf(
            "pixel9ProXl" to DevicePresets.pixel9ProXl,
            "leftHole" to DevicePresets.leftHole,
            "compactPhone" to DevicePresets.compactPhone,
            "wideNotch" to DevicePresets.wideNotch,
            "foldableInner" to DevicePresets.foldableInner,
        )) {
            for (scale in listOf(1f, 1.15f)) {
                val buttons = opened(IslandSamples.messageToAnswer())
                val typed = opened(IslandSamples.messageToAnswer(), composing = true)
                val sized = preset.copy(fontScale = scale)
                val before = IslandLayouts.target(buttons, sized, settings)
                val after = IslandLayouts.target(typed, sized, settings)
                assertEquals("$name at $scale: the card does not move or grow", before, after)

                show(typed, preset, scale)
                val density = preset.density
                val body = after.body
                val fieldBounds = field().fetchSemanticsNode().boundsInRoot
                val round = bounds(REPLY_CLOSE_SPOKEN)!!
                val slack = (IslandCards.TOUCH_ROW_DP - IslandCards.PILL_BUTTON_DP) / 2f * density
                assertEquals("$name: the stadium starts on the shared left edge", body.left + IslandCards.REPLY_FIELD_PAD_DP * density, fieldBounds.left, 1.5f)
                assertEquals("$name: the circle ends on the shared right edge", body.right, round.right - slack, 1.5f)
                assertTrue("$name: a finger's size", round.width >= 48f * density - 1f && round.height >= 48f * density - 1f)
                assertTrue("$name: inside the card", round.bottom <= after.pill.bottom + 0.5f && fieldBounds.right < round.left + slack)
                val chip = bounds("$REPLY_CHIP_SPOKEN On my way")
                if (chip != null) assertTrue("$name: under the ready answers", chip.bottom <= round.top + 0.5f)
            }
        }
    }

    @Test
    fun thereIsNoFieldOnALockedPhoneWhateverTheSnapshotSays() {
        start()
        show(opened(IslandSamples.messageToAnswer(), composing = true), isLocked = true)
        assertFalse(fieldThere())
        assertNull(bounds(REPLY_CLOSE_SPOKEN))
        val stage = resolveStage(snapshot, IslandLayouts.target(snapshot, display, settings, locked = true), locked = true)!!
        assertFalse(stage.composing)
        assertFalse(stage.plan!!.rows.any { it.kind == CardRowKind.REPLY })
    }

    @Test
    fun theFieldIsNamedByTheAppsHintAndOffersToClose() {
        start()
        show(opened(IslandSamples.messageToAnswer(hint = "Text message"), composing = true))
        assertNotNull(bounds("Text message"))
        show(opened(IslandSamples.messageToAnswer(hint = null), composing = true))
        assertNotNull(bounds(REPLY_FIELD_HINT))
        val custom = field().fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf(REPLY_CLOSE_SPOKEN), custom.map { it.label })
        custom.single().action()
        assertEquals(1, closes)
    }

    @Test
    fun theFieldEndsShortOfTheCircleByTheDeclaredGap() {
        start()
        show(opened(IslandSamples.messageToAnswer(), composing = true))
        val target = bounds(REPLY_CLOSE_SPOKEN)!!
        val d = display.density
        val circleStart = target.center.x - IslandCards.PILL_BUTTON_DP * d / 2f
        // The text ends before its container does, by the padding and the room kept for the caret.
        val text = compose.onNodeWithTag(REPLY_FIELD_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val containerEnd = text.right + (IslandCards.REPLY_FIELD_PAD_DP + ReplyCaretRoom.value) * d
        assertEquals(IslandCards.REPLY_FIELD_GAP_DP, (circleStart - containerEnd) / d, 0.5f)
    }
}
