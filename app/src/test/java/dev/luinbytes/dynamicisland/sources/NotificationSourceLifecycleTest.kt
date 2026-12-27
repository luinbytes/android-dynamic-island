package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * The life of a notification inside the Island, driven through the real adapter and the real
 * engine: something going off, a new stage, and an activity that stops being kept up to date.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationSourceLifecycleTest {
    class Listener : NotificationListenerService()

    private val engine = IslandStateEngine
    private val clock = "com.example.clock"
    private val rides = "com.example.rides"
    private val minute = 60_000L

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        NotificationSource.rankingForTest = RankingFacts(importance = 4)
        NotificationSource.onListenerConnected(Robolectric.setupService(Listener::class.java))
    }

    @After
    fun tearDown() {
        NotificationSource.onListenerDisconnected()
        NotificationSource.rankingForTest = null
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun pass(millis: Long) = ShadowLooper.idleMainLooper(millis, TimeUnit.MILLISECONDS)

    private fun builder(title: String, text: String = "Text"): Notification.Builder =
        Notification.Builder(RuntimeEnvironment.getApplication(), "channel")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)

    private fun intent(action: String): PendingIntent = PendingIntent.getBroadcast(
        RuntimeEnvironment.getApplication(),
        0,
        Intent(action).setPackage(clock),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun sbn(pkg: String, notification: Notification, id: Int = 1, postTime: Long = 1_000L) =
        StatusBarNotification(pkg, pkg, id, null, 10_001, 0, 0, notification, Process.myUserHandle(), postTime)

    private fun post(pkg: String, notification: Notification, id: Int = 1, postTime: Long = 1_000L): String {
        val posted = sbn(pkg, notification, id, postTime)
        NotificationSource.onNotificationPosted(posted, null)
        return "notif:" + posted.key
    }

    private fun remove(pkg: String, notification: Notification, id: Int = 1) =
        NotificationSource.onNotificationRemoved(sbn(pkg, notification, id), 0)

    private fun source(id: String): IslandSource? = engine.snapshot.sourcesById[id]

    // region Alarms and clock timers going off

    private fun alarm(text: String = "07:00"): Notification = builder("Wake up", text)
        .setCategory(Notification.CATEGORY_ALARM)
        .setOngoing(true)
        .setFullScreenIntent(intent("ring"), true)
        .addAction(Notification.Action.Builder(null, "Snooze", intent("snooze")).build())
        .addAction(Notification.Action.Builder(null, "Stop", intent("stop")).build())
        .build()

    private fun runningTimer(): Notification = builder("Timer", "Running")
        .setCategory(Notification.CATEGORY_ALARM)
        .setOngoing(true)
        .setUsesChronometer(true)
        .setChronometerCountDown(true)
        .setWhen(System.currentTimeMillis() + 10 * minute)
        .build()

    @Test
    fun anAlarmOpensACardThatStaysAndAPillBehindIt() {
        val id = post(clock, alarm())
        val alert = engine.snapshot.alert
        assertNotNull(alert)
        alert!!
        assertTrue(alert.untilDismissed)
        assertTrue("an alarm shows over a fullscreen app too", alert.urgent)
        assertEquals(id, alert.sourceId)
        assertEquals(listOf("Snooze", "Stop"), alert.content.actions.map { it.label })
        val pill = source(id)!!
        assertEquals(IslandSourceKind.TIMER, pill.kind)
        assertEquals(IslandPriority.TIMER_FINISHED, pill.priority)
        assertEquals(IslandLifecycle.ACTIVE, pill.lifecycle)
    }

    @Test
    fun aClockThatPostsAgainDoesNotBringBackACardThatWasSwipedAway() {
        val id = post(clock, alarm())
        val alertId = engine.snapshot.alert!!.id
        // The swipe: the card goes, the pill stays.
        assertTrue(engine.dismissAlert(alertId))
        assertNull(engine.snapshot.alert)
        repeat(5) { second ->
            pass(1_000L)
            post(clock, alarm("07:00, ringing for ${second + 1} s"))
        }
        assertNull(engine.snapshot.alert)
        assertTrue(engine.alerts.isEmpty())
        assertEquals(IslandPriority.TIMER_FINISHED, source(id)!!.priority)
    }

    @Test
    fun theCardGoesWhenTheAlarmIsStopped() {
        val id = post(clock, alarm())
        assertNotNull(engine.snapshot.alert)
        // The clock takes its notification away.
        remove(clock, alarm())
        assertNull(engine.snapshot.alert)
        assertTrue(engine.alerts.isEmpty())
        assertNull(source(id))
    }

    @Test
    fun theCardGoesWhenTheSameNotificationIsNoLongerGoingOff() {
        val id = post(clock, alarm())
        assertNotNull(engine.snapshot.alert)
        pass(2_000L)
        // "Add 1 min": the clock swaps its running timer in under the same key.
        post(clock, runningTimer())
        assertNull(engine.snapshot.alert)
        assertTrue(engine.alerts.isEmpty())
        val pill = source(id)!!
        assertEquals(IslandPriority.TIMER, pill.priority)
        // And it rings again later: that is a new episode, so the card is back.
        pass(2_000L)
        post(clock, alarm())
        assertTrue(engine.snapshot.alert!!.untilDismissed)
        assertEquals(IslandPriority.TIMER_FINISHED, source(id)!!.priority)
    }

    @Test
    fun twoAlarmsQueueTwoCards() {
        val first = post(clock, alarm(), id = 1)
        val second = post(clock, alarm("07:05"), id = 2)
        assertEquals(listOf(first, second), engine.alerts.map { it.sourceId })
        assertTrue(engine.alerts.all { it.untilDismissed })
    }

    @Test
    fun alarmsTurnedOffShowNothing() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, alarmsEnabled = false))
        val id = post(clock, alarm())
        assertNull(engine.snapshot.alert)
        assertNull(source(id))
    }

    @Test
    fun theScreenRecordingSwitchAppliesToWhatIsAlreadyPosted() {
        val id = post(clock, runningTimer())
        assertNotNull(source(id))

        // The test listener reports nothing posted, so a second look at what is posted ends the
        // activity: that it ends is the proof the switch made the source look again.
        val before = IslandSettings(haptics = false)
        NotificationSource.onSettingsChanged(before, before.copy(recordingActivity = false))
        assertNull("the switch made the source look again at what is posted", source(id))
    }

    private fun publicAlarm(): Notification = builder("Wake up", "07:00")
        .setCategory(Notification.CATEGORY_ALARM)
        .setOngoing(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setFullScreenIntent(intent("ring"), true)
        .build()

    private fun channelTurnedPrivate() {
        NotificationSource.rankingForTest =
            RankingFacts(importance = 4, lockscreenVisibilityOverride = Notification.VISIBILITY_PRIVATE)
    }

    /** The user's choice to show private text on the lock screen, which a test device lacks. */
    private fun allowPrivateTextOnTheLockScreen() {
        android.provider.Settings.Secure.putInt(
            RuntimeEnvironment.getApplication().contentResolver,
            "lock_screen_allow_private_notifications",
            1,
        )
        // The choice is read on a post, and a changed choice starts a fresh look at what is
        // posted, which a test listener answers with nothing. So it is read here, ahead of the test.
        post(clock, runningTimer(), id = 99)
    }

    @Test
    fun anAlarmCardThatIsUpTurnsPrivateWhenItsChannelDoes() {
        allowPrivateTextOnTheLockScreen()
        post(clock, publicAlarm())
        assertFalse(engine.snapshot.alert!!.content.sensitive)
        channelTurnedPrivate()
        post(clock, publicAlarm())
        val alert = engine.snapshot.alert
        assertNotNull("the card stays, it is still ringing", alert)
        assertTrue(alert!!.content.sensitive)
        assertTrue(alert.untilDismissed)
    }

    @Test
    fun turningPrivateDoesNotBringBackAnAlarmCardThatWasSwipedAway() {
        allowPrivateTextOnTheLockScreen()
        post(clock, publicAlarm())
        assertFalse(engine.snapshot.alert!!.content.sensitive)
        engine.dismissAlert(engine.snapshot.alert!!.id)
        channelTurnedPrivate()
        post(clock, publicAlarm())
        assertNull(engine.snapshot.alert)
    }

    private fun alarmWithButtons(vararg labels: String): Notification = builder("Wake up", "07:00")
        .setCategory(Notification.CATEGORY_ALARM)
        .setOngoing(true)
        .setFullScreenIntent(intent("ring"), true)
        .apply { labels.forEach { addAction(Notification.Action.Builder(null, it, intent(it)).build()) } }
        .build()

    @Test
    fun anAlarmCardThatIsUpFollowsTheAppsButtonsWhenTheySwapPlaces() {
        val id = post(clock, alarmWithButtons("Snooze", "Stop"))
        assertEquals(listOf("Snooze", "Stop"), engine.snapshot.alert!!.content.actions.map { it.label })
        post(clock, alarmWithButtons("Stop", "Snooze"))
        val onTheCard = engine.snapshot.alert!!.content.actions
        assertEquals(listOf("Stop", "Snooze"), onTheCard.map { it.label })
        // The pill behind it names the same buttons at the same places, with no pacing gap.
        val behind = source(id)!!.content.actions
        assertEquals(onTheCard.map { it.id to it.label }, behind.map { it.id to it.label })
    }

    @Test
    fun changedButtonsDoNotBringBackAnAlarmCardThatWasSwipedAway() {
        post(clock, alarmWithButtons("Snooze", "Stop"))
        engine.dismissAlert(engine.snapshot.alert!!.id)
        post(clock, alarmWithButtons("Stop", "Snooze"))
        assertNull(engine.snapshot.alert)
    }

    @Test
    fun doNotDisturbComingOnTakesTheAlarmCardAwayAndKeepsThePill() {
        val id = post(clock, alarm())
        assertNotNull(engine.snapshot.alert)
        NotificationSource.rankingForTest = RankingFacts(importance = 4, matchesInterruptionFilter = false)
        post(clock, alarm())
        assertNull(engine.snapshot.alert)
        assertNotNull(source(id))
        // Lifted again: the same alarm is not announced a second time.
        NotificationSource.rankingForTest = RankingFacts(importance = 4)
        post(clock, alarm())
        assertNull(engine.snapshot.alert)
    }

    private fun message(visibility: Int): Notification = builder("Ana", "See you at eight")
        .setVisibility(visibility)
        .setOnlyAlertOnce(true)
        .build()

    @Test
    fun aPopUpGoesWhenAQuietRepostTurnsItPrivate() {
        allowPrivateTextOnTheLockScreen()
        post(rides, message(Notification.VISIBILITY_PUBLIC))
        val alert = engine.snapshot.alert
        assertNotNull(alert)
        assertFalse(alert!!.content.sensitive)
        // Alerts only once, so this repost announces nothing and raises no new pop up.
        post(rides, message(Notification.VISIBILITY_PRIVATE))
        assertNull(engine.snapshot.alert)
    }

    @Test
    fun aPrivateMessageThatArrivesOnALockedPhoneCanBePulledOpenOnceItIsUnlocked() {
        val keyguard = org.robolectric.Shadows.shadowOf(
            RuntimeEnvironment.getApplication().getSystemService(android.app.KeyguardManager::class.java),
        )
        keyguard.setKeyguardLocked(true)
        try {
            // A changed lock state starts a fresh look at what is posted, so it is read ahead of the test.
            post(clock, runningTimer(), id = 99)
            post(rides, message(Notification.VISIBILITY_PRIVATE))
            val alert = engine.snapshot.alert
            assertNotNull(alert)
            assertTrue(alert!!.content.sensitive)
            assertNull("locked, it shows who it is from and does not open", engine.snapshot.pulledOpen(locked = true))
            assertNull(alert.content.forDisplay(locked = true).subtitle)
            assertEquals("See you at eight", alert.content.forDisplay(locked = false).subtitle)
            assertNotNull("unlocked, the same pop up opens", engine.snapshot.pulledOpen(locked = false))
        } finally {
            keyguard.setKeyguardLocked(false)
        }
    }

    private fun chat(text: String?, quiet: Boolean = false, title: String? = "Ana"): Notification =
        Notification.Builder(RuntimeEnvironment.getApplication(), "channel")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .apply { if (title != null) setContentTitle(title) }
            .apply { if (text != null) setContentText(text) }
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(quiet)
            .build()

    private fun log(): String = dev.luinbytes.dynamicisland.core.IslandLog.lines().joinToString("\n")

    @Test
    fun aQuietRepostWithOtherWordsChangesThePopUpThatIsUp() {
        post(rides, chat("Secret plan at 9", quiet = true))
        val first = engine.snapshot.alert!!
        assertEquals("Secret plan at 9", first.content.subtitle)
        assertTrue(engine.openAlert(first.id))

        // How an app takes a message back or edits it: the same notification, posted quietly.
        post(rides, chat("This message was deleted", quiet = true))

        val now = engine.snapshot.alert!!
        assertEquals("the same pop up", first.id, now.id)
        assertEquals("This message was deleted", now.content.subtitle)
        assertEquals("This message was deleted", engine.snapshot.alertContent!!.subtitle)
        assertTrue("still pulled open", engine.snapshot.alertOpened)
        assertEquals("in place, not a second one", 1, engine.alerts.size)
        assertFalse("never the words", log().contains("Secret") || log().contains("deleted"))
    }

    @Test
    fun aQuietRepostThatSaysTheSameRedrawsNothing() {
        post(rides, chat("See you at eight", quiet = true))
        val first = engine.snapshot.alert
        post(rides, chat("See you at eight", quiet = true))
        assertTrue("the very same pop up", first === engine.snapshot.alert)
    }

    @Test
    fun aQuietRepostWithNothingLeftToSayEndsThePopUp() {
        post(rides, chat("Secret plan at 9", quiet = true))
        assertNotNull(engine.snapshot.alert)
        post(rides, chat(null, quiet = true, title = null))
        assertNull(engine.snapshot.alert)
        assertTrue(engine.alerts.isEmpty())
    }

    @Test
    fun aWaitingPopUpAlsoGetsTheNewWords() {
        post(clock, alarm())
        post(rides, chat("Secret plan at 9", quiet = true))
        val waiting = engine.alerts.single { it.id.startsWith("notif-alert:") && it.sourceId!!.contains(rides) }
        assertFalse("the alarm card is the one showing", engine.snapshot.alert === waiting)
        post(rides, chat("This message was deleted", quiet = true))
        assertEquals("This message was deleted", engine.alerts.single { it.id == waiting.id }.content.subtitle)
        assertEquals(2, engine.alerts.size)
    }

    @Test
    fun twoMessagesInsideTheGapShowTheNewerOneWithoutAnnouncingItTwice() {
        post(rides, chat("first"))
        val first = engine.snapshot.alert!!
        assertEquals("first", first.content.subtitle)
        pass(300L)
        post(rides, chat("second"))
        val now = engine.snapshot.alert!!
        assertEquals(first.id, now.id)
        assertEquals("the pop up says what its tap opens", "second", now.content.subtitle)
        assertEquals(1, engine.alerts.size)
        assertTrue(log(), log().contains("pop up held back"))
        assertTrue(log(), log().contains("redrawn=true"))
    }

    @Test
    fun aMessageInsideTheGapIsNotBroughtBackOnceItsPopUpWasSwipedAway() {
        post(rides, chat("first"))
        engine.dismissAlert(engine.snapshot.alert!!.id)
        pass(300L)
        post(rides, chat("second"))
        assertNull("held back as before", engine.snapshot.alert)
    }

    @Test
    fun aFullPopUpMemoryNeverLeavesAPopUpThatATapCannotReach() {
        // More conversations than are remembered, each with its notification still posted.
        for (n in 1..32) post(rides, chat("message $n"), id = n)
        engine.dismissAlerts { true }
        pass(5_000L)
        // The oldest one pops up again and is on screen when one more conversation arrives.
        post(rides, chat("again"), id = 1)
        val showing = engine.snapshot.alert!!
        assertEquals("again", showing.content.subtitle)
        post(rides, chat("one more"), id = 33)

        assertTrue("the one on screen stays", engine.alerts.any { it.id == showing.id })
        assertTrue(log(), log().contains("pop up memory full"))
        // And it is still known: Do Not Disturb coming on reaches it like any other.
        NotificationSource.rankingForTest = RankingFacts(importance = 4, matchesInterruptionFilter = false)
        NotificationSource.onNotificationRankingUpdate(
            org.robolectric.shadow.api.Shadow.newInstanceOf(android.service.notification.NotificationListenerService.RankingMap::class.java),
        )
        assertTrue("nothing is left behind that no rule reaches", engine.alerts.isEmpty())
    }

    @Test
    fun aNewStageHeldBackByTheFullscreenRuleDoesNotUndoASwipeAway() {
        val id = post(rides, quietRide("12 min"))
        assertTrue(engine.setHidden(id, true))
        pass(5_000L)
        engine.setFloor(dev.luinbytes.dynamicisland.core.IslandPriority.NAVIGATION)
        post(rides, quietRide("Here"))
        assertNull("no pop up over the fullscreen app", engine.snapshot.alert)
        engine.setFloor(0)
        assertTrue("so the swipe away still holds", id in engine.snapshot.hiddenIds)
        assertTrue(log(), log().contains("held back by the fullscreen rule"))
    }

    @Test
    fun aPopUpGoesWhenDoNotDisturbComesOnUnderIt() {
        post(rides, message(Notification.VISIBILITY_PUBLIC))
        assertNotNull(engine.snapshot.alert)
        NotificationSource.rankingForTest = RankingFacts(importance = 4, matchesInterruptionFilter = false)
        NotificationSource.onNotificationRankingUpdate(
            org.robolectric.shadow.api.Shadow.newInstanceOf(android.service.notification.NotificationListenerService.RankingMap::class.java),
        )
        assertNull(engine.snapshot.alert)
        assertTrue("nothing is left waiting either", engine.alerts.isEmpty())
    }

    @Test
    fun aPopUpGoesWhenItsChannelIsTurnedDown() {
        post(rides, message(Notification.VISIBILITY_PUBLIC))
        assertNotNull(engine.snapshot.alert)
        NotificationSource.rankingForTest = RankingFacts(importance = 3)
        NotificationSource.onNotificationRankingUpdate(
            org.robolectric.shadow.api.Shadow.newInstanceOf(android.service.notification.NotificationListenerService.RankingMap::class.java),
        )
        assertNull(engine.snapshot.alert)
        assertTrue("nothing is left waiting either", engine.alerts.isEmpty())
    }

    @Test
    fun aPopUpGoesWhenAQuietRepostArrivesUnderDoNotDisturb() {
        post(rides, message(Notification.VISIBILITY_PUBLIC))
        assertNotNull(engine.snapshot.alert)
        NotificationSource.rankingForTest = RankingFacts(importance = 4, matchesInterruptionFilter = false)
        post(rides, message(Notification.VISIBILITY_PUBLIC))
        assertNull(engine.snapshot.alert)
    }

    @Test
    fun aRunningTimerNeverOpensACard() {
        val id = post(clock, runningTimer())
        assertNull(engine.snapshot.alert)
        assertEquals(IslandPriority.TIMER, source(id)!!.priority)
    }

    @Test
    fun theListenerGoingAwayTakesTheCardWithIt() {
        post(clock, alarm())
        NotificationSource.onListenerDisconnected()
        assertNull(engine.snapshot.alert)
        assertTrue(engine.snapshot.sourcesById.isEmpty())
    }

    // endregion

    // region Opening on a new stage

    private fun ride(title: String, text: String = "Marco is 3 stops away", progress: Int = 20): Notification =
        builder(title, text)
            .setOngoing(true)
            .setProgress(100, progress, false)
            .addAction(Notification.Action.Builder(null, "Cancel", intent("cancel")).build())
            .build()

    @Test
    fun aNewStageGlanceGoesWhenDoNotDisturbComesOnAndItsActivityStays() {
        val id = post(rides, ride("Arriving in 12 min"))
        pass(5_000L)
        post(rides, ride("Arrived"))
        assertTrue(engine.snapshot.alert!!.id.startsWith("notif-update:"))
        NotificationSource.rankingForTest = RankingFacts(importance = 4, matchesInterruptionFilter = false)
        NotificationSource.onNotificationRankingUpdate(
            org.robolectric.shadow.api.Shadow.newInstanceOf(android.service.notification.NotificationListenerService.RankingMap::class.java),
        )
        assertNull(engine.snapshot.alert)
        assertNotNull("the activity itself is kept", source(id))
    }

    @Test
    fun aNewStageOpensTheIslandForAMomentWithoutButtons() {
        val id = post(rides, ride("Arriving in 12 min"))
        assertNull(engine.snapshot.alert)
        pass(5_000L)
        post(rides, ride("Arrived"))
        val alert = engine.snapshot.alert
        assertNotNull(alert)
        alert!!
        assertTrue(alert.id.startsWith("notif-update:"))
        assertEquals(id, alert.sourceId)
        assertEquals("Arrived", alert.content.title)
        assertTrue("a glance has no buttons", alert.content.actions.isEmpty())
        assertFalse(alert.untilDismissed)
        assertFalse(alert.urgent)
        assertNull(alert.detail)
        // The pill already says the same, with its button.
        assertEquals("Arrived", source(id)!!.content.title)
        assertEquals(listOf("Cancel"), source(id)!!.content.actions.map { it.label })
        // Pulling it down opens the activity's own card.
        assertEquals(id, engine.snapshot.pulledOpen(locked = false)?.expandedSourceId)
    }

    @Test
    fun tickingNumbersAndBodyTextNeverOpenIt() {
        post(rides, ride("Arriving in 12 min"))
        for ((index, title) in listOf("Arriving in 11 min", "Arriving in 9 min", "Arriving in 1 min").withIndex()) {
            pass(5_000L)
            post(rides, ride(title, text = "Marco is ${3 - index} stops away", progress = 30 + 10 * index))
            assertNull(title, engine.snapshot.alert)
        }
    }

    @Test
    fun theSwitchTurnsItOff() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, alertingUpdates = false))
        val id = post(rides, ride("Arriving"))
        pass(5_000L)
        post(rides, ride("Arrived"))
        assertNull(engine.snapshot.alert)
        assertEquals("Arrived", source(id)!!.content.title)
    }

    @Test
    fun aQuietChannelNeverOpensIt() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        post(rides, ride("Arriving"))
        pass(5_000L)
        post(rides, ride("Arrived"))
        assertNull(engine.snapshot.alert)
    }

    /** A ride whose title never changes: what it calls critical is the only thing that says where it is. */
    private fun quietRide(critical: String): Notification = ride("Your ride").apply {
        extras.putCharSequence("android.shortCriticalText", critical)
    }

    @Test
    fun aNewStageBringsBackAnActivityThatWasSwipedAway() {
        val id = post(rides, quietRide("12 min"))
        assertTrue(engine.setHidden(id, true))
        assertTrue(id in engine.snapshot.hiddenIds)
        pass(5_000L)
        // A tick is not a reason to come back.
        post(rides, quietRide("9 min"))
        assertTrue(id in engine.snapshot.hiddenIds)
        assertNull(engine.snapshot.alert)
        pass(5_000L)
        // The title is the same, so only the new stage brings it back.
        post(rides, quietRide("Here"))
        assertFalse(id in engine.snapshot.hiddenIds)
        assertEquals(id, engine.snapshot.alert?.sourceId)
    }

    @Test
    fun itDoesNotOpenOverItsOwnOpenCard() {
        val id = post(rides, ride("Arriving"))
        assertTrue(engine.setExpanded(id, true))
        pass(5_000L)
        post(rides, ride("Arrived"))
        assertNull(engine.snapshot.alert)
        assertTrue(engine.alerts.isEmpty())
        assertEquals("Arrived", source(id)!!.content.title)
    }

    @Test
    fun aStageThatCannotBeShownNowIsLetGoNotKeptForLater() {
        post(rides, ride("Arriving"))
        pass(5_000L)
        // Something else is up: an alarm.
        post(clock, alarm())
        val showing = engine.snapshot.alert!!.id
        post(rides, ride("Arrived"))
        assertEquals(listOf(showing), engine.alerts.map { it.id })
        // Nor while a finger is on the Island.
        engine.dismissAlert(showing)
        engine.setHeld(true)
        pass(1_000L)
        post(rides, ride("Enjoy your trip"))
        assertTrue(engine.alerts.isEmpty())
        engine.setHeld(false)
        assertNull(engine.snapshot.alert)
        // Neither refusal counts against the next stage, which opens at once.
        pass(1_000L)
        post(rides, ride("Rate your driver"))
        assertNotNull(engine.snapshot.alert)
    }

    @Test
    fun oneActivityOpensItAtMostEveryTwentySeconds() {
        post(rides, ride("Arriving"))
        pass(5_000L)
        post(rides, ride("Almost there"))
        val first = engine.snapshot.alert!!
        engine.dismissAlert(first.id)
        pass(10_000L)
        post(rides, ride("Arrived"))
        assertNull(engine.snapshot.alert)
        pass(NotificationAdmission.UPDATE_GAP_MS)
        post(rides, ride("Enjoy"))
        assertNotNull(engine.snapshot.alert)
    }

    @Test
    fun thePopUpGoesWithItsActivity() {
        post(rides, ride("Arriving"))
        pass(5_000L)
        post(rides, ride("Arrived"))
        assertNotNull(engine.snapshot.alert)
        remove(rides, ride("Arrived"))
        assertNull(engine.snapshot.alert)
        assertTrue(engine.alerts.isEmpty())
    }

    // endregion

    // region Opening before a turn

    private val maps = "com.google.android.apps.maps"

    /** What Google Maps posts while it navigates: no category, the distance as the title. */
    private fun directions(distance: String, instruction: String = "Turn left onto Main St"): Notification =
        Notification.Builder(RuntimeEnvironment.getApplication(), "navigation_notification_channel")
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle(distance)
            .setContentText(instruction)
            .setSubText("12 min · 10:42")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    @Test
    fun anApproachingTurnOpensTheIslandOnceWithTheInstruction() {
        val id = post(maps, directions("600 m"))
        val pill = source(id)!!
        assertEquals(IslandSourceKind.NAVIGATION, pill.kind)
        assertEquals("Turn left onto Main St", pill.content.title)
        assertEquals("12 min · 10:42", pill.content.subtitle)
        assertEquals(IslandAccessory.Label("600 m"), pill.content.accessory)
        pass(3_000L)
        post(maps, directions("350 m"))
        assertNull("still far from the turn", engine.snapshot.alert)
        pass(3_000L)
        post(maps, directions("200 m"))
        val alert = engine.snapshot.alert!!
        assertEquals(id, alert.sourceId)
        assertEquals("Turn left onto Main St", alert.content.title)
        assertEquals(IslandAccessory.Label("200 m"), alert.content.accessory)
        assertFalse(alert.urgent)
        engine.dismissAlert(alert.id)
        for (distance in listOf("150 m", "100 m", "50 m")) {
            pass(3_000L)
            post(maps, directions(distance))
            assertNull("once per turn, not at $distance", engine.snapshot.alert)
        }
        // The next turn opens it again, without the wait a new stage has.
        pass(3_000L)
        post(maps, directions("180 m", "Turn right onto Elm Rd"))
        assertEquals("Turn right onto Elm Rd", engine.snapshot.alert?.content?.title)
        assertTrue(log(), log().contains("approaching turn $maps"))
        assertFalse("the log never holds the instruction", log().contains("Elm Rd"))
    }

    @Test
    fun aSilentNavigationChannelStillOpensForATurn() {
        // Maps speaks the turn itself, so its notification makes no sound.
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        post(maps, directions("400 m"))
        post(maps, directions("190 m"))
        assertNotNull(engine.snapshot.alert)
    }

    @Test
    fun theSwitchAndDoNotDisturbKeepItClosed() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, alertingUpdates = false))
        post(maps, directions("400 m"))
        post(maps, directions("190 m"))
        assertNull(engine.snapshot.alert)
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        NotificationSource.rankingForTest = RankingFacts(importance = 4, matchesInterruptionFilter = false)
        post(maps, directions("190 m", "Turn right onto Elm Rd"))
        assertNull(engine.snapshot.alert)
    }

    @Test
    fun aTurnThatCannotBeShownNowStaysDueUntilANewPost() {
        post(maps, directions("400 m"))
        engine.setHeld(true)
        post(maps, directions("190 m"))
        assertTrue("nothing opens under a finger", engine.alerts.isEmpty())
        engine.setHeld(false)
        // A change of ranking replays what is posted. That is not news, so it opens nothing.
        NotificationSource.rankingForTest = RankingFacts(importance = 3)
        NotificationSource.onNotificationRankingUpdate(
            org.robolectric.shadow.api.Shadow.newInstanceOf(NotificationListenerService.RankingMap::class.java),
        )
        assertNull(engine.snapshot.alert)
        // The next post is still before the turn.
        post(maps, directions("150 m"))
        assertEquals("Turn left onto Main St", engine.snapshot.alert?.content?.title)
    }

    // endregion

    // region Activities that stopped updating

    private fun upload(progress: Int, text: String = "Uploading"): Notification =
        builder("Holiday video", text).setOngoing(true).setProgress(100, progress, false).build()

    @Test
    fun aBarThatStopsMovingIsDimmedAndStepsBack() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        val id = post(rides, upload(40))
        assertEquals(IslandLifecycle.ACTIVE, source(id)!!.lifecycle)
        assertEquals(IslandPriority.PROGRESS, source(id)!!.priority)
        pass(29 * minute)
        assertEquals(IslandLifecycle.ACTIVE, source(id)!!.lifecycle)
        pass(2 * minute)
        val stale = source(id)!!
        assertEquals(IslandLifecycle.STALE, stale.lifecycle)
        assertEquals(IslandPriority.STALE, stale.priority)
        // What it shows is what the app last published. Nothing is written about it.
        assertEquals("Holiday video", stale.content.title)
        assertEquals("Uploading", stale.content.subtitle)
        // It is not a hide: nothing is "hidden by you".
        assertTrue(engine.snapshot.hiddenIds.isEmpty())
    }

    @Test
    fun aDimmedBarStillLosesItsClockWhenItsCountdownEnds() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        val notification = builder("Holiday video", "Uploading").setOngoing(true).setProgress(100, 40, false)
            .setUsesChronometer(true).setChronometerCountDown(true).setWhen(System.currentTimeMillis() + 45 * minute).build()
        val id = post(rides, notification)
        pass(31 * minute)
        assertEquals(IslandLifecycle.STALE, source(id)!!.lifecycle)
        assertTrue(source(id)!!.content.accessory is IslandAccessory.Countdown)
        pass(15 * minute)
        assertFalse("a dead 0:00", source(id)!!.content.accessory is IslandAccessory.Countdown)
        pass(15 * minute)
        assertNull("parked at the same time as without a countdown", source(id))
    }

    @Test
    fun anHourOldDownloadGivesThePillToWhatHasJustStarted() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        pass(2 * 60 * minute)
        val download = post(rides, upload(40), postTime = System.currentTimeMillis() - 60 * minute)
        assertEquals(download, engine.snapshot.selectedId)
        TestActivitySource.show()
        assertEquals(source(download)!!.priority, source(TestActivitySource.SOURCE_ID)!!.priority)
        assertEquals(TestActivitySource.SOURCE_ID, engine.snapshot.selectedId)
        TestActivitySource.end("test over")
    }

    @Test
    fun postingTheSameThingAgainDoesNotKeepItFresh() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        val id = post(rides, upload(40))
        repeat(31) {
            pass(minute)
            post(rides, upload(40))
        }
        assertEquals(IslandLifecycle.STALE, source(id)!!.lifecycle)
    }

    @Test
    fun aChangeMakesItFreshAgain() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        val id = post(rides, upload(40))
        pass(31 * minute)
        assertEquals(IslandLifecycle.STALE, source(id)!!.lifecycle)
        post(rides, upload(41))
        pass(1_000L)
        val fresh = source(id)!!
        assertEquals(IslandLifecycle.ACTIVE, fresh.lifecycle)
        assertEquals(IslandPriority.PROGRESS, fresh.priority)
        // And the half hour starts again.
        pass(29 * minute)
        assertEquals(IslandLifecycle.ACTIVE, source(id)!!.lifecycle)
        pass(2 * minute)
        assertEquals(IslandLifecycle.STALE, source(id)!!.lifecycle)
    }

    @Test
    fun afterAnotherHalfHourItLeavesAndComesBackOnTheNextRealUpdate() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        val id = post(rides, upload(40))
        pass(31 * minute)
        assertNotNull(source(id))
        pass(31 * minute)
        assertNull("parked", source(id))
        assertTrue(engine.snapshot.hiddenIds.isEmpty())
        // Nothing was done to the notification: the app posting the same again changes nothing.
        post(rides, upload(40))
        pass(1_000L)
        assertNull(source(id))
        // The moment the app updates it, it is back and alive.
        post(rides, upload(55, "Almost done"))
        pass(1_000L)
        val back = source(id)!!
        assertEquals(IslandLifecycle.ACTIVE, back.lifecycle)
        assertEquals(IslandPriority.PROGRESS, back.priority)
        assertEquals("Almost done", back.content.subtitle)
    }

    @Test
    fun aParkedActivityStillEndsWithItsNotification() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        val id = post(rides, upload(40))
        pass(62 * minute)
        assertNull(source(id))
        remove(rides, upload(40))
        // A new notification under the same key starts from nothing.
        post(rides, upload(5))
        assertEquals(IslandLifecycle.ACTIVE, source(id)!!.lifecycle)
    }

    @Test
    fun aCountdownThatPassedZeroLosesItsClockAndThenGoesStale() {
        val id = post(clock, builder("Laundry", "Washing")
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(System.currentTimeMillis() + minute)
            .build())
        assertTrue(source(id)!!.content.accessory is IslandAccessory.Countdown)
        pass(minute + 1_000L)
        val passed = source(id)!!
        assertFalse("no frozen 0:00", passed.content.accessory is IslandAccessory.Countdown)
        assertNull(passed.content.details?.chronometer)
        assertEquals(IslandLifecycle.ACTIVE, passed.lifecycle)
        pass(NotificationAdmission.STALE_AFTER_COUNTDOWN_MS + 1_000L)
        assertEquals(IslandLifecycle.STALE, source(id)!!.lifecycle)
        assertEquals(IslandPriority.STALE, source(id)!!.priority)
    }

    @Test
    fun somethingGoingOffIsNeverStale() {
        val id = post(clock, alarm())
        pass(3 * 60 * minute)
        assertEquals(IslandLifecycle.ACTIVE, source(id)!!.lifecycle)
        assertEquals(IslandPriority.TIMER_FINISHED, source(id)!!.priority)
    }

    @Test
    fun theScreenComingOnLooksAtEveryAgeAgain() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        val id = post(rides, upload(40))
        // Deep sleep: the clock moves on and no handler delay fires.
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(31))
        assertEquals(IslandLifecycle.ACTIVE, source(id)!!.lifecycle)
        NotificationSource.onScreenOn()
        assertEquals(IslandLifecycle.STALE, source(id)!!.lifecycle)
    }

    // endregion

    @Test
    fun nothingAboutTheseNotificationsIsLoggedInWords() {
        post(clock, alarm("Take the pills"))
        post(rides, ride("Arriving at Hauptstrasse"))
        pass(5_000L)
        post(rides, ride("Arrived at Hauptstrasse"))
        pass(62 * minute)
        val report = IslandLog.lines().joinToString("\n")
        for (word in listOf("Wake up", "pills", "Hauptstrasse", "Arriv", "Marco", "Snooze", "Cancel")) {
            assertFalse("the log says $word", report.contains(word))
        }
    }
}
