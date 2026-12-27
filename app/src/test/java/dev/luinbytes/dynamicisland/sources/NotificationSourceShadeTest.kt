package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.IslandRuntime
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

    private fun settle() = ShadowLooper.idleMainLooper(300L, TimeUnit.MILLISECONDS)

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

    @Test
    fun theArrowOnOneNotificationShowsAllOfItWithItsAnswersAndTheCardIsBackAfterwards() {
        NotificationSource.rankingForTest = RankingFacts(importance = 3, smartReplies = listOf("Sounds good"))
        post("com.chat", note("Mia", "Running late") { reply() })
        IslandInteractor.tapClock()

        // As from a finger: the press arrives before the lift.
        IslandInteractor.touch(true)
        press(row("Mia").moreId)
        IslandInteractor.touch(false)

        val snapshot = engine.snapshot
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        assertTrue(snapshot.alertOpened)
        val shown = snapshot.alertContent!!
        assertEquals("Mia", shown.title)
        assertEquals(listOf("On my way", "Sounds good"), shown.reply!!.suggestions)
        assertEquals(listOf("Reply"), shown.actions.map { it.label })
        assertFalse("no keyboard until Reply is pressed", snapshot.composing)

        // It was asked for, so a new post under it and an ordinary importance do not take it away.
        post("com.chat", note("Mia", "Ten minutes") { reply() })
        assertEquals("Ten minutes", engine.snapshot.alertContent!!.subtitle)

        IslandInteractor.swipe(IslandSwipe.UP)
        assertEquals(listOf("Mia x1"), rows())
    }

    private fun chips(title: String): List<String> = row(title).content.actions.map { it.label }

    private fun chip(title: String, label: String): String = row(title).content.actions.first { it.label == label }.id

    @Test
    fun aReadyAnswerOnTheTopMessageIsSentOnceThroughItsAppAndTheCardStays() {
        post("com.mail", note("Invoice"))
        post("com.chat", note("Mia") { reply() })
        post("com.sms", note("Sam") { reply() })
        IslandInteractor.tapClock()
        assertEquals(listOf(emptyList(), listOf("Reply", "On my way"), emptyList()), listOf("Invoice", "Mia", "Sam").map(::chips))

        val answer = chip("Mia", "On my way")
        assertTrue(press(answer))
        val sent = shadowOf(app).broadcastIntents.filter { it.action == "reply" }
        assertEquals(listOf("On my way"), sent.map { RemoteInput.getResultsFromIntent(it).getCharSequence("reply_text").toString() })
        assertTrue(engine.notificationsOpen)
        assertEquals("nor does the next message take its place under the finger", listOf(emptyList<String>(), emptyList()), listOf("Mia", "Sam").map(::chips))
        assertFalse("a second tap", press(answer))
        assertEquals(1, shadowOf(app).broadcastIntents.count { it.action == "reply" })

        post("com.chat", note("Mia", "And you?") { reply() })
        assertEquals("a new message can be answered again", listOf("Reply", "On my way"), chips("Mia"))
    }

    @Test
    fun anAnswerDrawnForAnOlderPostIsNotSentToTheNewOne() {
        post("com.chat", note("Mia", "Lunch?") { reply() })
        IslandInteractor.tapClock()
        val old = chip("Mia", "On my way")
        post("com.chat", note("Mia", "Can I have your car?") { reply() })
        assertFalse(press(old))
        assertTrue(shadowOf(app).broadcastIntents.none { it.action == "reply" })
    }

    @Test
    fun replyOnTheTopMessageOpensItWithItsFieldAndTheCardIsBackAfterwards() {
        post("com.chat", note("Mia") { reply() })
        IslandInteractor.tapClock()
        IslandInteractor.touch(true)
        assertTrue(press(chip("Mia", "Reply")))
        IslandInteractor.touch(false)
        assertEquals("Mia", engine.snapshot.alertContent!!.title)
        assertTrue(engine.snapshot.composing)

        IslandInteractor.endReply("test")
        IslandInteractor.swipe(IslandSwipe.UP)
        assertEquals(listOf("Mia x1"), rows())
    }

    @Test
    fun aMessageOffersOnlyWhatItsAppTakesFromARow() {
        post("com.chat", note("Mia") { reply { setAllowFreeFormInput(false) } })
        IslandInteractor.tapClock()
        assertEquals("no field to type in", listOf("On my way"), chips("Mia"))
        post("com.chat", note("Mia") { reply { setEditChoicesBeforeSending(RemoteInput.EDIT_CHOICES_BEFORE_SENDING_ENABLED) } })
        assertEquals("an answer to be edited first waits for the field", listOf("Reply"), chips("Mia"))
    }

    @Test
    fun withRepliesSwitchedOffNoMessageOffersOne() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, quickReply = false))
        post("com.chat", note("Mia") { reply() })
        IslandInteractor.tapClock()
        assertEquals(emptyList<String>(), chips("Mia"))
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
    fun whatClosesTheCardClosesItUnderAPopUpToo() {
        post("com.chat", note("Mia"))
        IslandInteractor.tapClock()
        press(row("Mia").moreId)

        // As when the phone locks, or a finger touches the app beside it.
        IslandInteractor.outsideTouch()
        assertEquals(IslandPresentation.IDLE, engine.snapshot.presentation)
        assertFalse(engine.notificationsOpen)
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
        val read = Notification.Action.Builder(null, "Mark as read", PendingIntent.getBroadcast(app, 4, Intent("read"), PendingIntent.FLAG_IMMUTABLE)).build()
        post("com.chat", note("Mia") { reply() })
        post("com.forum", note("Thread", "New answer") { public().reply().addAction(call).addAction(read) })
        lock(true)
        IslandInteractor.tapClock()

        press(row("Thread").moreId)
        assertTrue(engine.snapshot.alertOpened)
        val shown = engine.snapshot.alertContent!!.forDisplay(locked = true)
        assertEquals("New answer", shown.subtitle)
        assertNull(shown.reply)
        assertEquals(listOf("Mark as read"), shown.actions.map { it.label })
        IslandInteractor.swipe(IslandSwipe.UP)

        press(row("Mia").moreId)
        assertEquals("the card waits with it", IslandPresentation.EXPANDED, engine.snapshot.presentation)
        unlockAndCarryOn()
        assertEquals("Mia", engine.snapshot.alertContent!!.title)
        assertEquals(listOf("On my way"), engine.snapshot.alertContent!!.reply!!.suggestions)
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
        press(row("Mia Wallace").moreId)
        IslandInteractor.swipe(IslandSwipe.UP)
        assertTrue(press(chip("Mia Wallace", "On my way")))
        press(row("Mia Wallace").clearId)
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, "notifications card" in log)
        for (word in listOf("Wallace", "Secret", "On my way", key)) assertFalse(word, word in log)
    }
}
