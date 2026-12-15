package dev.luinbytes.dynamicisland.sources.notification

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Process
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.core.redactedForLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The reply button of a message notification: what is read from it, and which ready answers a
 * pulled open pop up may offer. Driven with real notifications through the real extractor.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationReplyTest {
    private val pkg = "com.example.chat"
    private val unlocked = LockScreenFacts()
    private val locked = LockScreenFacts(locked = true)

    private fun intent(name: String, mutable: Boolean = true): PendingIntent = PendingIntent.getBroadcast(
        RuntimeEnvironment.getApplication(),
        name.hashCode(),
        Intent(name).setPackage(pkg),
        if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
    )

    private fun input(
        vararg choices: String,
        freeForm: Boolean = true,
        key: String = "reply_text",
        editFirst: Boolean = false,
    ): RemoteInput = RemoteInput.Builder(key)
        .setLabel("Message")
        .setAllowFreeFormInput(freeForm)
        .apply { if (choices.isNotEmpty()) setChoices(choices) }
        .apply { if (editFirst) setEditChoicesBeforeSending(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED) }
        .build()

    private fun replyAction(input: RemoteInput, mutable: Boolean = true, allowGenerated: Boolean = true, title: String = "Reply") =
        Notification.Action.Builder(null, title, intent(title, mutable))
            .addRemoteInput(input)
            .setAllowGeneratedReplies(allowGenerated)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
            .build()

    private fun plain(title: String) = Notification.Action.Builder(null, title, intent(title, mutable = false)).build()

    private fun message(vararg actions: Notification.Action, public: Boolean = true): ExtractedNotification {
        val notification = Notification.Builder(RuntimeEnvironment.getApplication(), "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Priya Raman")
            .setContentText("Running ten minutes late")
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(if (public) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE)
            .apply { actions.forEach { addAction(it) } }
            .build()
        val sbn = StatusBarNotification(pkg, pkg, 1, null, 10_001, 0, 0, notification, Process.myUserHandle(), 1_000L)
        return NotificationExtractor.extract(sbn, RankingFacts(importance = 4))!!
    }

    private fun detail(
        extracted: ExtractedNotification,
        lock: LockScreenFacts = unlocked,
        replies: NotificationCards.ReplyOptions = NotificationCards.ReplyOptions(),
    ): IslandContent? {
        val glance = NotificationCards.popUp(extracted.facts, extracted.parts, "Chat", null, lock)
        return NotificationCards.popUpDetail(glance, extracted.parts, lock, replies)
    }

    // region Extraction

    @Test
    fun aReplyActionWithChoicesIsReadAsNumbersAndNeverAsWords() {
        val extracted = message(plain("Mark as read"), replyAction(input("Zebra", "Quokka")))
        val reply = extracted.parts.reply
        assertNotNull(reply)
        assertEquals(1, reply!!.index)
        assertEquals("Reply", reply.label)
        assertEquals("Message", reply.hint)
        assertTrue(reply.freeForm)
        assertEquals(2, reply.choiceCount)
        assertTrue(reply.allowGenerated)
        assertFalse(reply.editBeforeSend)
        // The plain buttons are what they were: an action that wants words is not one of them.
        assertEquals(listOf("Mark as read"), extracted.parts.buttons.map { it.label })
        val printed = "$reply ${extracted.facts}"
        assertFalse(printed, printed.contains("Zebra") || printed.contains("Quokka"))
    }

    @Test
    fun onlyTheFirstReplyActionIsUsed() {
        val extracted = message(replyAction(input("One")), replyAction(input("Two"), title = "Reply all"))
        assertEquals(0, extracted.parts.reply!!.index)
        assertEquals(listOf("One"), detail(extracted)!!.reply!!.suggestions)
        assertEquals("the second is still not a button", emptyList<String>(), extracted.parts.buttons.map { it.label })
    }

    @Test
    fun anIntentThatIgnoresAdditionsGivesNoReplyAtAll() {
        assertNull(message(replyAction(input("Yes"), mutable = false)).parts.reply)
        assertNotNull(message(replyAction(input("Yes"), mutable = true)).parts.reply)
    }

    @Test
    fun anInputThatTakesNeitherTextNorChoicesIsNoReply() {
        assertNull(message(replyAction(input(freeForm = false))).parts.reply)
    }

    @Test
    fun theRankingPrintsHowManyAnswersThePhoneSuggestedAndNotWhich() {
        val printed = RankingFacts(smartReplies = listOf("See you soon")).toString()
        assertFalse(printed, printed.contains("See you"))
        assertTrue(printed, printed.contains("smartReplies=1"))
    }

    // endregion

    // region Cards

    @Test
    fun aPulledOpenMessageOffersTheAppsAnswersAndItsReplyButtonInTheAppsOrder() {
        val opened = detail(message(replyAction(input("Yes", "No")), plain("Mark as read")))!!
        assertEquals(listOf("Yes", "No"), opened.reply!!.suggestions)
        assertEquals("action:0", opened.reply!!.actionId)
        assertEquals(listOf("Reply", "Mark as read"), opened.actions.map { it.label })
        assertEquals(IslandGlyph.REPLY, opened.actions[0].glyph)
        assertEquals("action:0", opened.actions[0].id)
    }

    @Test
    fun nothingIsOfferedOnALockedPhoneEvenForAPublicMessage() {
        val extracted = message(replyAction(input("Yes", "No")), plain("Mark as read"))
        val opened = detail(extracted, locked)
        assertNotNull("a public message still opens", opened)
        assertNull(opened!!.reply)
        // The Reply button stays: pressing it asks for the unlock and opens the app.
        assertEquals(listOf("Reply", "Mark as read"), opened.actions.map { it.label })
    }

    @Test
    fun aPrivateMessageDoesNotOpenOnALockedPhone() {
        assertNull(detail(message(replyAction(input("Yes")), public = false), locked))
    }

    @Test
    fun withTheSwitchOffThereIsNoReplyAndNoReplyButton() {
        val opened = detail(
            message(replyAction(input("Yes")), plain("Mark as read")),
            replies = NotificationCards.ReplyOptions(enabled = false, smartReplies = listOf("Sure")),
        )!!
        assertNull(opened.reply)
        assertEquals(listOf("Mark as read"), opened.actions.map { it.label })
    }

    @Test
    fun thePhonesSuggestionsFollowTheAppsOwnAndNeedBothTheAppAndTheUserToAllowThem() {
        val smart = listOf("On my way", "Sounds good")
        val allowed = message(replyAction(input("Yes")))
        assertEquals(
            listOf("Yes", "On my way", "Sounds good"),
            detail(allowed, replies = NotificationCards.ReplyOptions(smartReplies = smart))!!.reply!!.suggestions,
        )
        assertEquals(
            "the user's second switch is off",
            listOf("Yes"),
            detail(allowed, replies = NotificationCards.ReplyOptions(phoneSuggestions = false, smartReplies = smart))!!.reply!!.suggestions,
        )
        val refused = message(replyAction(input("Yes"), allowGenerated = false))
        assertEquals(
            "the app does not allow generated replies",
            listOf("Yes"),
            detail(refused, replies = NotificationCards.ReplyOptions(smartReplies = smart))!!.reply!!.suggestions,
        )
    }

    @Test
    fun answersAreTrimmedSaidOnceShortAndAtMostThree() {
        val long = "This answer goes on for far longer than a button should ever have to carry"
        val extracted = message(replyAction(input(" Yes ", "Yes", long, "", "No")))
        val smart = listOf("No", "Maybe", "Later")
        assertEquals(
            listOf("Yes", "No", "Maybe"),
            detail(extracted, replies = NotificationCards.ReplyOptions(smartReplies = smart))!!.reply!!.suggestions,
        )
    }

    // Re pinned with the typed reply field: such answers used to be left out, because there
    // was nowhere to edit one. Now they are shown where the app also takes typed text and a tap
    // puts one into the field; they are marked so that nothing sends one as it is.
    @Test
    fun answersTheAppWantsEditedFirstAreShownToBePutIntoTheField() {
        val opened = detail(
            message(replyAction(input("Yes", "No", editFirst = true))),
            replies = NotificationCards.ReplyOptions(smartReplies = listOf("Sure")),
        )!!
        assertTrue(opened.reply!!.editBeforeSend)
        assertTrue(opened.reply!!.freeForm)
        assertEquals(listOf("Yes", "No"), opened.reply!!.suggestions.take(2))
        assertEquals("the Reply button opens the field", listOf("Reply"), opened.actions.map { it.label })
    }

    @Test
    fun anAppThatTakesOnlyItsOwnAnswersGetsThoseAndNoReplyButton() {
        val opened = detail(message(replyAction(input("Yes", "No", freeForm = false)), plain("Mark as read")))!!
        assertEquals(listOf("Yes", "No"), opened.reply!!.suggestions)
        assertFalse(opened.reply!!.freeForm)
        assertEquals(listOf("Mark as read"), opened.actions.map { it.label })
    }

    @Test
    fun aReplyButtonIsStillTheSameButtonAfterARepost() {
        val first = message(replyAction(input("Yes")), plain("Mark as read"))
        val shown = detail(first)!!
        assertTrue(NotificationCards.isSameButton(shown, "action:0", first.parts))
        val swapped = message(plain("Mark as read"), replyAction(input("Yes")))
        assertFalse(NotificationCards.isSameButton(shown, "action:0", swapped.parts))
    }

    // endregion

    // region The lock screen rule table

    @Test
    fun whatALockedPhoneShowsOfAMessage() {
        for (public in listOf(true, false)) {
            for (isLocked in listOf(true, false)) {
                val lock = if (isLocked) locked else unlocked
                val extracted = message(replyAction(input("Yes")), plain("Mark as read"), public = public)
                val glance = NotificationCards.popUp(extracted.facts, extracted.parts, "Chat", null, lock)
                val opened = NotificationCards.popUpDetail(glance, extracted.parts, lock)
                val case = "public=$public locked=$isLocked"
                assertEquals(case, !public, glance.sensitive)
                val drawn = glance.forDisplay(isLocked)
                when {
                    !isLocked -> {
                        assertEquals(case, "Priya Raman", drawn.title)
                        assertEquals(case, listOf("Yes"), opened!!.reply!!.suggestions)
                    }
                    public -> {
                        // The whole pop up, its buttons, and nothing to answer with.
                        assertEquals(case, "Priya Raman", drawn.title)
                        assertEquals(case, 2, opened!!.actions.size)
                        assertNull(case, opened.forDisplay(true).reply)
                    }
                    else -> {
                        // Who it is from and nothing else; no pull open.
                        assertEquals(case, "Chat", drawn.title)
                        assertNull(case, drawn.subtitle)
                        assertTrue(case, drawn.actions.isEmpty())
                        assertNull(case, opened)
                    }
                }
            }
        }
    }

    @Test
    fun redactionTakesTheReplyAndTheButtonsAway() {
        val opened = detail(message(replyAction(input("Yes")), plain("Mark as read")))!!
        val redacted = opened.redactedForLock()
        assertNull(redacted.reply)
        assertTrue(redacted.actions.isEmpty())
        // Public content on a locked phone keeps its buttons and still loses the reply.
        val public = opened.forDisplay(locked = true)
        assertNull(public.reply)
        assertEquals(2, public.actions.size)
    }

    // endregion
}
