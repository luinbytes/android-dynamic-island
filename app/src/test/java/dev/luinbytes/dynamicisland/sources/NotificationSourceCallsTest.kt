package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Intent
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission
import dev.luinbytes.dynamicisland.sources.notification.NotificationCards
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
 * A call with the phone app's own buttons and the phone's screen recorder, driven through the
 * real adapter and the real engine, down to which intent a press sends.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationSourceCallsTest {
    class Listener : NotificationListenerService()

    private val engine = IslandStateEngine
    private val phone = "com.example.phone"
    private val systemUi = NotificationAdmission.SYSTEM_UI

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

    private fun intent(action: String): PendingIntent = PendingIntent.getBroadcast(
        RuntimeEnvironment.getApplication(),
        action.hashCode(),
        Intent(action).setPackage(phone),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun builder(channel: String = "calls"): Notification.Builder =
        Notification.Builder(RuntimeEnvironment.getApplication(), channel).setSmallIcon(android.R.drawable.ic_dialog_info)

    private fun post(pkg: String, notification: Notification): String {
        val posted = StatusBarNotification(pkg, pkg, 1, null, 10_001, 0, 0, notification, Process.myUserHandle(), 1_000L)
        NotificationSource.onNotificationPosted(posted, null)
        pass(1_000L)
        return "notif:" + posted.key
    }

    private fun source(id: String): IslandSource? = engine.snapshot.sourcesById[id]

    /** The actions of every broadcast sent so far, oldest first. */
    private fun sent(): List<String?> = shadowOf(RuntimeEnvironment.getApplication()).broadcastIntents.map { it.action }

    private fun ongoingCall(vararg labels: String): Notification = builder()
        .setContentTitle("Sam Rivera")
        .setCategory(Notification.CATEGORY_CALL)
        .setOngoing(true)
        .setStyle(Notification.CallStyle.forOngoingCall(Person.Builder().setName("Sam Rivera").build(), intent("hang-up")))
        .apply { labels.forEach { addAction(Notification.Action.Builder(null, it, intent("press-$it")).build()) } }
        .build()

    // region Calls

    @Test
    fun anAnsweredCallShowsThePhoneAppsButtonsAndEachDoesWhatItsNotificationButtonDoes() {
        val id = post(phone, ongoingCall("Speaker", "Mute"))
        val content = source(id)!!.content
        assertEquals(IslandTemplate.CALL, content.template)
        assertEquals(listOf("Speaker", "Mute", "Hang up"), content.actions.map { it.label })
        assertEquals(IslandActionRole.DESTRUCTIVE, content.actions.last().role)

        assertTrue(NotificationSource.performAction(id, content.actions[1].id))
        assertEquals(listOf<String?>("press-Mute"), sent())
        assertTrue(NotificationSource.performAction(id, content.actions[0].id))
        assertTrue(NotificationSource.performAction(id, NotificationCards.ACTION_HANG_UP))
        assertEquals(listOf<String?>("press-Mute", "press-Speaker", "hang-up"), sent())
    }

    @Test
    fun hangUpIsOnTheCardOnceAlthoughCallStyleListsItAmongTheActionsToo() {
        val id = post(phone, ongoingCall("Speaker"))
        val actions = source(id)!!.content.actions
        assertEquals(1, actions.count { it.role == IslandActionRole.DESTRUCTIVE })
        assertEquals(NotificationCards.ACTION_HANG_UP, actions.last().id)
        assertEquals(2, actions.size)
    }

    @Test
    fun theStateOnlyChangesWhenThePhoneAppSaysSo() {
        val id = post(phone, ongoingCall("Speaker", "Mute"))
        val mute = source(id)!!.content.actions[1]
        assertEquals(IslandActionRole.NORMAL, mute.role)
        NotificationSource.performAction(id, mute.id)
        pass(3_000L)
        // Pressing proves nothing: the button is still tonal.
        assertEquals(IslandActionRole.NORMAL, source(id)!!.content.actions[1].role)

        post(phone, ongoingCall("Speaker", "Unmute"))
        val unmute = source(id)!!.content.actions[1]
        assertEquals("Unmute", unmute.label)
        assertEquals(IslandActionRole.PRIMARY, unmute.role)
        assertEquals(IslandGlyph.MIC_OFF, unmute.glyph)
        assertTrue(NotificationSource.performAction(id, unmute.id))
        assertEquals("press-Unmute", sent().last())
    }

    @Test
    fun aButtonThatIsNotOnTheCardCannotBePressed() {
        // "Lautsprecher" has no picture and is no word the Island knows, so it is not drawn.
        val id = post(phone, ongoingCall("Lautsprecher", "Mute"))
        val shown = source(id)!!.content.actions
        assertEquals(listOf("Mute", "Hang up"), shown.map { it.label })
        for (index in 0..3) {
            val actionId = "action:$index"
            if (shown.none { it.id == actionId }) assertFalse(actionId, NotificationSource.performAction(id, actionId))
        }
        assertTrue(sent().isEmpty())
    }

    @Test
    fun aMuteToggleDoesNotBringBackACallThatWasSwipedAway() {
        val id = post(phone, ongoingCall("Speaker", "Mute"))
        engine.setHidden(id, true)
        assertFalse(id in engine.snapshot.visibleIds)
        post(phone, ongoingCall("Speaker", "Unmute"))
        assertFalse(id in engine.snapshot.visibleIds)
    }

    @Test
    fun theDebugReportSaysHowManyButtonsThePhoneAppOffersAndNeverTheirWords() {
        IslandLog.clear()
        post(phone, ongoingCall("Speaker", "Mute"))
        val report = IslandLog.lines().joinToString("\n")
        assertTrue(report, "call buttons $phone" in report)
        // CallStyle lists its own hang up among the actions too, with a picture: three offered, three drawn, one of them once.
        assertTrue(report, "offered=3 usable=3 icons=100 callStyle=true ringing=false drawn=3" in report)
        for (word in listOf("Speaker", "Mute", "Sam", "Rivera")) assertFalse("$word is in the report", word in report)
    }

    // endregion

    // region The phone's screen recorder

    private fun recording(stop: Boolean = true): Notification = builder(NotificationAdmission.RECORDER_CHANNEL)
        .setContentTitle("Recording screen")
        .setContentText("Tap to stop")
        .setOngoing(true)
        .setUsesChronometer(true)
        .setWhen(System.currentTimeMillis() - 5_000L)
        .setContentIntent(intent("tap"))
        .apply { if (stop) addAction(Notification.Action.Builder(null, "Stop", intent("stop-recording")).build()) }
        .build()

    @Test
    fun theRecorderShowsAsARecordingWithItsOwnStopButton() {
        NotificationSource.rankingForTest = RankingFacts(importance = 2)
        val id = post(systemUi, recording())
        val source = source(id)!!
        assertEquals(IslandSourceKind.SYSTEM, source.kind)
        assertEquals(IslandPriority.LIVE_UPDATE, source.priority)
        assertEquals(IslandIcon.Glyph(IslandGlyph.RECORD), source.content.icon)
        assertEquals(NotificationCards.RECORDING_TITLE, source.content.title)
        assertNull(source.content.subtitle)
        assertEquals(listOf("Stop"), source.content.actions.map { it.label })

        assertTrue(NotificationSource.performAction(id, source.content.actions.single().id))
        assertEquals(listOf<String?>("stop-recording"), sent())
    }

    @Test
    fun tappingTheRecorderCardSendsNothing() {
        val id = post(systemUi, recording())
        assertFalse(source(id)!!.content.canOpen)
    }

    @Test
    fun aRecorderWithoutAStopActionHasNoButton() {
        val id = post(systemUi, recording(stop = false))
        assertTrue(source(id)!!.content.actions.isEmpty())
        assertFalse(NotificationSource.performAction(id, "action:0"))
        assertTrue(sent().isEmpty())
    }

    @Test
    fun theRecordingEndsWithItsNotification() {
        val notification = recording()
        val id = post(systemUi, notification)
        assertNotNull(source(id))
        NotificationSource.onNotificationRemoved(
            StatusBarNotification(systemUi, systemUi, 1, null, 10_001, 0, 0, notification, Process.myUserHandle(), 1_000L),
            null,
            0,
        )
        pass(1_000L)
        assertFalse(id in engine.snapshot.visibleIds)
    }

    @Test
    fun withTheSwitchOffTheRecorderIsANotificationLikeAnyOther() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, recordingActivity = false))
        val id = post(systemUi, recording())
        val source = source(id)!!
        assertEquals(IslandSourceKind.LIVE_UPDATE, source.kind)
        assertEquals("Recording screen", source.content.title)
    }

    @Test
    fun theSameNotificationFromAnotherAppIsNotTheRecorder() {
        val id = post("com.example.recorder", recording())
        assertEquals(IslandSourceKind.LIVE_UPDATE, source(id)!!.kind)
    }

    @Test
    fun theDebugReportNamesTheSystemsChannelSoAMissCanBeSeen() {
        IslandLog.clear()
        post(systemUi, recording())
        val report = IslandLog.lines().joinToString("\n")
        assertTrue(report, "recorder=true channel=screen_record chronometer=true actions=1" in report)
        assertTrue(report, "recorder buttons $systemUi" in report)
        for (word in listOf("Recording screen", "Tap to stop", "Stop")) assertFalse("$word is in the report", word in report)

        // Another app's channel is its own business and is never written down.
        IslandLog.clear()
        post("com.example.recorder", recording())
        assertFalse(IslandLog.lines().joinToString("\n"), "screen_record" in IslandLog.lines().joinToString("\n"))
    }

    // endregion
}
