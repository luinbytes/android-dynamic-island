package dev.luinbytes.dynamicisland.sources.notification

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The buttons a phone app puts on its own call notification beside the one that ends the call,
 * and how the card of a call shows them. Real intents and real actions, so "the same button
 * under another label" is judged the way it is on a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CallControlsTest {
    private val pkg = "com.example.phone"
    private val call = Decision.Activity(IslandSourceKind.CALL, IslandTemplate.CALL)
    private val ongoing = NotificationFacts(
        key = "k",
        packageName = pkg,
        isOngoing = true,
        category = Notification.CATEGORY_CALL,
        template = NotificationFacts.TEMPLATE_CALL,
        title = "Sam Rivera",
    )
    private val ringing = ongoing.copy(callType = NotificationFacts.CALL_TYPE_INCOMING, hasAnswerIntent = true)

    private fun intent(action: String): PendingIntent = PendingIntent.getBroadcast(
        RuntimeEnvironment.getApplication(),
        0,
        Intent(action).setPackage(pkg),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private val hangUp = intent("hang-up")

    private fun action(label: String, intent: PendingIntent = intent("press-$label"), icon: Boolean = false): Notification.Action =
        Notification.Action.Builder(
            if (icon) Icon.createWithResource(RuntimeEnvironment.getApplication(), android.R.drawable.ic_menu_call) else null,
            label,
            intent,
        ).build()

    /** Parts the way the extractor makes them: every action in its place, the usable ones as buttons. */
    private fun parts(
        vararg actions: Notification.Action,
        hangUpIntent: PendingIntent? = hangUp,
        answerIntent: PendingIntent? = null,
        declineIntent: PendingIntent? = null,
    ) = NotificationParts(
        actions = actions.toList(),
        hangUpIntent = hangUpIntent,
        answerIntent = answerIntent,
        declineIntent = declineIntent,
        buttons = actions.mapIndexedNotNull { index, action ->
            if (!action.remoteInputs.isNullOrEmpty()) return@mapIndexedNotNull null
            val label = action.title.toString()
            NotificationButton(index, label, NotificationCards.guessCallRole(label), hasIcon = action.getIcon() != null)
        },
    )

    private fun card(facts: NotificationFacts, parts: NotificationParts): IslandContent =
        NotificationCards.activity(call, facts, parts, "Phone", NotificationImages(), 42L)

    @Test
    fun anAnsweredCallGainsThePhoneAppsOwnButtonsBeforeHangUp() {
        val actions = card(ongoing, parts(action("Speaker"), action("Mute"))).actions
        assertEquals(listOf("action:0", "action:1", NotificationCards.ACTION_HANG_UP), actions.map { it.id })
        assertEquals(listOf("Speaker", "Mute", "Hang up"), actions.map { it.label })
        assertEquals(
            listOf(IslandActionRole.NORMAL, IslandActionRole.NORMAL, IslandActionRole.DESTRUCTIVE),
            actions.map { it.role },
        )
        assertEquals(listOf(IslandGlyph.SPEAKER, IslandGlyph.MIC_OFF, IslandGlyph.PHONE_END), actions.map { it.glyph })
    }

    @Test
    fun aPhoneAppThatOffersOnlyHangUpShowsOnlyHangUp() {
        val actions = card(ongoing, parts()).actions
        assertEquals(listOf(NotificationCards.ACTION_HANG_UP), actions.map { it.id })
    }

    @Test
    fun atMostTwoExtrasInTheAppsOrder() {
        val actions = card(ongoing, parts(action("Keypad"), action("Speaker"), action("Mute"), action("Hold"))).actions
        assertEquals(listOf("Keypad", "Speaker", "Hang up"), actions.map { it.label })
    }

    @Test
    fun theSameIntentAsHangUpIsNotShownTwiceWhateverItIsCalled() {
        // A phone app that also lists its hang up as an ordinary action, in German and with a picture.
        val actions = card(ongoing, parts(action("Lautsprecher", icon = true), action("Auflegen", hangUp, icon = true))).actions
        assertEquals(listOf("action:0", NotificationCards.ACTION_HANG_UP), actions.map { it.id })
        assertEquals(1, actions.count { it.role == IslandActionRole.DESTRUCTIVE })
    }

    @Test
    fun theSameIntentAsAnswerOrDeclineIsLeftOutToo() {
        val answer = intent("answer")
        val decline = intent("decline")
        val parts = parts(action("Annehmen", answer, icon = true), action("Ablehnen", decline, icon = true), action("Speaker"), answerIntent = answer, declineIntent = decline)
        // Not ringing any more by its type, but the app has not yet dropped the two intents.
        val extras = card(ongoing, parts).actions.filter { it.id.startsWith(NotificationCards.ACTION_PREFIX) }
        assertEquals(listOf("Speaker"), extras.map { it.label })
    }

    @Test
    fun aRingingCallStaysDeclineAndAnswer() {
        val parts = parts(action("Message"), action("Speaker"), hangUpIntent = null, answerIntent = intent("answer"), declineIntent = intent("decline"))
        val actions = card(ringing, parts).actions
        assertEquals(listOf(NotificationCards.ACTION_DECLINE, NotificationCards.ACTION_ANSWER), actions.map { it.id })
    }

    @Test
    fun aButtonThatCannotBeDrawnIsLeftOffTheCard() {
        // No picture and no word the Island knows: a round button would be a blank circle.
        val actions = card(ongoing, parts(action("Lautsprecher"), action("Mute"))).actions
        assertEquals(listOf("Mute", "Hang up"), actions.map { it.label })
    }

    @Test
    fun aButtonInAnyLanguageIsDrawnWithTheAppsOwnPicture() {
        val control = card(ongoing, parts(action("Lautsprecher", icon = true))).actions.first()
        assertNull(control.glyph)
        val picture = control.icon as IslandIcon.Platform
        assertEquals(pkg, picture.packageName)
        // The label is kept word for word, for screen readers.
        assertEquals("Lautsprecher", control.label)
    }

    @Test
    fun aWordTheIslandKnowsIsDrawnWithItsOwnDrawingEvenWhenTheAppSentAPicture() {
        val control = card(ongoing, parts(action("Speaker", icon = true))).actions.first()
        assertEquals(IslandGlyph.SPEAKER, control.glyph)
        assertNull(control.icon)
    }

    @Test
    fun onlyALabelThatProvesTheStateFillsTheButton() {
        fun role(label: String) = card(ongoing, parts(action(label))).actions.first().role
        assertEquals(IslandActionRole.PRIMARY, role("Unmute"))
        assertEquals(IslandActionRole.PRIMARY, role("Resume"))
        assertEquals(IslandActionRole.NORMAL, role("Mute"))
        assertEquals(IslandActionRole.NORMAL, role("Hold"))
        // It can name the state or the action, so it proves nothing.
        assertEquals(IslandActionRole.NORMAL, role("Speaker off"))
        assertEquals(IslandActionRole.NORMAL, role("Speaker on"))
    }

    @Test
    fun aSemanticNumberNeverFillsACallButton() {
        // "Unmute" as a semantic number is about conversations and media, not the microphone.
        val parts = NotificationParts(
            hangUpIntent = hangUp,
            buttons = listOf(NotificationButton(0, "Mute", semantic = NotificationButton.SEMANTIC_UNMUTE)),
        )
        val control = card(ongoing, parts).actions.first()
        assertEquals(IslandActionRole.NORMAL, control.role)
        assertEquals(IslandGlyph.MIC_OFF, control.glyph)
    }

    @Test
    fun aReplyIsNeverACallButton() {
        val reply = Notification.Action.Builder(null, "Mute and reply", intent("reply"))
            .addRemoteInput(android.app.RemoteInput.Builder("text").build())
            .build()
        val actions = card(ongoing, parts(reply, action("Speaker"))).actions
        assertEquals(listOf("action:1", NotificationCards.ACTION_HANG_UP), actions.map { it.id })
    }

    @Test
    fun withoutCallStyleTheExtrasComeFirstAndEndingComesLast() {
        val plain = ongoing.copy(template = null)
        val parts = parts(action("End call"), action("Speaker"), action("Mute"), action("Keypad"), hangUpIntent = null)
        val actions = card(plain, parts).actions
        assertEquals(listOf("Speaker", "Mute", "End call"), actions.map { it.label })
        assertEquals(listOf("action:1", "action:2", "action:0"), actions.map { it.id })
        assertEquals(IslandActionRole.DESTRUCTIVE, actions.last().role)
        assertEquals(IslandGlyph.PHONE_END, actions.last().glyph)
    }

    @Test
    fun withoutCallStyleARingingCallIsOnlyItsTwoButtons() {
        val plain = ongoing.copy(template = null, hasAnswerIntent = true)
        val parts = parts(action("Message"), action("Decline"), action("Answer"), action("Speaker"), hangUpIntent = null)
        val actions = card(plain, parts).actions
        assertEquals(listOf("Decline", "Answer"), actions.map { it.label })
        assertEquals(listOf(IslandActionRole.DESTRUCTIVE, IslandActionRole.POSITIVE), actions.map { it.role })
    }

    @Test
    fun theWordsAreReadWhole() {
        assertEquals(IslandGlyph.MIC_OFF, NotificationCards.guessCallControl("Mute")?.glyph)
        assertEquals(IslandGlyph.MIC_OFF, NotificationCards.guessCallControl("UNMUTE mic")?.glyph)
        assertEquals(IslandGlyph.SPEAKER, NotificationCards.guessCallControl("Speaker")?.glyph)
        assertEquals(IslandGlyph.PAUSE, NotificationCards.guessCallControl("Hold call")?.glyph)
        assertEquals(IslandGlyph.KEYPAD, NotificationCards.guessCallControl("Keypad")?.glyph)
        assertEquals(IslandGlyph.KEYPAD, NotificationCards.guessCallControl("Dial pad")?.glyph)
        assertEquals(IslandGlyph.VIDEO, NotificationCards.guessCallControl("Video call")?.glyph)
        // Part of another word is not the word.
        assertNull(NotificationCards.guessCallControl("Commuter"))
        assertNull(NotificationCards.guessCallControl("Household"))
        assertNull(NotificationCards.guessCallControl("Message"))
        assertNull(NotificationCards.guessCallControl(""))
    }

    @Test
    fun theCallCardIsOtherwiseWhatItWas() {
        val content = card(ongoing, parts(action("Speaker")))
        assertEquals(IslandTemplate.CALL, content.template)
        assertEquals(IslandPalette.CALL, content.accent)
        // Its notification is private, as most are, so a locked phone does not name the caller.
        assertTrue(content.sensitive)
    }

    // region A press reaches the button that was drawn

    private fun shown(vararg actions: IslandAction) = IslandContent(
        template = IslandTemplate.CALL,
        icon = IslandIcon.Glyph(IslandGlyph.PHONE),
        accent = IslandPalette.CALL,
        title = "Sam Rivera",
        actions = actions.toList(),
    )

    @Test
    fun aPressIsForTheButtonThatWasDrawn() {
        val drawn = card(ongoing, parts(action("Speaker"), action("Mute")))
        val same = parts(action("Speaker"), action("Mute"))
        assertTrue(NotificationCards.isSameButton(drawn, "action:0", same))
        assertTrue(NotificationCards.isSameButton(drawn, "action:1", same))
        // The three CallStyle buttons have no place to lose.
        assertTrue(NotificationCards.isSameButton(drawn, NotificationCards.ACTION_HANG_UP, same))
    }

    @Test
    fun aPressIsRefusedWhenAnotherButtonTookThePlace() {
        val drawn = card(ongoing, parts(action("Speaker"), action("Mute")))
        val swapped = parts(action("Mute"), action("Speaker"))
        assertFalse(NotificationCards.isSameButton(drawn, "action:0", swapped))
        assertFalse(NotificationCards.isSameButton(drawn, "action:1", swapped))
        // The state changed under the finger: "Mute" became "Unmute", and a press meant for one must not do the other.
        assertFalse(NotificationCards.isSameButton(drawn, "action:1", parts(action("Speaker"), action("Unmute"))))
        // Gone altogether.
        assertFalse(NotificationCards.isSameButton(drawn, "action:1", parts(action("Speaker"))))
        // Not on the card at all.
        assertFalse(NotificationCards.isSameButton(shown(), "action:0", swapped))
        assertFalse(NotificationCards.isSameButton(drawn, "action:x", swapped))
    }

    // endregion
}
