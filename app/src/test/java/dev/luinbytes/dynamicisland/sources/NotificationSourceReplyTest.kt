package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.notification.RankingFacts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * Ready answers and the lock screen, driven through the real adapter and the real engine: what
 * a tap on an answer sends, what is refused, and which presses wait for the phone to be unlocked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationSourceReplyTest {
    class Listener : NotificationListenerService()

    private val engine = IslandStateEngine
    private val chat = "com.example.chat"
    private val app get() = RuntimeEnvironment.getApplication()

    /** What was asked to wait for an unlock: its name in the debug report and what runs after. */
    private val unlocks = ArrayList<Pair<String, () -> Unit>>()

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandLog.clear()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        NotificationSource.rankingForTest = RankingFacts(importance = 4)
        NotificationSource.unlockForTest = { what, then ->
            unlocks += what to then
            true
        }
        android.provider.Settings.Secure.putInt(app.contentResolver, "lock_screen_allow_private_notifications", 1)
        lock(false)
        NotificationSource.postedForTest = { key -> stillPosted[key] }
        NotificationSource.onListenerConnected(Robolectric.setupService(Listener::class.java))
    }

    @After
    fun tearDown() {
        NotificationSource.onListenerDisconnected()
        NotificationSource.rankingForTest = null
        NotificationSource.unlockForTest = null
        NotificationSource.postedForTest = null
        lock(false)
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun lock(locked: Boolean) =
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)

    /**
     * Locks the phone ahead of a post. The lock state is read on a post, and a changed state
     * starts a fresh look at what is posted, which a test listener answers with nothing. So a
     * throwaway post takes that look here, ahead of the test.
     */
    private fun lockedBeforeThePost() {
        lock(true)
        post(message(), id = 99)
        engine.dismissAlerts { true }
        IslandLog.clear()
    }

    private fun pass(millis: Long) = ShadowLooper.idleMainLooper(millis, TimeUnit.MILLISECONDS)

    private fun broadcast(name: String, mutable: Boolean = false): PendingIntent = PendingIntent.getBroadcast(
        app, name.hashCode(), Intent(name).setPackage(chat), if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
    )

    private fun screen(name: String): PendingIntent = PendingIntent.getActivity(
        app, name.hashCode(), Intent(name).setPackage(chat), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun replyAction(vararg choices: String, freeForm: Boolean = true) =
        Notification.Action.Builder(null, "Reply", broadcast("reply", mutable = true))
            .addRemoteInput(
                RemoteInput.Builder("reply_text").setAllowFreeFormInput(freeForm).apply { if (choices.isNotEmpty()) setChoices(choices) }.build(),
            )
            .build()

    private fun button(label: String, intent: PendingIntent = broadcast(label), needsAuth: Boolean = false) =
        Notification.Action.Builder(null, label, intent).setAuthenticationRequired(needsAuth).build()

    private fun message(vararg actions: Notification.Action, text: String = "Running late"): Notification =
        Notification.Builder(app, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Priya Raman")
            .setContentText(text)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(screen("conversation"))
            .apply { actions.forEach { addAction(it) } }
            .build()

    private var postTime = 1_000L

    /** What the system would answer when asked for a posted notification by its key. */
    private val stillPosted = HashMap<String, StatusBarNotification>()

    /** Posts [notification] as a new message and returns the source ID its pop up acts on. */
    private fun post(notification: Notification, id: Int = 1): String {
        postTime += 10_000L
        val posted = StatusBarNotification(chat, chat, id, null, 10_001, 0, 0, notification, Process.myUserHandle(), postTime)
        stillPosted[posted.key] = posted
        NotificationSource.onNotificationPosted(posted, null)
        pass(300L)
        return "notif:" + posted.key
    }

    private fun open(): Boolean = engine.snapshot.alert?.let { engine.openAlert(it.id) } == true

    private fun sent(): List<Intent> = shadowOf(app).broadcastIntents

    private fun log(): String = IslandLog.lines().joinToString("\n")

    // region Sending an answer

    @Test
    fun aTappedAnswerGoesThroughTheAppsReplyButtonAsAChosenAnswer() {
        val id = post(message(replyAction("On my way", "Later"), button("Mark as read")))
        assertTrue(open())
        val reply = engine.snapshot.alertContent!!.reply!!
        assertEquals(listOf("On my way", "Later"), reply.suggestions)

        assertTrue(NotificationSource.reply(id, reply.actionId, "On my way", fromChoice = true))

        val got = sent().single { it.action == "reply" }
        assertEquals("On my way", RemoteInput.getResultsFromIntent(got)?.getCharSequence("reply_text")?.toString())
        assertEquals(RemoteInput.SOURCE_CHOICE, RemoteInput.getResultsSource(got))
        assertNull("the pop up has done its job", engine.snapshot.alert)
        val log = log()
        assertTrue(log, log.contains("via choice sent=true"))
        assertFalse("never the words", log.contains("On my way") || log.contains("Running late"))
    }

    @Test
    fun aPhoneSuggestionIsSentTheSameWayWhenTheUserAllowsThem() {
        NotificationSource.rankingForTest = RankingFacts(importance = 4, smartReplies = listOf("Sounds good"))
        val id = post(message(replyAction()))
        assertTrue(open())
        val reply = engine.snapshot.alertContent!!.reply!!
        assertEquals(listOf("Sounds good"), reply.suggestions)
        assertTrue(NotificationSource.reply(id, reply.actionId, "Sounds good", fromChoice = true))
        assertEquals("Sounds good", RemoteInput.getResultsFromIntent(sent().single { it.action == "reply" })?.getCharSequence("reply_text")?.toString())
    }

    @Test
    fun thePhonesSuggestionsStayAwayWithTheirSwitchOff() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, suggestedReplies = false))
        NotificationSource.rankingForTest = RankingFacts(importance = 4, smartReplies = listOf("Sounds good"))
        post(message(replyAction("Yes")))
        assertTrue(open())
        assertEquals(listOf("Yes"), engine.snapshot.alertContent!!.reply!!.suggestions)
    }

    @Test
    fun onlyAnAnswerThatIsOnThePopUpCanBeSent() {
        val id = post(message(replyAction("Yes")))
        assertTrue(open())
        val actionId = engine.snapshot.alertContent!!.reply!!.actionId
        assertFalse("words that were never shown", NotificationSource.reply(id, actionId, "Send money", fromChoice = true))
        assertFalse("typed text while no reply field is open", NotificationSource.reply(id, actionId, "Yes", fromChoice = false))
        assertFalse("another button", NotificationSource.reply(id, "action:7", "Yes", fromChoice = true))
        assertTrue(sent().none { it.action == "reply" })
        assertNotNull("a refused answer leaves the pop up alone", engine.snapshot.alert)
    }

    @Test
    fun noAnswerIsSentBeforeThePopUpIsPulledOpenOrAfterItLeft() {
        val id = post(message(replyAction("Yes")))
        assertFalse("still a glance", NotificationSource.reply(id, "action:0", "Yes", fromChoice = true))
        assertTrue(open())
        engine.dismissAlert(engine.snapshot.alert!!.id)
        assertFalse("gone", NotificationSource.reply(id, "action:0", "Yes", fromChoice = true))
        assertTrue(sent().none { it.action == "reply" })
    }

    @Test
    fun noAnswerIsSentOnceThePhoneIsLocked() {
        val id = post(message(replyAction("Yes")))
        assertTrue(open())
        lock(true)
        assertFalse(NotificationSource.reply(id, "action:0", "Yes", fromChoice = true))
        assertTrue(sent().none { it.action == "reply" })
        assertTrue(log(), log().contains("the phone is locked"))
    }

    @Test
    fun aMessagePostedToALockedPhoneCarriesNoAnswers() {
        lockedBeforeThePost()
        NotificationSource.rankingForTest = RankingFacts(importance = 4, smartReplies = listOf("Sounds good"))
        post(message(replyAction("Yes"), button("Mark as read")))
        val alert = engine.snapshot.alert
        assertNotNull(alert)
        assertNull(alert!!.detail?.reply)
        assertNull(alert.content.reply)
    }

    @Test
    fun onceThePopUpIsGoneNothingKeepsTheAnswers() {
        NotificationSource.rankingForTest = RankingFacts(importance = 4, smartReplies = listOf("Sounds good"))
        post(message(replyAction("Yes")))
        assertTrue(open())
        engine.dismissAlert(engine.snapshot.alert!!.id)
        assertTrue(engine.alerts.isEmpty())
        assertNull(engine.snapshot.alertContent)
        // The debug report counted them and never held them.
        val log = log()
        assertTrue(log, log.contains("appChoices=1 phoneSuggestions=1"))
        assertFalse(log, log.contains("Sounds good"))
    }

    @Test
    fun theReplyButtonOpensTheConversationInItsApp() {
        val id = post(message(replyAction(), button("Mark as read")))
        assertTrue(open())
        assertEquals(listOf("Reply", "Mark as read"), engine.snapshot.alertContent!!.actions.map { it.label })
        assertTrue(NotificationSource.performAction(id, "action:0"))
        assertEquals("conversation", shadowOf(app).nextStartedActivity?.action)
        assertTrue("its intent is never sent without an answer", sent().none { it.action == "reply" })
        assertNull(engine.snapshot.alert)
    }

    // endregion

    // region Typing an answer

    @Test
    fun aTypedAnswerGoesThroughTheAppsReplyButtonAsTypedText() {
        val id = post(message(replyAction(), button("Mark as read")))
        assertTrue(open())
        val reply = engine.snapshot.alertContent!!.reply!!
        assertTrue(reply.freeForm)
        assertTrue(engine.beginReply())
        assertTrue(engine.snapshot.composing)

        assertTrue(NotificationSource.reply(id, reply.actionId, "  See you at eight  ", fromChoice = false))

        val got = sent().single { it.action == "reply" }
        assertEquals("See you at eight", RemoteInput.getResultsFromIntent(got)?.getCharSequence("reply_text")?.toString())
        assertEquals(RemoteInput.SOURCE_FREE_FORM_INPUT, RemoteInput.getResultsSource(got))
        assertNull("the pop up has done its job", engine.snapshot.alert)
        assertFalse("and the field went with it", engine.snapshot.composing)
        val log = log()
        assertTrue(log, log.contains("via typed sent=true"))
        assertFalse("never the words", log.contains("See you") || log.contains("eight"))
    }

    @Test
    fun typedWordsAreOnlyTakenWhileTheFieldIsOpenAndHoldsSomething() {
        val id = post(message(replyAction()))
        assertTrue(open())
        val actionId = engine.snapshot.alertContent!!.reply!!.actionId
        assertFalse("no field open", NotificationSource.reply(id, actionId, "Hello", fromChoice = false))
        assertTrue(engine.beginReply())
        assertFalse("only blanks", NotificationSource.reply(id, actionId, "   ", fromChoice = false))
        assertFalse("another button", NotificationSource.reply(id, "action:7", "Hello", fromChoice = false))
        lock(true)
        assertFalse("a locked phone", NotificationSource.reply(id, actionId, "Hello", fromChoice = false))
        lock(false)
        assertTrue(sent().none { it.action == "reply" })
        assertTrue("a refused answer leaves the field as it was", engine.snapshot.composing)
    }

    @Test
    fun anAppThatTakesOnlyItsOwnAnswersNeverGetsAField() {
        val id = post(message(replyAction("Yes", "No", freeForm = false)))
        assertTrue(open())
        assertFalse("no field for it", engine.beginReply())
        assertFalse(NotificationSource.reply(id, "action:0", "Maybe", fromChoice = false))
        assertTrue(sent().none { it.action == "reply" })
    }

    @Test
    fun anAnswerItsAppWantsEditedFirstIsOnlySentAsTypedText() {
        val edited = Notification.Action.Builder(null, "Reply", broadcast("reply", mutable = true))
            .addRemoteInput(
                RemoteInput.Builder("reply_text").setChoices(arrayOf("Yes", "No"))
                    .setEditChoicesBeforeSending(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED).build(),
            )
            .build()
        val id = post(message(edited))
        assertTrue(open())
        val reply = engine.snapshot.alertContent!!.reply!!
        assertTrue(reply.editBeforeSend)
        assertEquals("shown, to be put into the field", listOf("Yes", "No"), reply.suggestions)
        assertFalse("a tap must not send it as it is", NotificationSource.reply(id, reply.actionId, "Yes", fromChoice = true))
        assertTrue(sent().none { it.action == "reply" })
        assertTrue(engine.beginReply())
        assertTrue(NotificationSource.reply(id, reply.actionId, "Yes, at eight", fromChoice = false))
        assertEquals(RemoteInput.SOURCE_FREE_FORM_INPUT, RemoteInput.getResultsSource(sent().single { it.action == "reply" }))
    }

    @Test
    fun withReplyFromPopUpsOffThereIsNothingToTypeInto() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, quickReply = false))
        post(message(replyAction("Yes"), button("Mark as read")))
        assertTrue(open())
        assertNull(engine.snapshot.alertContent!!.reply)
        assertFalse(engine.beginReply())
    }

    // endregion

    // region Unlock, then carry on

    @Test
    fun onALockedPhoneTheReplyButtonAsksForTheUnlockAndThenOpensTheApp() {
        lockedBeforeThePost()
        val id = post(message(replyAction(), button("Mark as read")))
        assertTrue(open())
        assertFalse("nothing is sent yet", NotificationSource.performAction(id, "action:0"))
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(1, unlocks.size)

        lock(false)
        unlocks.single().second()
        assertEquals("conversation", shadowOf(app).nextStartedActivity?.action)
    }

    @Test
    fun aButtonThatNeedsAuthenticationWaitsForTheUnlock() {
        lockedBeforeThePost()
        val id = post(message(button("Pay", needsAuth = true), button("Mark as read")))
        assertTrue(open())
        assertFalse(NotificationSource.performAction(id, "action:0"))
        assertTrue(sent().none { it.action == "Pay" })
        assertNotNull("the pop up waits with it", engine.snapshot.alert)

        lock(false)
        unlocks.single().second()
        assertEquals(1, sent().count { it.action == "Pay" })
        assertNull(engine.snapshot.alert)
        assertTrue(log(), log().contains("waits for unlock"))
    }

    @Test
    fun aButtonThatOpensAScreenWaitsForTheUnlock() {
        lockedBeforeThePost()
        val id = post(message(button("View", screen("view")), button("Mark as read")))
        assertTrue(open())
        assertFalse(NotificationSource.performAction(id, "action:0"))
        assertNull(shadowOf(app).nextStartedActivity)
        lock(false)
        unlocks.single().second()
        assertEquals("view", shadowOf(app).nextStartedActivity?.action)
    }

    @Test
    fun aPlainButtonIsSentAtOnceOnALockedPhoneLikeInTheShade() {
        lockedBeforeThePost()
        val id = post(message(button("Mark as read")))
        assertTrue(open())
        assertTrue(NotificationSource.performAction(id, "action:0"))
        assertEquals(1, sent().count { it.action == "Mark as read" })
        assertTrue(unlocks.isEmpty())
    }

    @Test
    fun afterTheUnlockTheButtonIsLookedUpAgainAndNotSentWhenItIsNoLongerOffered() {
        lockedBeforeThePost()
        val id = post(message(button("Pay", needsAuth = true), button("Mark as read")))
        assertTrue(open())
        assertFalse(NotificationSource.performAction(id, "action:0"))
        // While the PIN is typed the app posts again with another button in that place.
        post(message(button("Refund", broadcast("Refund"), needsAuth = true), button("Mark as read")))
        lock(false)
        unlocks.first().second()
        assertTrue(sent().none { it.action == "Pay" || it.action == "Refund" })
        assertTrue(log(), log().contains("no longer offered"))
    }

    @Test
    fun afterTheUnlockNothingIsSentForANotificationThatIsGone() {
        lockedBeforeThePost()
        val notification = message(button("Pay", needsAuth = true))
        val id = post(notification)
        assertTrue(open())
        assertFalse(NotificationSource.performAction(id, "action:0"))
        val posted = StatusBarNotification(chat, chat, 1, null, 10_001, 0, 0, notification, Process.myUserHandle(), postTime)
        NotificationSource.onNotificationRemoved(posted, 0)
        lock(false)
        unlocks.single().second()
        assertTrue(sent().none { it.action == "Pay" })
    }

    @Test
    fun thePressStillGoesAfterTheUnlockWhenThePopUpHasLeftTheScreenMeanwhile() {
        lockedBeforeThePost()
        val id = post(message(button("Pay", needsAuth = true)))
        assertTrue(open())
        assertFalse(NotificationSource.performAction(id, "action:0"))
        engine.dismissAlert(engine.snapshot.alert!!.id)
        lock(false)
        unlocks.single().second()
        assertEquals("the notification is what counts", 1, sent().count { it.action == "Pay" })
    }

    @Test
    fun aPressAfterTheUnlockIsNotSentWhenTheNotificationIsGoneWithItsPopUp() {
        lockedBeforeThePost()
        val id = post(message(button("Pay", needsAuth = true)))
        assertTrue(open())
        assertFalse(NotificationSource.performAction(id, "action:0"))
        engine.dismissAlert(engine.snapshot.alert!!.id)
        // Nothing of the notification was kept once its pop up left, and the system has none either.
        stillPosted.clear()
        lock(false)
        unlocks.single().second()
        assertTrue(sent().none { it.action == "Pay" })
        assertTrue(log(), log().contains("its notification is gone"))
    }

    @Test
    fun whatAPopUpHeldIsLetGoWhenItLeavesTheIsland() {
        val id = post(message(replyAction("On my way"), button("Mark as read")))
        assertTrue(open())
        val reply = engine.snapshot.alertContent!!.reply!!
        engine.dismissAlert(engine.snapshot.alert!!.id)
        assertTrue(log(), log().contains("its buttons and answers let go"))

        // The buttons and the answers went with it: nothing can be pressed or sent from memory.
        assertFalse(NotificationSource.performAction(id, "action:1"))
        assertFalse(NotificationSource.reply(id, reply.actionId, "On my way", fromChoice = true))
        assertTrue(sent().none { it.action == "reply" || it.action == "Mark as read" })
        // A tap still finds the conversation, by asking the system for the notification again.
        assertTrue(NotificationSource.open(id))
    }

    @Test
    fun switchingThePhonesSuggestionsOffTakesThemOffAPopUpThatIsUp() {
        NotificationSource.rankingForTest = RankingFacts(importance = 4, smartReplies = listOf("Sounds good"))
        val id = post(message(replyAction("On my way")))
        assertTrue(open())
        val before = engine.snapshot.alertContent!!.reply!!
        assertEquals(listOf("On my way", "Sounds good"), before.suggestions)
        assertEquals(1, before.fromPhone)

        dev.luinbytes.dynamicisland.IslandRuntime.dropPhoneSuggestionsFromAlerts()

        val after = engine.snapshot.alertContent!!.reply!!
        assertEquals("the app's own answer stays", listOf("On my way"), after.suggestions)
        assertEquals(0, after.fromPhone)
        assertTrue("still pulled open", engine.snapshot.alertOpened)
        assertFalse(NotificationSource.reply(id, after.actionId, "Sounds good", fromChoice = true))
        assertTrue(log(), log().contains("not one of the answers shown"))
        assertTrue(sent().none { it.action == "reply" })
    }

    @Test
    fun aPopUpThatOnlyHadThePhonesSuggestionsLosesItsReply() {
        post(message(button("Mark as read")))
        assertTrue(open())
        val shown = engine.snapshot.alert!!
        val onlyPhone = dev.luinbytes.dynamicisland.core.IslandReply("action:1", freeForm = false, suggestions = listOf("Sounds good"), fromPhone = 1)
        engine.postAlert(shown.copy(detail = shown.detail!!.copy(reply = onlyPhone)))
        assertEquals(listOf("Sounds good"), engine.snapshot.alertContent!!.reply!!.suggestions)

        dev.luinbytes.dynamicisland.IslandRuntime.dropPhoneSuggestionsFromAlerts()

        assertNull(engine.snapshot.alertContent!!.reply)
        assertEquals("its buttons stay", 1, engine.snapshot.alertContent!!.actions.size)
    }

    // endregion
}
