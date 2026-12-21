package dev.luinbytes.dynamicisland.sources

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertPolicy
import dev.luinbytes.dynamicisland.sources.device.FocusEndReceiver
import dev.luinbytes.dynamicisland.sources.device.FocusKeeper
import dev.luinbytes.dynamicisland.sources.device.FocusSession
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Do Not Disturb for a while, from the Home tab to the Island and back, against Android's own
 * notification and alarm services. Android 13, where Island's request is the phone's one Do Not
 * Disturb. One story in one test: [DeviceSource] is started once per process, as on a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class FocusCountdownTest {
    private val engine = IslandStateEngine
    private lateinit var app: Application
    private lateinit var manager: NotificationManager
    private var wall = 1_800_000_000_000L
    private val minute = 60_000L

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        app = RuntimeEnvironment.getApplication()
        manager = app.getSystemService(NotificationManager::class.java)
        DeviceSource.wallClock = { wall }
    }

    @After
    fun tearDown() {
        engine.reset()
        DeviceSource.wallClock = System::currentTimeMillis
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun filter() = manager.currentInterruptionFilter

    private fun pill(): IslandContent? = engine.snapshot.sourcesById[DeviceSource.FOCUS_ID]?.content

    private fun alarm() = shadowOf(app.getSystemService(AlarmManager::class.java)).peekNextScheduledAlarm()

    /** The user, or another app, switches Do Not Disturb, and Android says so. */
    private fun elsewhere(interruptionFilter: Int) {
        manager.setInterruptionFilter(interruptionFilter)
        app.sendBroadcast(Intent(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED).setPackage(app.packageName))
        idle()
    }

    private fun focusPopUps() = engine.alerts.filter { it.id == DeviceAlertPolicy.ID_FOCUS }

    @Test
    fun itTurnsOnCountsDownAndTurnsOffAgainButNeverTouchesOneItDidNotTurnOn() {
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        DeviceSource.start(app)
        idle()

        // On for half an hour: Do Not Disturb is on, the pill counts down, the end is set.
        assertTrue(DeviceSource.startFocus(30L))
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, filter())
        val ring = pill()!!.accessory as IslandAccessory.Ring
        assertTrue(ring.label!!.startsWith("until "))
        assertTrue(pill()!!.subtitle!!.endsWith("30 min left"))
        assertEquals(wall + 30 * minute, alarm()!!.triggerAtMs)
        assertTrue("it may go off while the phone sleeps", alarm()!!.isAllowWhileIdle)
        assertTrue("the pill says it, so no pop up does", focusPopUps().isEmpty())

        // +30 min: the end moves, and so does what the card says.
        wall += 5 * minute
        assertTrue(DeviceSource.performAction(DeviceSource.FOCUS_ID, FocusSession.ACTION_EXTEND))
        assertEquals(wall + 55 * minute, alarm()!!.triggerAtMs)
        assertTrue(pill()!!.subtitle!!.endsWith("55 min left"))

        // End now: off, gone from the Island, nothing left to wake up for, and said by name.
        assertTrue(DeviceSource.performAction(DeviceSource.FOCUS_ID, FocusSession.ACTION_END))
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, filter())
        assertNull(pill())
        assertNull(alarm())
        assertEquals("Do Not Disturb", focusPopUps().last().content.title)
        assertEquals("Off", focusPopUps().last().content.subtitle)
        assertFalse("nothing to press any more", DeviceSource.performAction(DeviceSource.FOCUS_ID, FocusSession.ACTION_END))

        // Its time runs out while the phone sleeps: the screen coming on finds it over.
        assertTrue(DeviceSource.startFocus(30L))
        idle()
        assertNotNull(pill())
        wall += 31 * minute
        DeviceSource.onScreenOn()
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, filter())
        assertNull(pill())

        // Or the alarm at its end goes off first.
        assertTrue(DeviceSource.startFocus(30L))
        idle()
        wall += 30 * minute
        FocusEndReceiver().onReceive(app, Intent())
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, filter())
        assertNull(pill())

        // The user turns it off from Quick Settings: the countdown goes with it.
        assertTrue(DeviceSource.startFocus(60L))
        idle()
        elsewhere(NotificationManager.INTERRUPTION_FILTER_ALL)
        assertNull(pill())
        assertNull(alarm())

        // Their own Do Not Disturb is theirs: Island neither counts it down nor ends it.
        elsewhere(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        assertFalse(DeviceSource.startFocus(30L))
        assertNull(pill())
        wall += 120 * minute
        DeviceSource.onScreenOn()
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, filter())

        // And without Do Not Disturb access Island does not try.
        elsewhere(NotificationManager.INTERRUPTION_FILTER_ALL)
        shadowOf(manager).setNotificationPolicyAccessGranted(false)
        assertFalse(DeviceSource.startFocus(30L))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, filter())

        // Its time is up but Android refuses to turn it off: the session stays, with a wake up a
        // minute later, and the next try turns it off.
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        assertTrue(DeviceSource.startFocus(30L))
        idle()
        shadowOf(manager).setNotificationPolicyAccessGranted(false)
        wall += 31 * minute
        DeviceSource.onScreenOn()
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, filter())
        assertNotNull(FocusKeeper(app).load())
        assertEquals(wall + minute, alarm()!!.triggerAtMs)
        // Once a minute, not over and over: access comes back, and nothing tries before then.
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(59))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, filter())
        assertNull("its time is up, so nothing is left to count down", pill())
        wall += minute
        FocusEndReceiver().onReceive(app, Intent())
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, filter())
        assertNull(FocusKeeper(app).load())
        assertNull(pill())

        // End now, and Android refuses: it says so, and the countdown and its end stay as they were.
        assertTrue(DeviceSource.startFocus(30L))
        idle()
        shadowOf(manager).setNotificationPolicyAccessGranted(false)
        assertFalse(DeviceSource.performAction(DeviceSource.FOCUS_ID, FocusSession.ACTION_END))
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, filter())
        assertTrue(pill()!!.subtitle!!.endsWith("30 min left"))
        assertEquals(wall + 30 * minute, alarm()!!.triggerAtMs)
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        assertTrue(DeviceSource.performAction(DeviceSource.FOCUS_ID, FocusSession.ACTION_END))
        idle()
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, filter())
        assertNull(pill())
    }

    @Test
    fun aSessionOutlivesTheApp() {
        val session = FocusSession(wall, wall + 30 * minute, seenOn = true)
        FocusKeeper(app).keep(session)
        assertEquals(session, FocusKeeper(app).load())
        FocusKeeper(app).keep(null)
        assertNull(FocusKeeper(app).load())
    }
}
