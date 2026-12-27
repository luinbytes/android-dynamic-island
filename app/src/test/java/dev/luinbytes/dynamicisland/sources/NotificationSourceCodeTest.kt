package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.Intent
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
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
 * The Copy button of a pop up with a one time code, driven through the real adapter and the
 * real engine: what lands on the clipboard, what the pop up does after, and what waits for the
 * phone to be unlocked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationSourceCodeTest {
    class Listener : NotificationListenerService()

    private val engine = IslandStateEngine
    private val sms = "com.example.sms"
    private val app get() = RuntimeEnvironment.getApplication()
    private val clipboard get() = app.getSystemService(ClipboardManager::class.java)
    private val copy = NotificationCards.ACTION_COPY_CODE

    /** What was asked to wait for an unlock: its name in the debug report and what runs after. */
    private val unlocks = ArrayList<Pair<String, () -> Unit>>()

    /** What the system would answer when asked for a posted notification by its key. */
    private val stillPosted = HashMap<String, StatusBarNotification>()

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
        NotificationSource.postedForTest = { key -> stillPosted[key] }
        android.provider.Settings.Secure.putInt(app.contentResolver, "lock_screen_allow_private_notifications", 1)
        lock(false)
        clipboard.clearPrimaryClip()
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

    private fun pass(millis: Long) = ShadowLooper.idleMainLooper(millis, TimeUnit.MILLISECONDS)

    private fun message(text: String = "G-482913 is your Google verification code.", buttons: List<String> = emptyList()): Notification =
        Notification.Builder(app, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("22000")
            .setContentText(text)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .apply {
                buttons.forEach { label ->
                    val intent = PendingIntent.getBroadcast(app, label.hashCode(), Intent(label).setPackage(sms), PendingIntent.FLAG_IMMUTABLE)
                    addAction(Notification.Action.Builder(null, label, intent).build())
                }
            }
            .build()

    private var postTime = 1_000L

    /** Posts [notification] as new and returns the source ID its pop up acts on. */
    private fun post(notification: Notification, id: Int = 1): String {
        postTime += 10_000L
        val posted = StatusBarNotification(sms, sms, id, null, 10_001, 0, 0, notification, Process.myUserHandle(), postTime)
        stillPosted[posted.key] = posted
        NotificationSource.onNotificationPosted(posted, null)
        pass(300L)
        return "notif:" + posted.key
    }

    private fun clipText(): String? = clipboard.primaryClip?.getItemAt(0)?.text?.toString()

    private fun log(): String = IslandLog.lines().joinToString("\n")

    private fun assertNoCodeInTheLog() {
        val log = log()
        assertFalse(log, log.contains("482913") || log.contains("482 913"))
    }

    @Test
    fun aCodePopUpOffersCopyAtAGlanceAndStaysLongerThanAMessage() {
        post(message("Running ten minutes late"), id = 2)
        val messageStay = engine.snapshot.alert!!.durationMillis
        engine.dismissAlerts { true }

        post(message())
        val alert = engine.snapshot.alert!!
        assertFalse(engine.snapshot.alertOpened)
        assertEquals(copy, engine.snapshot.alertContent!!.actions.first().id)
        assertEquals(IslandAccessory.Label("482 913", keep = true), alert.content.accessory)
        assertTrue("${alert.durationMillis} against $messageStay", alert.durationMillis >= 5 * messageStay)
        assertTrue(log().contains("code pop up"))
        assertNoCodeInTheLog()
    }

    @Test
    fun copyPutsTheCodeOnTheClipboardMarkedPrivateThenSaysCopiedAndLeaves() {
        val id = post(message())
        assertTrue(NotificationSource.performAction(id, copy))

        assertEquals("482913", clipText())
        assertTrue(clipboard.primaryClip!!.description.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        val button = engine.snapshot.alertContent!!.actions.first()
        assertEquals("Copied", button.label)
        assertEquals(IslandGlyph.CHECK, button.glyph)

        pass(1_500L)
        assertNull("the pop up has done its job", engine.snapshot.alert)
        assertTrue(log().contains("code copied"))
        assertNoCodeInTheLog()
    }

    @Test
    fun aNewCodeFurtherIntoTheTextThanTheCardShowsReplacesTheOldOne() {
        val opening = "Hello there, ".repeat(20)
        post(message(opening + "Your code is 482913"))
        val id = post(message(opening + "Your code is 739104"))
        assertEquals(IslandAccessory.Label("739 104", keep = true), engine.snapshot.alert!!.content.accessory)
        assertTrue(NotificationSource.performAction(id, copy))
        assertEquals("739104", clipText())
    }

    @Test
    fun switchingCopyCodesOffTakesTheCodeOffAPopUpAlreadyUp() {
        val id = post(message())
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, copyCodes = false))
        dev.luinbytes.dynamicisland.IslandRuntime.dropCodesFromAlerts()

        val shown = engine.snapshot.alert!!.content
        assertEquals(IslandAccessory.None, shown.accessory)
        assertTrue(shown.actions.none { it.id == copy })
        assertFalse(NotificationSource.performAction(id, copy))
        assertNull(clipText())
    }

    @Test
    fun aCopyWaitingForTheUnlockIsDroppedOnceCopyCodesIsOff() {
        val id = post(message())
        lock(true)
        NotificationSource.performAction(id, copy)
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, copyCodes = false))
        lock(false)
        unlocks.single().second()
        assertNull(clipText())
    }

    @Test
    fun pulledOpenCopyComesFirstAndCopiesTheSame() {
        val id = post(message(buttons = listOf("Mark as read")))
        assertTrue(engine.openAlert(engine.snapshot.alert!!.id))
        assertEquals(listOf("Copy", "Mark as read"), engine.snapshot.alertContent!!.actions.map { it.label })

        assertTrue(NotificationSource.performAction(id, copy))
        assertEquals("482913", clipText())
        assertTrue("no button of the app was pressed", shadowOf(app).broadcastIntents.isEmpty())
        pass(1_500L)
        assertNull(engine.snapshot.alert)
    }

    @Test
    fun onALockedPhoneCopyWaitsForTheUnlockAndCopiesAfterIt() {
        val id = post(message())
        lock(true)

        assertFalse(NotificationSource.performAction(id, copy))
        assertNull("nothing is copied while locked", clipboard.primaryClip)
        val (what, then) = unlocks.single()
        assertTrue(what, what.startsWith("copy code"))
        assertNotNull("the pop up waits", engine.snapshot.alert)

        lock(false)
        then()
        assertEquals("482913", clipText())
        pass(1_500L)
        assertNull(engine.snapshot.alert)
        assertNoCodeInTheLog()
    }

    @Test
    fun theCodeIsStillCopiedAfterTheUnlockWhenThePopUpLeftMeanwhile() {
        val id = post(message())
        lock(true)
        assertFalse(NotificationSource.performAction(id, copy))
        engine.dismissAlerts { true }

        lock(false)
        unlocks.single().second()
        assertEquals("482913", clipText())
    }

    @Test
    fun nothingIsCopiedAfterTheUnlockForANotificationThatIsGone() {
        val id = post(message())
        lock(true)
        assertFalse(NotificationSource.performAction(id, copy))
        val key = id.removePrefix("notif:")
        NotificationSource.onNotificationRemoved(stillPosted.remove(key)!!, NotificationListenerService.REASON_CANCEL)

        lock(false)
        unlocks.single().second()
        assertNull(clipboard.primaryClip)
    }

    @Test
    fun withTheSwitchOffACodeMessageIsAnOrdinaryPopUp() {
        IslandSettingsStore.setForTest(IslandSettings(haptics = false, copyCodes = false))
        post(message("Running ten minutes late"), id = 2)
        val messageStay = engine.snapshot.alert!!.durationMillis
        engine.dismissAlerts { true }

        val id = post(message())
        val alert = engine.snapshot.alert!!
        assertTrue(alert.content.actions.isEmpty())
        assertEquals(IslandAccessory.None, alert.content.accessory)
        assertEquals(messageStay, alert.durationMillis)
        assertFalse(NotificationSource.performAction(id, copy))
        assertNull(clipboard.primaryClip)
    }

    @Test
    fun copyIsRefusedOnAPopUpWithoutACode() {
        val id = post(message("Running ten minutes late"))
        assertFalse(NotificationSource.performAction(id, copy))
        assertNull(clipboard.primaryClip)
        assertNotNull(engine.snapshot.alert)
    }
}
