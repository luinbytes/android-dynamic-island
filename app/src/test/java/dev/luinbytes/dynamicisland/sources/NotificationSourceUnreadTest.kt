package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.graphics.Bitmap
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.sources.notification.RankingFacts
import dev.luinbytes.dynamicisland.sources.notification.UnreadStack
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
 * The unread stack, driven through the real adapter and the real engine: which pop ups join it
 * when they leave, what takes a row away again, what its buttons and rows do, and what it
 * shows on a locked phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationSourceUnreadTest {
    class Listener : NotificationListenerService()

    private val engine = IslandStateEngine
    private val chat = "com.example.chat"
    private val app get() = RuntimeEnvironment.getApplication()
    private val stackId = "notif:unread"
    private lateinit var listener: Listener

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandLog.clear()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        IslandRuntime.adaptersForTest = listOf(NotificationSource)
        NotificationSource.rankingForTest = RankingFacts(importance = 4)
        NotificationSource.unlockForTest = { _, _ -> true }
        android.provider.Settings.Secure.putInt(app.contentResolver, "lock_screen_allow_private_notifications", 1)
        android.provider.Settings.Secure.putInt(app.contentResolver, "lock_screen_show_notifications", 1)
        lock(false)
        NotificationSource.postedForTest = { key -> stillPosted[key] }
        listener = Robolectric.setupService(Listener::class.java)
        NotificationSource.onListenerConnected(listener)
    }

    @After
    fun tearDown() {
        NotificationSource.onListenerDisconnected()
        NotificationSource.rankingForTest = null
        NotificationSource.unlockForTest = null
        NotificationSource.postedForTest = null
        IslandRuntime.adaptersForTest = null
        IslandInteractor.canTypeForTest = null
        lock(false)
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun lock(locked: Boolean) =
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)

    private fun pass(millis: Long) = ShadowLooper.idleMainLooper(millis, TimeUnit.MILLISECONDS)

    private fun log(): String = IslandLog.lines().joinToString("\n")

    private fun screen(name: String): PendingIntent = PendingIntent.getActivity(
        app, name.hashCode(), Intent(name).setPackage(chat), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun replyAction() =
        Notification.Action.Builder(
            null,
            "Reply",
            PendingIntent.getBroadcast(app, 7, Intent("reply").setPackage(chat), PendingIntent.FLAG_MUTABLE),
        ).addRemoteInput(RemoteInput.Builder("reply_text").setChoices(arrayOf("On my way")).build()).build()

    private fun message(
        name: String = "Priya Raman",
        text: String = "Running late",
        visibility: Int = Notification.VISIBILITY_PUBLIC,
        category: String? = Notification.CATEGORY_MESSAGE,
        reply: Boolean = false,
        photo: Bitmap? = null,
    ): Notification = Notification.Builder(app, "messages")
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(name)
        .setContentText(text)
        .setCategory(category)
        .setVisibility(visibility)
        .setContentIntent(screen("conversation:$name"))
        .apply { if (reply) addAction(replyAction()) }
        .apply { if (photo != null) setLargeIcon(photo) }
        .build()

    private var postTime = 1_000L

    /** What the system would answer when asked for a posted notification by its key. */
    private val stillPosted = HashMap<String, StatusBarNotification>()

    /** Posts [notification] as a new message and returns its notification key. */
    private fun post(notification: Notification, id: Int = 1): String = arrive(notification, id).also { pass(300L) }

    /** Posts [notification] without letting time pass, so whatever it waits for has not happened yet. */
    private fun arrive(notification: Notification, id: Int = 1): String {
        postTime += 10_000L
        val posted = StatusBarNotification(chat, chat, id, null, 10_001, 0, 0, notification, Process.myUserHandle(), postTime)
        stillPosted[posted.key] = posted
        shadowOf(listener).addActiveNotification(posted)
        NotificationSource.onNotificationPosted(posted, null)
        return posted.key
    }

    private fun remove(key: String) {
        val posted = stillPosted.remove(key)!!
        listener.cancelNotification(key)
        NotificationSource.onNotificationRemoved(posted, null, NotificationListenerService.REASON_APP_CANCEL)
        pass(10L)
    }

    /** The pop up on screen runs out of time with nobody touching it, as the Island's timer ends it. */
    private fun letItPass() {
        engine.dismissAlert(checkNotNull(engine.snapshot.alert) { log() }.id)
        pass(10L)
    }

    /** Posts a message and lets its pop up go by unread. Returns its notification key. */
    private fun missed(notification: Notification = message(), id: Int = 1): String =
        post(notification, id).also { letItPass() }

    private fun stack(): IslandContent? = engine.snapshot.sourcesById[stackId]?.content

    private fun names(): List<String> = stack()?.unread.orEmpty().map { it.content.title }

    /** Locks the phone the way the adapter notices: by the next post, here one that never pops up. */
    private fun lockNow() {
        lock(true)
        post(message(name = "Downloads", category = null), id = 99)
    }

    // region Joining

    @Test
    fun aMessageWhosePopUpWentByUnreadStaysAsTheStack() {
        missed()

        val source = engine.snapshot.sourcesById.getValue(stackId)
        assertEquals(IslandSourceKind.UNREAD, source.kind)
        assertEquals(listOf("Priya Raman"), names())
        assertEquals("Running late", stack()!!.unread.single().content.subtitle)
        assertEquals("alone, it is the pill", source, engine.snapshot.unreadStack)
        assertEquals(IslandPresentation.COMPACT, engine.snapshot.presentation)
        val log = log()
        assertTrue(log, log.contains("unread stack took"))
        assertFalse("never a name or a word", log.contains("Priya") || log.contains("Running late"))
    }

    @Test
    fun theNewestFaceComesFirstAndANewMessageFromAFaceMovesItToTheFront() {
        missed(message(name = "Priya Raman"), id = 1)
        missed(message(name = "Jordan"), id = 2)
        assertEquals(listOf("Jordan", "Priya Raman"), names())
        assertEquals("Reply to Jordan", stack()!!.actions.first().label)

        // Too soon after its pop up for another: the row says what the message says now, in its place.
        post(message(name = "Priya Raman", text = "Here now"), id = 1)
        assertEquals(listOf("Jordan", "Priya Raman"), names())
        assertEquals("Here now", stack()!!.unread.last().content.subtitle)

        pass(3_000L)
        missed(message(name = "Priya Raman", text = "Downstairs"), id = 1)
        assertEquals(listOf("Priya Raman", "Jordan"), names())
        assertEquals("Downstairs", stack()!!.unread.first().content.subtitle)
    }

    @Test
    fun aPopUpSwipedAwayIsNotUnread() {
        post(message())
        val alert = engine.snapshot.alert!!
        assertTrue(IslandRuntime.dismissByUser(alert.id, alert.sourceId))
        pass(10L)
        assertNull(stack())
        assertTrue(log(), log().contains("dealtWith=true joinsUnread=false"))
    }

    @Test
    fun aPopUpOpenedInItsAppIsNotUnread() {
        val key = post(message())
        assertTrue(NotificationSource.open("notif:$key"))
        pass(10L)
        assertNull(stack())
        assertEquals("conversation:Priya Raman", shadowOf(app).nextStartedActivity?.action)
    }

    @Test
    fun aPopUpPulledOpenWasReadOnTheIsland() {
        post(message())
        assertTrue(engine.openAlert(engine.snapshot.alert!!.id))
        letItPass()
        assertNull(stack())
    }

    @Test
    fun onlyMessagesFromSomeoneJoin() {
        missed(message(name = "Backup done", category = null))
        assertNull("not a conversation", stack())

        IslandSettingsStore.setForTest(IslandSettings(haptics = false, copyCodes = true))
        missed(message(name = "22000", text = "G-482913 is your Google verification code."), id = 2)
        assertNull("a code is not a conversation to come back to", stack())
    }

    @Test
    fun aCodeThatArrivesOnAnUnreadRowTakesTheRowAway() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, copyCodes = true))
        missed(message(name = "Priya Raman"), id = 1)
        missed(message(name = "Jordan"), id = 2)

        post(message(name = "Priya Raman", text = "G-482913 is your Google verification code."), id = 1)
        engine.snapshot.alert?.let { letItPass() }

        assertEquals(listOf("Jordan"), names())
        lockNow()
        val shown = stack()!!.forDisplay(locked = true).unread.map { it.content.subtitle.orEmpty() }
        assertFalse(shown.toString(), shown.any { it.contains("482913") })
    }

    @Test
    fun aCodeWhosePopUpEndsWhileTheNextMessageWaitsForItsPhotoNeverJoins() {
        NotificationSource.rankingForTest = RankingFacts(importance = 4, isConversation = true)
        post(message(text = "G-482913 is your Google verification code."))
        pass(3_000L)

        // The next message waits a moment for its photo, and the code's pop up runs out meanwhile.
        arrive(message(text = "Running late", photo = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)))
        val code = engine.snapshot.alert!!
        assertTrue("the code is still up", code.content.subtitle.orEmpty().contains("482913"))
        engine.dismissAlert(code.id)
        pass(10L)

        val rows = stack()?.unread.orEmpty().map { it.content.toString() }
        assertFalse(rows.toString(), rows.any { it.contains("482913") })

        // The message after it is the one that goes by unread.
        pass(300L)
        letItPass()
        assertEquals(listOf("Running late"), stack()!!.unread.map { it.content.subtitle })
    }

    @Test
    fun turningCopyCodesOnTakesAwayARowThatHoldsACode() {
        val off = IslandSettings(haptics = false, copyCodes = false)
        IslandSettingsStore.setForTest(off)
        missed(message(name = "Priya Raman", text = "G-482913 is your Google verification code."), id = 1)
        missed(message(name = "Jordan"), id = 2)
        assertEquals("with Copy codes off a code is words like any other", listOf("Jordan", "Priya Raman"), names())

        val on = off.copy(copyCodes = true)
        IslandSettingsStore.setForTest(on)
        NotificationSource.onSettingsChanged(off, on)

        assertEquals(listOf("Jordan"), names())
    }

    @Test
    fun aPopUpWhoseNotificationTurnsSecretWhileItIsUpNeverJoins() {
        post(message(visibility = Notification.VISIBILITY_PRIVATE))
        post(message(visibility = Notification.VISIBILITY_SECRET))
        letItPass()

        assertNull(stack())
    }

    @Test
    fun withItsSwitchOffNothingStaysAndTurningItOffClearsTheStack() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, unreadStack = false))
        missed()
        assertNull(stack())

        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        missed(message(name = "Jordan"), id = 2)
        assertEquals(listOf("Jordan"), names())

        val on = IslandSettingsStore.settings
        val off = on.copy(unreadStack = false)
        IslandSettingsStore.setForTest(off)
        NotificationSource.onSettingsChanged(on, off)
        assertNull(stack())
    }

    // endregion

    // region Leaving

    @Test
    fun readInItsAppOrClearedFromTheShadeTakesTheRowAway() {
        val priya = missed(message(name = "Priya Raman"), id = 1)
        val jordan = missed(message(name = "Jordan"), id = 2)

        remove(priya)
        assertEquals(listOf("Jordan"), names())
        remove(jordan)
        assertNull("the last row gone takes the stack with it", engine.snapshot.sourcesById[stackId])
    }

    @Test
    fun aRowWhoseNotificationTurnsSecretLeaves() {
        missed(message(name = "Priya Raman"), id = 1)
        missed(message(name = "Jordan"), id = 2)

        post(message(name = "Priya Raman", visibility = Notification.VISIBILITY_SECRET), id = 1)
        assertEquals(listOf("Jordan"), names())

        // Not only hidden while locked: it does not come back once the phone is unlocked.
        lockNow()
        lock(false)
        post(message(name = "Downloads", category = null), id = 98)
        assertEquals(listOf("Jordan"), names())
    }

    @Test
    fun theRowsOfAPausedAppLeave() {
        missed()

        NotificationSource.rankingForTest = RankingFacts(importance = 4, isSuspended = true)
        NotificationSource.onNotificationRankingUpdate(
            org.robolectric.shadow.api.Shadow.newInstanceOf(NotificationListenerService.RankingMap::class.java),
        )

        assertNull(stack())
    }

    @Test
    fun aLaterPopUpPulledOpenTakesItsRowAway() {
        missed(message(name = "Priya Raman"), id = 1)
        missed(message(name = "Jordan"), id = 2)
        pass(3_000L)

        post(message(name = "Priya Raman", text = "Here now"), id = 1)
        assertTrue(engine.openAlert(engine.snapshot.alert!!.id))
        letItPass()

        assertEquals(listOf("Jordan"), names())
    }

    @Test
    fun aLaterPopUpSwipedAwayTakesItsRowAway() {
        missed(message(name = "Priya Raman"), id = 1)
        missed(message(name = "Jordan"), id = 2)
        pass(3_000L)

        post(message(name = "Priya Raman", text = "Here now"), id = 1)
        val alert = engine.snapshot.alert!!
        assertTrue(IslandRuntime.dismissByUser(alert.id, alert.sourceId))
        pass(10L)

        assertEquals(listOf("Jordan"), names())
    }

    @Test
    fun clearEmptiesTheStack() {
        missed(message(name = "Priya Raman"), id = 1)
        missed(message(name = "Jordan"), id = 2)

        assertTrue(NotificationSource.performAction(stackId, UnreadStack.ACTION_CLEAR))
        assertNull(stack())
        assertEquals("the notifications stay in the shade", 2, stillPosted.size)
    }

    @Test
    fun aTapOnARowOpensThatConversationAndTheRowLeaves() {
        missed(message(name = "Priya Raman"), id = 1)
        missed(message(name = "Jordan"), id = 2)
        engine.select(stackId)
        engine.setExpanded(stackId, true)
        val priya = stack()!!.unread.single { it.content.title == "Priya Raman" }

        assertTrue(NotificationSource.performAction(stackId, priya.id))

        assertEquals("conversation:Priya Raman", shadowOf(app).nextStartedActivity?.action)
        assertEquals(listOf("Jordan"), names())
        assertNull("the card has done its job", engine.snapshot.expandedSourceId)
    }

    @Test
    fun aRowOnlyEverOpensWhatTheStackShows() {
        missed()
        assertFalse(NotificationSource.performAction(stackId, "unread:42"))
        assertFalse(NotificationSource.performAction(stackId, UnreadStack.REPLY_PREFIX + "unread:42"))
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(1, names().size)
    }

    // endregion

    // region Reply

    @Test
    fun replyBringsTheMessageBackPulledOpenAndAnAnswerTakesItsRowAway() {
        val key = missed(message(reply = true))
        engine.select(stackId)
        engine.setExpanded(stackId, true)
        val reply = stack()!!.actions.first()

        assertTrue(NotificationSource.performAction(stackId, reply.id))

        val alert = engine.snapshot.alert!!
        assertEquals("notif:$key", alert.sourceId)
        assertTrue(engine.snapshot.alertOpened)
        assertNull(engine.snapshot.expandedSourceId)
        val answers = engine.snapshot.alertContent!!.reply!!
        assertEquals(listOf("On my way"), answers.suggestions)
        pass(10L)
        assertEquals("still unread until it is answered", 1, names().size)

        assertTrue(NotificationSource.reply("notif:$key", answers.actionId, "On my way", fromChoice = true))
        pass(10L)
        assertNull(stack())
        assertFalse(log().contains("On my way"))
    }

    @Test
    fun replySentAwayUnansweredLeavesTheRow() {
        missed(message(reply = true))
        engine.select(stackId)
        engine.setExpanded(stackId, true)
        assertTrue(NotificationSource.performAction(stackId, stack()!!.actions.first().id))

        val alert = engine.snapshot.alert!!
        assertTrue(IslandRuntime.dismissByUser(alert.id, alert.sourceId))
        pass(10L)

        assertEquals(listOf("Priya Raman"), names())
    }

    @Test
    fun replyOpensTheFieldToTypeInWhenThePhoneCanType() {
        IslandInteractor.canTypeForTest = true
        missed(message(reply = true))
        engine.select(stackId)
        engine.setExpanded(stackId, true)

        // As from a finger: the press arrives before the lift.
        IslandInteractor.touch(true)
        assertTrue(IslandInteractor.action(stackId, stack()!!.actions.first().id))
        IslandInteractor.touch(false)

        assertTrue(engine.snapshot.alertOpened)
        assertTrue(engine.snapshot.composing)
    }

    @Test
    fun replyOnARowWithNoPhotoYetOpensTheMessageAndItsFieldAtOnce() {
        IslandInteractor.canTypeForTest = true
        NotificationSource.rankingForTest = RankingFacts(importance = 4, isConversation = true)
        val key = missed(message(reply = true))
        // The conversation gains its photo too soon after the pop up for another, so the row has none.
        post(message(reply = true, photo = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)))
        assertFalse(stack()!!.unread.single().content.icon is IslandIcon.Image)
        engine.select(stackId)
        engine.setExpanded(stackId, true)

        assertTrue(IslandInteractor.action(stackId, stack()!!.actions.first().id))

        assertEquals("notif:$key", engine.snapshot.alert?.sourceId)
        assertTrue(engine.snapshot.alertOpened)
        assertTrue(engine.snapshot.composing)

        // The photo goes on once it has loaded, and the message stays open with its field.
        val deadline = System.currentTimeMillis() + 5_000L
        while (engine.snapshot.alertContent?.icon !is IslandIcon.Image && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L)
            pass(10L)
        }
        assertTrue(log(), engine.snapshot.alertContent?.icon is IslandIcon.Image)
        assertTrue(engine.snapshot.alertOpened)
        assertTrue(engine.snapshot.composing)
    }

    @Test
    fun replyOnAMessageItsAppTakesNoAnswerToOpensTheConversation() {
        missed(message(reply = false))
        assertTrue(NotificationSource.performAction(stackId, stack()!!.actions.first().id))
        assertEquals("conversation:Priya Raman", shadowOf(app).nextStartedActivity?.action)
        assertNull(stack())
    }

    @Test
    fun aTapOnTheFacesBesideAnotherActivityOpensTheStack() {
        missed()
        val live = IslandSource(
            id = "test:music",
            kind = IslandSourceKind.MEDIA,
            lifecycle = IslandLifecycle.ACTIVE,
            revision = 1,
            publisherId = "com.example.music",
            startedAtMillis = 1L,
            updatedAtMillis = 1L,
            content = IslandContent(
                template = IslandTemplate.MEDIA,
                icon = IslandIcon.Glyph(IslandGlyph.MUSIC),
                title = "Song",
                accent = 0xFFFFFFFF.toInt(),
            ),
        )
        engine.upsert(live)
        engine.select(live.id)
        assertEquals(stackId, engine.snapshot.unreadId)

        IslandInteractor.tapBubble(stackId)

        assertEquals(stackId, engine.snapshot.expandedSourceId)
    }

    // endregion

    // region Lock screen

    @Test
    fun onALockedPhoneAPrivateRowShowsNoWords() {
        missed(message(name = "Priya Raman", visibility = Notification.VISIBILITY_PRIVATE), id = 1)
        missed(message(name = "Sam", text = "See you at six"), id = 2)

        lockNow()

        val rows = stack()!!.forDisplay(locked = true).unread.map { it.content }
        assertEquals(2, rows.size)
        val priya = rows.last()
        assertFalse(priya.toString(), priya.title.contains("Priya") || priya.subtitle.orEmpty().contains("Running late"))
        assertEquals("a public one reads as on the lock screen", "See you at six", rows.first().subtitle)
        assertTrue("Reply waits for the unlock", stack()!!.actions.first().needsUnlock)
    }

    @Test
    fun withNotificationsOffTheLockScreenTheStackWaitsForTheUnlock() {
        missed()
        android.provider.Settings.Secure.putInt(app.contentResolver, "lock_screen_show_notifications", 0)
        lockNow()
        assertNull(engine.snapshot.sourcesById[stackId])

        lock(false)
        post(message(name = "Downloads", category = null), id = 98)
        assertEquals(listOf("Priya Raman"), names())
    }

    @Test
    fun aRowTappedOnALockedPhoneAsksForTheUnlockFirst() {
        missed()
        lockNow()
        val row = stack()!!.unread.single()
        assertFalse(NotificationSource.performAction(stackId, row.id))
        assertNull(shadowOf(app).nextStartedActivity)
        assertTrue(log(), log().contains("waits for unlock"))
        assertNotNull("still unread", stack())
    }

    // endregion
}
