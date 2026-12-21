package dev.luinbytes.dynamicisland

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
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

/** Island's own timers are gone, and an update leaves nothing of them on the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RemovedTimersTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)

    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    @Test
    fun aFreshInstallHasNothingToClear() {
        assertEquals(0, RemovedTimers.cleanUp(context))
    }

    @Test
    fun storedTimersTheirChannelsAndTheirSettingsAreCleared() {
        prefs("app_owned_timers_v1").edit().putString("state", "{}").commit()
        prefs("timer_alarm_scheduler_v1").edit().putString("record", "{}").commit()
        prefs("island_settings_v1").edit().putBoolean("timer_alerts_enabled", true).putBoolean("overlay_enabled", true).commit()
        prefs("island_settings_v2").edit().putBoolean("timer_sound", false).putBoolean("enabled", true).commit()
        manager.createNotificationChannel(NotificationChannel("app_owned_timers", "Timers", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel("timer_finished_v1", "Timer finished", NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel("island_keep_alive", "Keep Island running", NotificationManager.IMPORTANCE_MIN))

        assertEquals(6, RemovedTimers.cleanUp(context))

        assertTrue(prefs("app_owned_timers_v1").all.isEmpty())
        assertTrue(prefs("timer_alarm_scheduler_v1").all.isEmpty())
        assertFalse(prefs("island_settings_v1").contains("timer_alerts_enabled"))
        assertFalse(prefs("island_settings_v2").contains("timer_sound"))
        assertNull(manager.getNotificationChannel("app_owned_timers"))
        assertNull(manager.getNotificationChannel("timer_finished_v1"))

        // Everything that was not a timer's stays.
        assertTrue(prefs("island_settings_v1").getBoolean("overlay_enabled", false))
        assertTrue(prefs("island_settings_v2").getBoolean("enabled", false))
        assertNotNull(manager.getNotificationChannel("island_keep_alive"))

        assertEquals("a second run finds nothing", 0, RemovedTimers.cleanUp(context))
    }

    /**
     * The merged manifest of the real app: no alarm or boot permission, and one receiver only,
     * for the end of a Do Not Disturb Island turned on (see docs/product/01-product-decisions.md).
     */
    @Test
    @Config(sdk = [35])
    fun theAppAsksForNoAlarmOrBootPermissionAndHasOnlyTheDoNotDisturbReceiver() {
        val info: PackageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES,
        )
        val asked = info.requestedPermissions.orEmpty().toSet()
        for (gone in listOf(
            "android.permission.SCHEDULE_EXACT_ALARM",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
        )) {
            assertFalse("$gone is still asked for", gone in asked)
        }
        // Still needed: the keep running notification, haptics and the keep running service.
        for (kept in listOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.VIBRATE",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.SYSTEM_ALERT_WINDOW",
        )) {
            assertTrue("$kept is needed", kept in asked)
        }
        val ownReceivers = info.receivers.orEmpty().filter { it.name.startsWith("dev.luinbytes.dynamicisland") }
        // Was "no receiver at all". Do Not Disturb for a while brought back this one: without it
        // a Do Not Disturb would outlast its end while Android keeps Island stopped.
        assertEquals(listOf("dev.luinbytes.dynamicisland.sources.device.FocusEndReceiver"), ownReceivers.map { it.name })
        assertFalse("only its own alarm may send it", ownReceivers.single().exported)
    }
}
