package dev.luinbytes.dynamicisland.core

import android.app.Application
import dev.luinbytes.dynamicisland.IslandRuntime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * The reply field of a pulled open message: when the engine opens and closes it, what each
 * gesture does while it is open, how long it may be left alone, and that an answer is only
 * ever handed to the app that asked for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IslandTypedReplyTest {
    private val engine = IslandStateEngine
    private val snapshot get() = engine.snapshot

    /** An adapter that records what reaches it. */
    private class Owner : IslandAdapter {
        override val idPrefix = "case"
        val opened = ArrayList<String>()
        val pressed = ArrayList<String>()
        val replies = ArrayList<String>()
        var takesReplies = true
        override fun start(context: android.content.Context) = Unit
        override fun performAction(sourceId: String, actionId: String): Boolean {
            pressed += "$sourceId/$actionId"
            return true
        }
        override fun open(sourceId: String): Boolean {
            opened += sourceId
            return true
        }
        override fun reply(sourceId: String, actionId: String, text: String, fromChoice: Boolean): Boolean {
            replies += "$sourceId/$actionId/$text/$fromChoice"
            if (takesReplies) IslandStateEngine.dismissAlert("alert")
            return takesReplies
        }
    }

    private val owner = Owner()
    private var unhook: (() -> Unit)? = null

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandLog.clear()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        IslandRuntime.adaptersForTest = listOf(owner)
        IslandRuntime.lockedForTest = false
        IslandInteractor.canTypeForTest = true
        // The runtime follows the field as it does in the app, where it listens to every snapshot.
        unhook = engine.addListener(IslandRuntime::trackReply)
    }

    @After
    fun tearDown() {
        IslandInteractor.touch(false)
        engine.reset()
        unhook?.invoke()
        IslandRuntime.trackReply(engine.snapshot)
        IslandRuntime.adaptersForTest = null
        IslandRuntime.lockedForTest = null
        IslandInteractor.canTypeForTest = null
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun pass(millis: Long) = ShadowLooper.idleMainLooper(millis, TimeUnit.MILLISECONDS)

    private fun content(title: String) = IslandContent(
        template = IslandTemplate.MESSAGE,
        icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
        accent = IslandPalette.INFO,
        title = title,
        subtitle = "Running late",
    )

    private fun message(
        id: String = "alert",
        freeForm: Boolean = true,
        urgent: Boolean = false,
        reply: Boolean = true,
        suggestions: List<String> = emptyList(),
    ) = IslandAlert(
        id,
        content(id),
        sourceId = "case:chat",
        urgent = urgent,
        detail = content("$id in full").copy(
            actions = listOf(IslandAction("action:0", "Reply"), IslandAction("action:1", "Mark as read")),
            reply = IslandReply("action:0", freeForm = freeForm, suggestions = suggestions).takeIf { reply },
        ),
    )

    /** A message pulled open with its reply field open. */
    private fun typing(alert: IslandAlert = message()) {
        engine.postAlert(alert)
        assertTrue(engine.openAlert(alert.id))
        assertTrue(IslandInteractor.action("case:chat", "action:0"))
        assertTrue(snapshot.composing)
    }

    private fun log() = IslandLog.lines().joinToString("\n")

    // region Engine

    @Test
    fun theFieldOnlyOpensOnAPulledOpenPopUpWhoseAppTakesTypedText() {
        assertFalse("nothing showing", engine.beginReply())
        engine.postAlert(message())
        assertFalse("still a glance", engine.beginReply())
        assertTrue(engine.openAlert("alert"))
        assertFalse(snapshot.composing)
        assertTrue(engine.beginReply())
        assertTrue(snapshot.composing)
        assertTrue(snapshot.alertOpened)
        assertFalse("already open", engine.beginReply())

        engine.reset()
        engine.postAlert(message(freeForm = false, suggestions = listOf("Yes")))
        engine.openAlert("alert")
        assertFalse("its app takes only its own answers", engine.beginReply())
        engine.reset()
        engine.postAlert(message(reply = false))
        engine.openAlert("alert")
        assertFalse("no reply at all", engine.beginReply())
    }

    @Test
    fun aPopUpThatArrivesWhileTypingWaitsItsTurn() {
        typing()
        engine.postAlert(IslandAlert("other", content("other")))
        assertEquals("alert", snapshot.alert?.id)
        assertTrue(snapshot.composing)
        assertEquals(2, engine.alerts.size)
        assertTrue(engine.endReply())
        assertEquals("the pop up stays, pulled open, with its buttons", "alert", snapshot.alert?.id)
        assertTrue(snapshot.alertOpened)
        assertFalse(snapshot.composing)
    }

    @Test
    fun aCallOrAnAlarmTakesTheIslandAndClosesTheField() {
        typing()
        engine.postAlert(IslandAlert("call", content("call"), urgent = true))
        assertEquals("call", snapshot.alert?.id)
        assertFalse(snapshot.composing)
        assertFalse(engine.isComposing)
        assertEquals("the message waits behind it", listOf("call", "alert"), engine.alerts.map { it.id })
    }

    @Test
    fun theFieldGoesWithItsPopUpAndWithEverythingElseThatEndsIt() {
        typing()
        engine.dismissAlert("alert")
        assertFalse(snapshot.composing)
        assertFalse(engine.isComposing)

        typing()
        engine.clearAlerts()
        assertFalse(engine.isComposing)

        typing()
        engine.reset()
        assertFalse(engine.isComposing)
        assertFalse(snapshot.composing)

        // The app posts again and no longer takes an answer: the field has nothing to send to.
        typing()
        engine.postAlert(message(reply = false))
        assertEquals("alert", snapshot.alert?.id)
        assertFalse(snapshot.composing)
        assertFalse(engine.isComposing)
    }

    @Test
    fun theSamePopUpUpdatingKeepsTheFieldOpen() {
        typing()
        engine.postAlert(message())
        assertTrue(snapshot.composing)
        assertTrue(snapshot.alertOpened)
    }

    @Test
    fun aCollapseLeavesThePopUpAndItsFieldAlone() {
        typing()
        engine.collapse()
        assertTrue(snapshot.composing)
    }

    @Test
    fun theFloorOfAFullscreenAppTakesTheFieldWithItsPopUp() {
        typing()
        engine.setFloor(IslandPriority.STALE + 1)
        assertNull(snapshot.alert)
        assertFalse(engine.isComposing)
    }

    // endregion

    // region Gestures

    @Test
    fun theReplyButtonOpensTheFieldAndPressesNothingOnTheApp() {
        typing()
        assertTrue(owner.pressed.isEmpty())
        assertTrue(owner.opened.isEmpty())
        val log = log()
        assertTrue(log, log.contains("reply field opened=true"))
    }

    @Test
    fun anotherButtonOnTheSamePopUpStillGoesToItsApp() {
        engine.postAlert(message())
        engine.openAlert("alert")
        assertTrue(IslandInteractor.action("case:chat", "action:1"))
        assertEquals(listOf("case:chat/action:1"), owner.pressed)
        assertFalse(snapshot.composing)
    }

    @Test
    fun whereTheKeyboardCannotComeTheButtonGoesToItsAppAsBefore() {
        IslandInteractor.canTypeForTest = false
        engine.postAlert(message())
        engine.openAlert("alert")
        assertTrue(IslandInteractor.action("case:chat", "action:0"))
        assertFalse(snapshot.composing)
        assertEquals("the app decides what its button does: it opens the conversation", listOf("case:chat/action:0"), owner.pressed)
        assertTrue(log(), log().contains("reply field not opened: the keyboard is not available"))
    }

    @Test
    fun theFieldNeverOpensOnALockedPhone() {
        engine.postAlert(message())
        engine.openAlert("alert")
        IslandRuntime.lockedForTest = true
        assertFalse(IslandInteractor.beginReply())
        assertFalse(snapshot.composing)
        assertTrue(log(), log().contains("the phone is locked"))
    }

    @Test
    fun theFieldNeverOpensWithReplyFromPopUpsOff() {
        engine.postAlert(message())
        engine.openAlert("alert")
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, quickReply = false))
        assertFalse(IslandInteractor.beginReply())
        assertFalse(snapshot.composing)
    }

    @Test
    fun aTapAndAHoldDoNotOpenTheAppWhileTyping() {
        typing()
        IslandInteractor.tap()
        IslandInteractor.longPress()
        assertTrue(owner.opened.isEmpty())
        assertTrue(snapshot.composing)
        assertEquals("alert", snapshot.alert?.id)
    }

    @Test
    fun aKeyOnTheKeyboardIsATouchOutsideAndMustNotCloseTheField() {
        typing()
        // Not known whether the keyboard is up: every outside touch may be a key.
        IslandInteractor.outsideTouch()
        assertTrue(snapshot.composing)
        IslandRuntime.noteReplyKeyboard(true)
        IslandInteractor.outsideTouch()
        assertTrue(snapshot.composing)
        assertNotNull(snapshot.alert)
    }

    @Test
    fun aTouchOutsideWithTheKeyboardDownAndNothingTypedClosesTheFieldAndThePopUp() {
        typing()
        IslandRuntime.noteReplyKeyboard(true)
        IslandRuntime.noteReplyKeyboard(false)
        IslandInteractor.outsideTouch()
        assertFalse(snapshot.composing)
        assertNull("as a touch outside closes any pulled open pop up", snapshot.alert)
    }

    @Test
    fun aTouchOutsideNeverThrowsAwayWhatWasTyped() {
        typing()
        IslandInteractor.typing(true)
        IslandRuntime.noteReplyKeyboard(false)
        IslandInteractor.outsideTouch()
        IslandInteractor.touchBeside()
        assertTrue(snapshot.composing)
        assertNotNull(snapshot.alert)
    }

    @Test
    fun aTouchBesideTheBodyClosesAnEmptyField() {
        typing()
        IslandInteractor.touchBeside()
        assertFalse(snapshot.composing)
        assertNull(snapshot.alert)
    }

    @Test
    fun aSwipeUpClosesTheFieldAndDismissesThePopUp() {
        typing()
        IslandInteractor.typing(true)
        assertTrue(IslandInteractor.swipe(IslandSwipe.UP))
        assertFalse(engine.isComposing)
        assertNull(snapshot.alert)
    }

    @Test
    fun aSidewaysSwipeDismissesAnEmptyFieldButNeverOneWithText() {
        typing()
        IslandInteractor.typing(true)
        assertFalse("dropped, the body springs back", IslandInteractor.swipe(IslandSwipe.LEFT))
        assertFalse(IslandInteractor.swipe(IslandSwipe.RIGHT))
        assertTrue(snapshot.composing)
        IslandInteractor.typing(false)
        assertTrue(IslandInteractor.swipe(IslandSwipe.LEFT))
        assertNull(snapshot.alert)
        assertFalse(engine.isComposing)
    }

    @Test
    fun aPullDownChangesNothingWhileTyping() {
        typing()
        assertTrue(IslandInteractor.swipe(IslandSwipe.DOWN))
        assertTrue(snapshot.composing)
    }

    @Test
    fun closingTheFieldLeavesThePopUpWithItsButtons() {
        typing()
        assertTrue(IslandInteractor.endReply("close button"))
        assertFalse(snapshot.composing)
        assertTrue(snapshot.alertOpened)
        assertFalse("nothing to close twice", IslandInteractor.endReply("again"))
    }

    // endregion

    // region Sending

    @Test
    fun aTypedAnswerGoesToTheAppAndTheFieldGoesWithThePopUp() {
        typing()
        assertTrue(IslandInteractor.reply("case:chat", "action:0", "See you at eight", fromChoice = false))
        assertEquals(listOf("case:chat/action:0/See you at eight/false"), owner.replies)
        assertNull(snapshot.alert)
        assertFalse(engine.isComposing)
        val log = log()
        assertTrue(log, log.contains("via typed sent=true"))
        assertFalse("never the words", log.contains("See you") || log.contains("eight"))
    }

    @Test
    fun anAnswerTheAppDidNotTakeStaysInItsField() {
        owner.takesReplies = false
        typing()
        assertFalse(IslandInteractor.reply("case:chat", "action:0", "See you at eight", fromChoice = false))
        assertTrue("the field stays, with what was typed", snapshot.composing)
        assertNotNull(snapshot.alert)
    }

    @Test
    fun typedWordsNeverReachAnAppWithoutAnOpenField() {
        engine.postAlert(message())
        engine.openAlert("alert")
        assertFalse(IslandInteractor.reply("case:chat", "action:0", "Hello", fromChoice = false))
        assertTrue(engine.beginReply())
        assertFalse("blank", IslandInteractor.reply("case:chat", "action:0", "   ", fromChoice = false))
        assertFalse("another activity", IslandInteractor.reply("case:other", "action:0", "Hello", fromChoice = false))
        assertFalse("another button", IslandInteractor.reply("case:chat", "action:1", "Hello", fromChoice = false))
        IslandRuntime.lockedForTest = true
        assertFalse("locked", IslandInteractor.reply("case:chat", "action:0", "Hello", fromChoice = false))
        assertTrue(owner.replies.isEmpty())
    }

    // endregion

    // region Time

    @Test
    fun thePopUpNeverLeavesByItsOwnClockWhileTyping() {
        val alert = message()
        assertEquals("until closed", 0L, IslandRuntime.alertStayMs(alert, opened = true, autoCollapseSeconds = 6, popUpSeconds = 4, composing = true))
        assertEquals(0L, IslandRuntime.alertStayMs(alert.copy(untilDismissed = true), opened = true, autoCollapseSeconds = 6, popUpSeconds = 4, composing = true))
        assertEquals("and gets a full stay again afterwards", 6_000L, IslandRuntime.alertStayMs(alert, opened = true, autoCollapseSeconds = 6, popUpSeconds = 4))
    }

    @Test
    fun anEmptyFieldLeftAloneClosesAfterTwentySeconds() {
        assertEquals(20_000L, IslandRuntime.replyIdleMs(hasText = false))
        typing()
        pass(19_000L)
        assertTrue(snapshot.composing)
        pass(1_500L)
        assertFalse(snapshot.composing)
        assertTrue("the pop up is still there to be read", snapshot.alertOpened)
        assertTrue(log(), log().contains("reply field left alone"))
    }

    @Test
    fun aFieldWithTextIsGivenAMinuteBetweenKeys() {
        assertEquals(60_000L, IslandRuntime.replyIdleMs(hasText = true))
        typing()
        pass(15_000L)
        IslandInteractor.typing(true)
        pass(59_000L)
        assertTrue(snapshot.composing)
        // Every key starts the minute again.
        IslandInteractor.typing(true)
        pass(59_000L)
        assertTrue(snapshot.composing)
        pass(1_500L)
        assertFalse(snapshot.composing)
    }

    @Test
    fun nothingClosesUnderAFingerAndTheTimeStartsAgainWhenItLifts() {
        typing()
        pass(15_000L)
        IslandInteractor.touch(true)
        pass(30_000L)
        assertTrue(snapshot.composing)
        IslandInteractor.touch(false)
        pass(19_000L)
        assertTrue(snapshot.composing)
        pass(1_500L)
        assertFalse(snapshot.composing)
    }

    @Test
    fun whatIsKnownAboutOneFieldIsForgottenWithIt() {
        typing()
        IslandInteractor.typing(true)
        IslandRuntime.noteReplyKeyboard(true)
        assertTrue(IslandRuntime.replyHasText)
        assertEquals(true, IslandRuntime.replyKeyboardShown)
        IslandInteractor.endReply("close button")
        assertFalse(IslandRuntime.replyHasText)
        assertNull(IslandRuntime.replyKeyboardShown)
        // And a report that arrives late changes nothing.
        IslandInteractor.typing(true)
        IslandRuntime.noteReplyKeyboard(true)
        assertFalse(IslandRuntime.replyHasText)
        assertNull(IslandRuntime.replyKeyboardShown)
    }

    @Test
    fun theDebugReportSaysWhatHappenedAndNeverWhatWasSaid() {
        typing(message(suggestions = listOf("On my way")))
        IslandInteractor.typing(true)
        IslandInteractor.reply("case:chat", "action:0", "Bring the tickets", fromChoice = false)
        val log = log()
        assertTrue(log, log.contains("reply field opened on"))
        assertFalse(log.contains("Bring") || log.contains("tickets") || log.contains("On my way") || log.contains("Running late"))
    }

    @Test
    fun aReadyAnswerIsNotSentOnceReplyFromPopUpsIsOff() {
        engine.postAlert(message(suggestions = listOf("On my way")))
        assertTrue(engine.openAlert("alert"))
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, quickReply = false))

        assertFalse(IslandInteractor.reply("case:chat", "action:0", "On my way", fromChoice = true))
        assertTrue(owner.replies.isEmpty())
    }

    @Test
    fun switchingReplyFromPopUpsOffTakesTheAnswersOffWhatIsShowingAndWaiting() {
        engine.postAlert(message(suggestions = listOf("On my way")))
        engine.postAlert(message(id = "second", suggestions = listOf("Yes")))
        assertTrue(engine.openAlert("alert"))

        IslandRuntime.dropRepliesFromAlerts()

        assertEquals(listOf("alert", "second"), engine.alerts.map { it.id })
        assertTrue(engine.alerts.all { it.detail != null && it.detail?.reply == null })
        assertNull(snapshot.alert?.detail?.reply)
        // The buttons the app gave stay.
        assertEquals(2, snapshot.alert?.detail?.actions?.size)
    }

    // endregion
}
