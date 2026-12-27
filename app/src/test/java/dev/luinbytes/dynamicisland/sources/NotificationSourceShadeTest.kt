package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlance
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
import dev.luinbytes.dynamicisland.core.IslandSwipe
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.IslandUnread
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.core.iconWithoutPicture
import dev.luinbytes.dynamicisland.sources.notification.RankingFacts
import dev.luinbytes.dynamicisland.statusbar.StatusBarReplacement
import dev.luinbytes.dynamicisland.statusbar.StatusBarSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The notifications card, driven through the real gesture, adapter and engine: what a tap on the
 * status bar's clock lists, and what its rows do to the phone's notifications.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationSourceShadeTest {
    class Listener : NotificationListenerService()

    private val engine = IslandStateEngine
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var listener: Listener
    private var postTime = 1_000L

    /** What waits for the unlock prompt. */
    private val afterUnlock = ArrayList<() -> Unit>()

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandLog.clear()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        IslandRuntime.adaptersForTest = listOf(NotificationSource)
        NotificationSource.rankingForTest = RankingFacts(importance = 3)
        NotificationSource.postedForTest = { key -> listener.activeNotifications.firstOrNull { it.key == key } }
        NotificationSource.unlockForTest = { _, then -> afterUnlock.add(then) }
        IslandInteractor.canTypeForTest = true
        lockScreenSetting("allow_private_notifications", true)
        lock(false)
        listener = Robolectric.setupService(Listener::class.java)
        StatusBarSource.start(app) {}
        StatusBarReplacement.onListener(listener)
        NotificationSource.onListenerConnected(listener)
        engine.setGlance(IslandGlance(date = "Sun 27 Dec").source(1L))
    }

    @After
    fun tearDown() {
        IslandInteractor.touch(false)
        NotificationSource.onListenerDisconnected()
        StatusBarReplacement.onListener(null)
        StatusBarSource.stop()
        NotificationSource.rankingForTest = null
        NotificationSource.postedForTest = null
        NotificationSource.unlockForTest = null
        IslandRuntime.adaptersForTest = null
        IslandInteractor.canTypeForTest = null
        lock(false)
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun lock(locked: Boolean) =
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)

    private fun settle() = ShadowLooper.idleMainLooper(500L, TimeUnit.MILLISECONDS)

    private fun note(title: String, text: String = "words", change: Notification.Builder.() -> Unit = {}): Notification =
        Notification.Builder(app, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(PendingIntent.getActivity(app, title.hashCode(), Intent("open:$title"), PendingIntent.FLAG_IMMUTABLE))
            .apply(change)
            .build()

    private fun Notification.Builder.reply(change: RemoteInput.Builder.() -> Unit = {}) = addAction(
        Notification.Action.Builder(
            null,
            "Reply",
            PendingIntent.getBroadcast(app, 7, Intent("reply"), PendingIntent.FLAG_MUTABLE),
        ).addRemoteInput(RemoteInput.Builder("reply_text").setChoices(arrayOf("On my way")).apply(change).build()).build(),
    )

    /** Posts the way the phone does: the status bar hears first, then the Island's own source. */
    private fun post(from: String, notification: Notification, id: Int = 1): String {
        postTime += 10_000L
        val posted = StatusBarNotification(from, from, id, null, 10_001, 0, 0, notification, Process.myUserHandle(), postTime)
        if (listener.activeNotifications.any { it.key == posted.key }) listener.cancelNotification(posted.key)
        shadowOf(listener).addActiveNotification(posted)
        StatusBarReplacement.onPosted(posted, null)
        NotificationSource.onNotificationPosted(posted, null)
        settle()
        return posted.key
    }

    /** Tells both what Android removed since [before]. */
    private fun removedSince(before: List<StatusBarNotification>) {
        for (gone in before.filter { old -> listener.activeNotifications.none { it.key == old.key } }) {
            StatusBarReplacement.onRemoved(gone, null)
            NotificationSource.onNotificationRemoved(gone, null, NotificationListenerService.REASON_LISTENER_CANCEL)
        }
        settle()
    }

    private fun posted(): List<String> = listener.activeNotifications.map { it.notification.extras.getString("android.title")!! }

    private fun card(): IslandContent = engine.snapshot.selected!!.content.also { assertEquals(IslandTemplate.NOTIFICATIONS, it.template) }

    private fun rows(): List<String> = card().unread.map { "${it.content.title} x${it.count}" }

    private fun row(title: String): IslandUnread = card().unread.first { it.content.title == title }

    private fun press(actionId: String): Boolean {
        val before = listener.activeNotifications.toList()
        val done = IslandInteractor.action(engine.snapshot.notifications!!.id, actionId)
        settle()
        removedSince(before)
        return done
    }

    @Test
    fun aTapOnTheClockListsWhatIsPostedInTheShadesOrderWithOneRowForEachApp() {
        post("com.mail", note("Invoice"), id = 1)
        post("com.chat", note("Mia"), id = 1)
        post("com.mail", note("Parcel"), id = 2)

        IslandInteractor.tapClock()

        assertEquals("the pill shows each app once", listOf("com.mail", "com.chat"), StatusBarSource.facts.apps)
        assertEquals("3 notifications", card().title)
        assertEquals("the newest leads its app's row", listOf("Parcel x2", "Mia x1"), rows())
        assertEquals(IslandIcon.App("com.mail"), row("Parcel").content.icon)
        assertTrue("it takes no place as an activity", IslandInteractor.swipe(IslandSwipe.UP))
        assertEquals(IslandPresentation.IDLE, engine.snapshot.presentation)
    }

    @Test
    fun withNothingToListTheClockOpensTheGlance() {
        IslandInteractor.tapClock()
        assertTrue(engine.snapshot.glanceOpen)
    }

    @Test
    fun aSummaryIsLeftOutWhileItsNotificationsAreListed() {
        post("com.mail", note("2 new mails") { setGroup("mail").setGroupSummary(true) }, id = 9)
        IslandInteractor.tapClock()
        assertEquals(listOf("2 new mails x1"), rows())

        post("com.mail", note("Invoice") { setGroup("mail") }, id = 1)
        assertEquals(listOf("Invoice x1"), rows())
        assertEquals("1 notification", card().title)
    }

    @Test
    fun aTapOnARowOpensItAndClosesTheCard() {
        post("com.chat", note("Mia") { setAutoCancel(true) })
        post("com.mail", note("Invoice"))
        IslandInteractor.tapClock()

        assertTrue(press(row("Mia").id))

        assertEquals("open:Mia", shadowOf(app).nextStartedActivity.action)
        assertEquals(IslandPresentation.IDLE, engine.snapshot.presentation)
        assertEquals("its app wanted it gone once it was tapped", listOf("Invoice"), posted())
    }

    @Test
    fun clearingARowClearsWhatMayBeClearedAndASummaryWithNothingLeftUnderIt() {
        post("com.mail", note("2 new mails") { setGroup("mail").setGroupSummary(true) }, id = 9)
        post("com.mail", note("Invoice") { setGroup("mail") }, id = 1)
        post("com.mail", note("Parcel") { setGroup("mail") }, id = 2)
        post("com.sync", note("Backing up") { setOngoing(true) })
        IslandInteractor.tapClock()
        assertFalse(row("Backing up").clearable)
        assertFalse("nothing to clear", press(row("Backing up").clearId))

        // One of the two goes: the summary stays with the other.
        press(row("Parcel").moreId)
        assertTrue(press(row("Parcel").clearId))
        assertEquals(listOf("2 new mails", "Invoice", "Backing up"), posted())
        assertEquals(listOf("Invoice x1", "Backing up x1"), rows())

        assertTrue(press(row("Invoice").clearId))
        assertEquals(listOf("Backing up"), posted())
    }

    @Test
    fun clearAllLeavesWhatMayNotBeClearedAndTheCardClosesWithTheLastRow() {
        val sync = post("com.sync", note("Backing up") { setOngoing(true) })
        post("com.chat", note("Mia"))
        post("com.mail", note("Invoice"))
        IslandInteractor.tapClock()

        press(card().actions.single().id)
        assertEquals(listOf("Backing up"), posted())
        assertEquals(listOf("Backing up x1"), rows())
        assertTrue("nothing left for Clear all", card().actions.isEmpty())

        val before = listener.activeNotifications.toList()
        listener.cancelNotification(sync)
        removedSince(before)
        assertEquals(IslandPresentation.IDLE, engine.snapshot.presentation)
    }

    @Test
    fun theArrowOnASharedRowGivesEachNotificationItsOwn() {
        post("com.mail", note("Invoice"), id = 1)
        post("com.mail", note("Parcel"), id = 2)
        post("com.chat", note("Mia"))
        IslandInteractor.tapClock()

        press(row("Parcel").moreId)
        assertEquals(listOf("Parcel x1", "Invoice x1", "Mia x1"), rows())

        IslandInteractor.swipe(IslandSwipe.UP)
        IslandInteractor.tapClock()
        assertEquals("together again the next time", listOf("Parcel x2", "Mia x1"), rows())
    }

    private fun Notification.Builder.read() = addAction(
        Notification.Action.Builder(null, "Mark as read", PendingIntent.getBroadcast(app, 4, Intent("read"), PendingIntent.FLAG_IMMUTABLE)).build(),
    )

    private fun expand(title: String): IslandUnread {
        assertTrue(press(row(title).moreId))
        return row(title).also { assertTrue(it.open) }
    }

    private fun buttons(title: String): List<String> = row(title).content.actions.map { it.label }

    private fun button(title: String, label: String): String = row(title).content.actions.first { it.label == label }.id

    private fun answer(title: String, text: String, fromChoice: Boolean = true): Boolean =
        IslandInteractor.reply(engine.snapshot.notifications!!.id, row(title).content.reply!!.actionId, text, fromChoice).also { settle() }

    private fun sent(): List<String> = shadowOf(app).broadcastIntents.filter { it.action == "reply" }
        .map { RemoteInput.getResultsFromIntent(it).getCharSequence("reply_text").toString() }

    @Test
    fun theArrowExpandsOneNotificationInItsPlaceAndFoldsItAgain() {
        NotificationSource.rankingForTest = RankingFacts(importance = 3, smartReplies = listOf("Sounds good"))
        post("com.mail", note("Invoice"))
        post("com.chat", note("Mia", "Running late") { reply().read().setStyle(Notification.BigTextStyle().bigText("Running late, start without me")) })
        IslandInteractor.tapClock()
        assertTrue("nothing to press before", card().unread.all { it.content.actions.isEmpty() && it.content.reply == null })

        // As from a finger: the press arrives before the lift.
        IslandInteractor.touch(true)
        val mia = expand("Mia")
        IslandInteractor.touch(false)

        assertEquals("the list stays", listOf("Invoice x1", "Mia x1"), rows())
        assertNull(engine.snapshot.alert)
        assertEquals("Running late, start without me", mia.content.details!!.longText)
        assertEquals(listOf("Reply", "Mark as read"), buttons("Mia"))
        assertEquals(listOf("On my way", "Sounds good"), mia.content.reply!!.suggestions)
        assertFalse("no keyboard until Reply is pressed", engine.snapshot.composing)

        expand("Invoice")
        assertEquals("one at a time", listOf(true, false), card().unread.map { it.open })
        assertTrue(press(row("Invoice").moreId))
        assertTrue(card().unread.none { it.open })
    }

    @Test
    fun aReadyAnswerIsSentOnceAndTheCardStays() {
        post("com.chat", note("Mia") { reply().read() })
        IslandInteractor.tapClock()
        val old = expand("Mia").content.reply!!.actionId

        assertTrue(answer("Mia", "On my way"))
        assertEquals(listOf("On my way"), sent())
        assertTrue(engine.notificationsOpen)
        assertFalse("folded, now that it is dealt with", row("Mia").open)
        assertFalse("a second tap", IslandInteractor.reply(engine.snapshot.notifications!!.id, old, "On my way", true))
        assertNull(expand("Mia").content.reply)
        assertEquals(listOf("Mark as read"), buttons("Mia"))
        assertEquals(1, sent().size)

        post("com.chat", note("Mia", "And you?") { reply() })
        assertEquals("a new message can be answered again", listOf("On my way"), row("Mia").content.reply!!.suggestions)
    }

    @Test
    fun anAnswerDrawnForAnOlderPostOrNotOfferedIsNotSent() {
        post("com.chat", note("Mia", "Lunch?") { reply() })
        IslandInteractor.tapClock()
        val old = expand("Mia").content.reply!!.actionId
        assertFalse(answer("Mia", "Anything else"))
        post("com.chat", note("Mia", "Can I have your car?") { reply() })
        assertTrue("it stays expanded as a new post arrives", row("Mia").open)
        assertFalse(IslandInteractor.reply(engine.snapshot.notifications!!.id, old, "On my way", true))
        assertEquals(emptyList<String>(), sent())
    }

    @Test
    fun replyOpensItsFieldOnTheExpandedCardAndWhatIsTypedIsSent() {
        post("com.chat", note("Mia") { reply() })
        post("com.mail", note("Invoice"))
        IslandInteractor.tapClock()
        expand("Mia")
        assertFalse("typed words go nowhere without a field", answer("Mia", "hello", fromChoice = false))
        IslandInteractor.touch(true)
        assertTrue(press(button("Mia", "Reply")))
        IslandInteractor.touch(false)
        assertTrue(engine.snapshot.composing)
        assertEquals(IslandPresentation.EXPANDED, engine.snapshot.presentation)

        assertFalse("nothing to send", answer("Mia", "  ", fromChoice = false))
        assertTrue(answer("Mia", " On my bike ", fromChoice = false))
        assertEquals(listOf("On my bike"), sent())
        assertFalse(engine.snapshot.composing)
        assertEquals("the list is still there", listOf("Mia x1", "Invoice x1"), rows())
    }

    @Test
    fun nothingTakesTheFieldAwayWhileAnAnswerIsTyped() {
        post("com.chat", note("Mia") { reply() })
        post("com.mail", note("Invoice"))
        IslandInteractor.tapClock()
        expand("Mia")
        press(button("Mia", "Reply"))
        val timer = IslandSource(
            "timer:1", IslandSourceKind.TIMER, IslandLifecycle.ACTIVE, 1L, "test", 0L, 0L,
            IslandContent(IslandTemplate.STATUS, IslandIcon.Glyph(IslandGlyph.APP), 0, "Timer"),
        )
        engine.upsert(timer)
        engine.postAlert(IslandAlert("news", timer.content))
        post("com.chat", note("Mia", "Hello?") { reply() })
        assertTrue(engine.snapshot.composing)
        assertEquals("Hello?", row("Mia").content.subtitle)

        IslandInteractor.outsideTouch()
        assertTrue("a key on the keyboard", engine.snapshot.composing)
        assertFalse("a finger that missed the field", press(row("Mia").id))
        IslandRuntime.trackReply(engine.snapshot)
        IslandInteractor.typing(true)
        assertFalse("or landed on another card", press(row("Invoice").id))
        assertNull(shadowOf(app).nextStartedActivity)

        IslandInteractor.endReply("test")
        assertEquals("what waited has its turn", "news", engine.snapshot.alert?.id)
        IslandRuntime.trackReply(engine.snapshot)
    }

    @Test
    fun theCardDoesNotCloseByItselfUnderAnAnswerBeingTyped() {
        val stop = engine.addListener(IslandRuntime::onSnapshot)
        try {
            post("com.chat", note("Mia") { reply() })
            IslandInteractor.tapClock()
            expand("Mia")
            press(button("Mia", "Reply"))
            IslandInteractor.typing(true)
            val stay = IslandSettings().autoCollapseSeconds.toLong()
            ShadowLooper.idleMainLooper(stay + 4L, TimeUnit.SECONDS)
            assertTrue(engine.snapshot.composing)

            IslandInteractor.endReply("test")
            ShadowLooper.idleMainLooper(stay - 1L, TimeUnit.SECONDS)
            assertTrue("a full stay again", engine.notificationsOpen)
            ShadowLooper.idleMainLooper(2L, TimeUnit.SECONDS)
            assertFalse(engine.notificationsOpen)
        } finally {
            IslandRuntime.onSnapshot(engine.snapshot)
            stop()
        }
    }

    @Test
    fun somethingUrgentTakesTheIslandFromTheField() {
        post("com.chat", note("Mia") { reply() })
        IslandInteractor.tapClock()
        expand("Mia")
        press(button("Mia", "Reply"))
        engine.postAlert(IslandAlert("call", IslandContent(IslandTemplate.STATUS, IslandIcon.Glyph(IslandGlyph.APP), 0, "Call"), urgent = true))
        assertEquals("call", engine.snapshot.alert?.id)
        assertFalse(engine.snapshot.composing)
    }

    @Test
    fun foldingTheCardOrClosingItClosesTheField() {
        post("com.chat", note("Mia") { reply() })
        IslandInteractor.tapClock()
        expand("Mia")
        press(button("Mia", "Reply"))
        press(row("Mia").moreId)
        assertFalse(engine.isComposing)
        expand("Mia")
        press(button("Mia", "Reply"))
        IslandInteractor.swipe(IslandSwipe.UP)
        assertFalse(engine.isComposing)
        assertEquals(IslandPresentation.IDLE, engine.snapshot.presentation)
    }

    @Test
    fun whereNoKeyboardCanBeHadReplyOpensTheConversation() {
        post("com.chat", note("Mia") { reply() })
        IslandInteractor.tapClock()
        expand("Mia")
        press(button("Mia", "Reply"))
        IslandInteractor.replyInApp()
        assertEquals("the keyboard did not come up", "open:Mia", shadowOf(app).nextStartedActivity.action)

        IslandInteractor.canTypeForTest = false
        IslandInteractor.tapClock()
        expand("Mia")
        assertTrue(press(button("Mia", "Reply")))
        assertEquals("nor will it", "open:Mia", shadowOf(app).nextStartedActivity.action)
        assertFalse(engine.notificationsOpen)
    }

    @Test
    fun aButtonIsPressedInItsAppAndOnlyWhileItIsStillThere() {
        post("com.chat", note("Mia") { reply().read() })
        IslandInteractor.tapClock()
        expand("Mia")
        val read = button("Mia", "Mark as read")
        assertTrue(press(read))
        assertEquals(1, shadowOf(app).broadcastIntents.count { it.action == "read" })
        assertFalse("folded, now that it is dealt with", row("Mia").open)

        post("com.chat", note("Mia") { reply() })
        assertFalse(press(read))
        assertEquals(1, shadowOf(app).broadcastIntents.count { it.action == "read" })
    }

    private fun reads(): Int = shadowOf(app).broadcastIntents.count { it.action == "read" }

    /** A press with nothing after it, as in the first half of a double tap. */
    private fun tap(actionId: String): Boolean = IslandInteractor.action(engine.snapshot.notifications!!.id, actionId)

    @Test
    fun aButtonIsSentOnceUntilItsAppPostsAgain() {
        post("com.chat", note("Mia") { reply().read() })
        IslandInteractor.tapClock()
        expand("Mia")
        val read = button("Mia", "Mark as read")
        assertTrue(tap(read))
        assertFalse("the second half of a double tap", tap(read))
        assertEquals(1, reads())
        settle()

        // Expanded again, also on a card that was closed and opened, it still waits.
        IslandInteractor.outsideTouch()
        IslandInteractor.tapClock()
        expand("Mia")
        assertEquals(listOf(false, false), row("Mia").content.actions.map { it.enabled })
        assertNull("nor can it be answered", row("Mia").content.reply)
        assertFalse(tap(button("Mia", "Mark as read")))
        assertEquals(1, reads())

        post("com.chat", note("Mia", "And you?") { reply().read() })
        assertEquals(listOf(true, true), row("Mia").content.actions.map { it.enabled })
        assertTrue(tap(button("Mia", "Mark as read")))
        assertEquals(2, reads())
    }

    @Test
    fun aButtonWhoseAppNeverAnswersCanBePressedAgainAfterAWhile() {
        post("com.chat", note("Mia") { reply().read() })
        IslandInteractor.tapClock()
        expand("Mia")
        assertTrue(tap(button("Mia", "Mark as read")))
        settle()
        expand("Mia")
        ShadowLooper.idleMainLooper(IslandRuntime.PENDING_MAX_MS, TimeUnit.MILLISECONDS)
        assertEquals("drawn so by itself", listOf(true, true), row("Mia").content.actions.map { it.enabled })
        assertEquals(listOf("On my way"), row("Mia").content.reply!!.suggestions)
        assertTrue(tap(button("Mia", "Mark as read")))
        assertEquals(2, reads())
    }

    @Test
    fun anAnswerHoldsBackTheButtonsOfItsNotificationAndNoOther() {
        post("com.mail", note("Invoice") { read() })
        post("com.chat", note("Mia") { reply().read() })
        IslandInteractor.tapClock()
        expand("Mia")
        assertTrue(answer("Mia", "On my way"))
        expand("Mia")
        assertFalse("its app has the answer to deal with first", tap(button("Mia", "Mark as read")))
        expand("Invoice")
        assertTrue(tap(button("Invoice", "Mark as read")))
        assertEquals(1, reads())
    }

    @Test
    fun theSecondHalfOfADoubleTapDoesNotLandOnTheRowThatMovedUnderIt() {
        post("com.mail", note("Invoice"))
        post("com.chat", note("Mia") { read() })
        IslandInteractor.tapClock()
        expand("Mia")
        val below = row("Invoice").id
        assertTrue(tap(button("Mia", "Mark as read")))
        assertFalse("folded, as after a ready answer", row("Mia").open)
        assertFalse(tap(below))
        assertNull(shadowOf(app).nextStartedActivity)
        settle()
        assertTrue(tap(below))
    }

    @Test
    fun copyStaysWhileAButtonWaits() {
        clipboard.clearPrimaryClip()
        post("com.sms", note("22000", "G-482913 is your Google verification code.") { read() })
        IslandInteractor.tapClock()
        expand("22000")
        assertTrue(tap(button("22000", "Mark as read")))
        settle()
        expand("22000")
        assertEquals(listOf(true, false), row("22000").content.actions.map { it.enabled })
        assertTrue(tap(button("22000", "Copy")))
        assertEquals("482913", clip())
    }

    @Test
    fun aRowSwipedTwiceIsClearedOnce() {
        post("com.mail", note("Invoice"), id = 1)
        post("com.mail", note("Parcel"), id = 2)
        IslandInteractor.tapClock()
        val stack = card().unread.single().clearId
        assertTrue(tap(stack))
        assertFalse("before Android has said that they are gone", tap(stack))
    }

    private val clipboard get() = app.getSystemService(ClipboardManager::class.java)

    private fun clip(): String? = clipboard.primaryClip?.getItemAt(0)?.text?.toString()

    @Test
    fun anExpandedCodeIsCopiedAndTheCardSaysSoForAMoment() {
        clipboard.clearPrimaryClip()
        post("com.sms", note("22000", "G-482913 is your Google verification code.") { read() })
        IslandInteractor.tapClock()
        assertTrue("only once expanded", card().unread.single().content.actions.isEmpty())
        expand("22000")
        assertEquals("first, as on the pop up", listOf("Copy", "Mark as read"), buttons("22000"))

        assertTrue(IslandInteractor.action(engine.snapshot.notifications!!.id, button("22000", "Copy")))
        assertEquals("482913", clip())
        assertTrue(clipboard.primaryClip!!.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertEquals(listOf("Copied", "Mark as read"), buttons("22000"))
        ShadowLooper.idleMainLooper(2L, TimeUnit.SECONDS)
        assertEquals("and can be copied again", listOf("Copy", "Mark as read"), buttons("22000"))
        assertTrue(row("22000").open)
        assertFalse("482913" in IslandLog.lines().joinToString("\n"))
    }

    @Test
    fun aCodeIsNotCopiedWithTheSwitchOffNorShownOnALockedPhone() {
        clipboard.clearPrimaryClip()
        post("com.sms", note("22000", "G-482913 is your Google verification code.") { read().public() })
        IslandInteractor.tapClock()
        expand("22000")
        val copy = button("22000", "Copy")
        val on = IslandSettingsStore.settings
        IslandSettingsStore.setForTest(on.copy(copyCodes = false))
        assertFalse("before the card has heard of it", press(copy))
        NotificationSource.onSettingsChanged(on, IslandSettingsStore.settings)
        settle()
        assertEquals(listOf("Mark as read"), buttons("22000"))
        assertNull(clip())

        IslandSettingsStore.setForTest(on)
        IslandInteractor.outsideTouch()
        lock(true)
        IslandInteractor.tapClock()
        press(card().unread.single().moreId)
        assertFalse("it waits for the unlock", card().unread.single().open)
        assertFalse("482913" in card().toString())
        assertTrue(card().unread.single().content.actions.isEmpty())
        unlockAndCarryOn()
        assertEquals(listOf("Copy", "Mark as read"), buttons("22000"))
    }

    @Test
    fun expandingAMessageCountsAsReadingIt() {
        NotificationSource.rankingForTest = RankingFacts(importance = 4)
        post("com.chat", note("Mia") { setCategory(Notification.CATEGORY_MESSAGE) })
        engine.dismissAlerts { true }
        settle()
        assertEquals(1, engine.snapshot.unreadStack!!.content.unread.size)
        IslandInteractor.tapClock()
        assertEquals("looking at the list is not reading it", 1, engine.snapshot.sourcesById["notif:unread"]!!.content.unread.size)
        expand("Mia")
        assertNull(engine.snapshot.sourcesById["notif:unread"])
        assertTrue("the card stays", row("Mia").open)
    }

    @Test
    fun aMessageOffersOnlyWhatItsAppTakes() {
        post("com.chat", note("Mia") { reply { setAllowFreeFormInput(false) } })
        IslandInteractor.tapClock()
        expand("Mia")
        assertEquals("no field to type in", emptyList<String>(), buttons("Mia"))
        assertTrue(answer("Mia", "On my way"))
        post("com.chat", note("Mia", "And?") { reply { setEditChoicesBeforeSending(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED) } })
        assertTrue(expand("Mia").content.reply!!.editBeforeSend)
        assertFalse("one to be edited first goes into the field", answer("Mia", "On my way"))
    }

    @Test
    fun withRepliesSwitchedOffNoMessageOffersOne() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, quickReply = false))
        post("com.chat", note("Mia") { reply().read() })
        IslandInteractor.tapClock()
        expand("Mia")
        assertEquals(listOf("Mark as read"), buttons("Mia"))
        assertNull(row("Mia").content.reply)
    }

    private fun picture(colour: Int) = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }

    private fun drawnPicture(title: String): Boolean {
        repeat(20) {
            settle()
            if (row(title).content.icon is IslandIcon.Image) return true
            Thread.sleep(25)
        }
        return false
    }

    @Test
    fun aRowShowsTheLargeIconOrTheSendersPictureWithTheAppBesideIt() {
        post("com.social", note("Tusk replied") { setLargeIcon(picture(Color.RED)) })
        val sender = Person.Builder().setName("Mia").setIcon(Icon.createWithBitmap(picture(Color.BLUE))).build()
        val me = Person.Builder().setName("Me").build()
        post(
            "com.chat",
            note("Mia") {
                setStyle(Notification.MessagingStyle(me).addMessage("Hi", 1L, sender).addMessage("Hello", 2L, null as Person?))
            },
        )
        post("com.mail", note("Invoice"))
        IslandInteractor.tapClock()

        assertTrue("a plain large icon", drawnPicture("Tusk replied"))
        assertEquals(IslandIcon.App("com.social"), row("Tusk replied").content.iconWithoutPicture)
        assertTrue("MessagingStyle's own picture of the sender", drawnPicture("Mia"))
        assertEquals(IslandIcon.App("com.mail"), row("Invoice").content.icon)
    }

    @Test
    fun aLockedPhoneThatHidesTheWordsHidesThePictureToo() {
        lockScreenSetting("allow_private_notifications", false)
        post("com.social", note("Tusk replied") { setLargeIcon(picture(Color.RED)) })
        lock(true)
        IslandInteractor.tapClock()
        assertFalse(drawnPicture(card().unread.single().content.title))
        assertEquals(IslandIcon.App("com.social"), card().unread.single().content.icon)
    }

    @Test
    fun clearingAStackLeavesTheOneInItThatMayNotBeCleared() {
        post("com.mail", note("Invoice"), id = 1)
        post("com.mail", note("Syncing") { setOngoing(true) }, id = 2)
        post("com.mail", note("Parcel"), id = 3)
        post("com.chat", note("Mia"))
        IslandInteractor.tapClock()
        assertEquals(listOf("Parcel x3", "Mia x1"), rows())

        assertTrue(press(row("Parcel").clearId))
        assertEquals(listOf("Syncing", "Mia"), posted())
        assertEquals(listOf("Syncing x1", "Mia x1"), rows())
        assertFalse(row("Syncing").clearable)
    }

    @Test
    fun newsArrivesOnTheOpenCardAndNotAsAPopUp() {
        NotificationSource.rankingForTest = RankingFacts(importance = 4)
        post("com.mail", note("Invoice"))
        settle()
        engine.dismissAlerts { true }
        IslandInteractor.tapClock()

        post("com.chat", note("Mia"))
        assertEquals(listOf("Invoice x1", "Mia x1"), rows())

        IslandInteractor.swipe(IslandSwipe.UP)
        post("com.chat", note("Sam"), id = 2)
        assertEquals("with the card closed it pops up again", "Sam", engine.snapshot.alertContent?.title)
    }

    @Test
    fun somethingLiveTakesTheIslandFromTheCard() {
        post("com.chat", note("Mia"))
        IslandInteractor.tapClock()
        engine.upsert(
            IslandSource(
                "timer:1", IslandSourceKind.TIMER, IslandLifecycle.ACTIVE, 1L, "test", 0L, 0L,
                IslandContent(IslandTemplate.STATUS, IslandIcon.Glyph(IslandGlyph.APP), 0, "Timer"),
            ),
        )
        assertEquals(IslandPresentation.COMPACT, engine.snapshot.presentation)
        engine.discard("timer:1")
        assertEquals("and it does not come back by itself", IslandPresentation.IDLE, engine.snapshot.presentation)
    }

    private fun lockScreenSetting(name: String, on: Boolean) =
        Settings.Secure.putInt(app.contentResolver, "lock_screen_$name", if (on) 1 else 0)

    private fun Notification.Builder.public() = setVisibility(Notification.VISIBILITY_PUBLIC)

    /** The card as a locked phone draws it, one line for each row with every word on it. */
    private fun lockedRows(): List<String> = card().forDisplay(locked = true).unread.map { row ->
        listOfNotNull(row.content.title, row.content.subtitle, row.content.appLabel, row.content.details?.longText).joinToString(" | ")
    }

    @Test
    fun aLockedPhoneListsWhatItsLockScreenDoesInFullWhereThePhoneShowsAllContent() {
        post("com.chat", note("Mia", "Secret plans") { reply() })
        post("com.weather", note("Rain at noon", "Take a coat") { public() })
        post("com.bank", note("Balance") { setVisibility(Notification.VISIBILITY_SECRET) })
        post("com.shop", note("Sign in", "Your code is 482913") { public() })
        lock(true)

        IslandInteractor.tapClock()

        // Every notification here was built by the test's own app, and says so.
        assertEquals(listOf("Mia | Secret plans | Island", "Rain at noon | Take a coat | Island", "Island"), lockedRows())
        assertFalse("a code stays hidden whatever the phone shows", "482913" in card().toString())
        assertTrue(card().unread.all { it.content.reply == null && it.content.actions.isEmpty() })
    }

    @Test
    fun aLockedPhoneThatHidesSensitiveContentNamesOnlyTheApp() {
        lockScreenSetting("allow_private_notifications", false)
        post("com.chat", note("Mia", "Secret plans") { reply() })
        lock(true)

        IslandInteractor.tapClock()

        assertEquals(listOf("Island"), lockedRows())
        val held = card().unread.single().content
        assertEquals("the app's logo and no photo", IslandIcon.App("com.chat"), held.icon)
        assertFalse("not even handed to what draws it", "Secret" in held.toString() || "Mia" in held.toString())
    }

    @Test
    fun theUsersOwnChoiceForAChannelHidesItsWordsOnALockedPhone() {
        NotificationSource.rankingForTest = RankingFacts(importance = 3, lockscreenVisibilityOverride = Notification.VISIBILITY_PRIVATE)
        post("com.chat", note("Mia", "Secret plans"))
        lock(true)

        IslandInteractor.tapClock()

        assertEquals(listOf("Island"), lockedRows())
        assertFalse("Secret" in card().toString())
        assertFalse("nor cleared unread", card().unread.single().clearable)
        assertTrue("nothing for Clear all", card().actions.isEmpty())
    }

    @Test
    fun aRowOnALockedPhoneOpensAfterTheUnlockAlsoWhenTheCardClosedUnderThePin() {
        post("com.chat", note("Mia") { setAutoCancel(true) })
        lock(true)
        IslandInteractor.tapClock()

        assertFalse("nothing is sent yet", press(card().unread.single().id))
        assertNull(shadowOf(app).nextStartedActivity)
        assertTrue(engine.notificationsOpen)

        IslandInteractor.outsideTouch()
        unlockAndCarryOn()
        assertEquals("open:Mia", shadowOf(app).nextStartedActivity.action)
        assertEquals("its app wanted it gone once it was tapped", emptyList<String>(), posted())
    }

    private fun unlockAndCarryOn() {
        lock(false)
        afterUnlock.removeAt(afterUnlock.lastIndex).invoke()
        settle()
    }

    @Test
    fun theArrowOnALockedPhoneUnlocksForAPrivateOneAndLeavesAnswersOffAPublicOne() {
        val call = Notification.Action.Builder(null, "Call", PendingIntent.getActivity(app, 3, Intent("call"), PendingIntent.FLAG_IMMUTABLE)).build()
        post("com.chat", note("Mia") { reply() })
        post("com.forum", note("Thread", "New answer") { public().reply().addAction(call).read() })
        lock(true)
        IslandInteractor.tapClock()

        expand("Thread")
        val shown = card().forDisplay(locked = true).unread.first { it.open }.content
        assertEquals("New answer", shown.subtitle)
        assertNull(shown.reply)
        assertEquals(listOf("Mark as read"), shown.actions.map { it.label })
        assertFalse("not drawn, so not pressed either", press(button("Thread", "Reply")))
        assertFalse(engine.snapshot.composing)
        assertNull(shadowOf(app).nextStartedActivity)
        assertTrue(press(button("Thread", "Mark as read")))

        press(row("Mia").moreId)
        assertFalse("the card waits with it", row("Mia").open)
        IslandInteractor.outsideTouch()
        unlockAndCarryOn()
        assertTrue("on the card, which closed under the PIN", row("Mia").open)
        assertEquals(listOf("On my way"), row("Mia").content.reply!!.suggestions)
    }

    @Test
    fun aLockedPhoneClearsWhatItMayAndKeepsWhatItHidesTheWordsOf() {
        lockScreenSetting("allow_private_notifications", false)
        post("com.chat", note("Mia"))
        post("com.weather", note("Rain at noon") { public() })
        lock(true)
        IslandInteractor.tapClock()

        val (mia, rain) = card().unread
        assertFalse(mia.clearable)
        assertFalse(press(mia.clearId))
        assertTrue(rain.clearable)
        press(card().actions.single().id)
        assertEquals(listOf("Mia"), posted())
        assertTrue("nothing left for Clear all", card().actions.isEmpty())
    }

    @Test
    fun aSummaryDoesNotTellOnTheLockScreenOfWhatThatLeavesOut() {
        post("com.bank", note("2 new payments") { setGroup("pay").setGroupSummary(true).public() }, id = 9)
        post("com.bank", note("Payment") { setGroup("pay").setVisibility(Notification.VISIBILITY_SECRET) }, id = 1)
        post("com.weather", note("Rain at noon") { public() })
        lock(true)
        IslandInteractor.tapClock()
        assertEquals(listOf("Rain at noon x1"), rows())
        press(card().actions.single().id)
        assertEquals("Clear all clears only what is listed", listOf("2 new payments", "Payment"), posted())
    }

    @Test
    fun withNothingForTheLockScreenTheClockOpensTheStatusCard() {
        lockScreenSetting("show_notifications", false)
        post("com.weather", note("Rain at noon") { public() })
        lock(true)
        IslandInteractor.tapClock()
        assertFalse(engine.notificationsOpen)
        assertTrue(engine.snapshot.glanceOpen)
        engine.collapse()

        lockScreenSetting("show_notifications", true)
        NotificationSource.rankingForTest = RankingFacts(importance = 3, lockscreenVisibilityOverride = Notification.VISIBILITY_SECRET)
        IslandInteractor.tapClock()
        assertFalse("the user's own choice for the channel", engine.notificationsOpen)
    }

    @Test
    fun lockingAndUnlockingUnderAnOpenCardChangesWhatItSaysAtOnce() {
        lockScreenSetting("allow_private_notifications", false)
        post("com.chat", note("Mia", "Secret plans"))
        IslandInteractor.tapClock()
        val row = row("Mia")
        assertTrue("before anything has been read again", card().forDisplay(locked = true).unread.isEmpty())

        lock(true)
        assertFalse("a press meant for the card as it was", press(row.clearId))
        assertEquals(listOf("Mia"), posted())
        assertEquals(listOf("Island"), lockedRows())
        assertFalse("Secret" in card().toString())

        lock(false)
        post("com.mail", note("Invoice"))
        assertEquals(listOf("Mia x1", "Invoice x1"), rows())
        assertEquals("Secret plans", row("Mia").content.subtitle)

        IslandRuntime.closeForDarkOrLockedScreen("test")
        assertFalse(engine.notificationsOpen)
    }

    @Test
    fun anAppKeptOffTheIslandIsNotListed() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, blockedPackages = setOf("com.mail")))
        post("com.mail", note("Invoice"))
        post("com.chat", note("Mia"))
        IslandInteractor.tapClock()
        assertEquals(listOf("Mia x1"), rows())
    }

    @Test
    fun theDebugReportHoldsNoneOfTheWords() {
        post("com.chat", note("Mia Wallace", "Secret plans") { reply() })
        val key = listener.activeNotifications.single().key
        IslandInteractor.tapClock()
        expand("Mia Wallace")
        press(button("Mia Wallace", "Reply"))
        IslandInteractor.endReply("test")
        assertTrue(answer("Mia Wallace", "On my way"))
        press(row("Mia Wallace").clearId)
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, "notifications card" in log)
        for (word in listOf("Wallace", "Secret", "On my way", key)) assertFalse(word, word in log)
    }
}
