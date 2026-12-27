package dev.luinbytes.dynamicisland.statusbar

import android.app.Notification
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import dev.luinbytes.dynamicisland.core.BatteryStyle
import dev.luinbytes.dynamicisland.sources.notification.LockScreenFacts
import dev.luinbytes.dynamicisland.ui.app.StatusBarNeed
import dev.luinbytes.dynamicisland.ui.app.statusBarNeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusBarFactsTest {
    private val mobile = BarFacts(signal = 3, network = "5G+", battery = BarBattery(30))

    @Test
    fun wifiTakesThePlaceOfTheNetworksName() {
        assertEquals(setOf(BarItem.SIGNAL, BarItem.NETWORK, BarItem.BATTERY), mobile.items)
        assertEquals(setOf(BarItem.WIFI, BarItem.SIGNAL, BarItem.BATTERY), mobile.copy(wifi = 4).items)
    }

    @Test
    fun airplaneModeTakesThePlaceOfTheSignal() =
        assertEquals(setOf(BarItem.AIRPLANE, BarItem.BATTERY), mobile.copy(airplane = true).items)

    @Test
    fun withNoServiceTheSignalStandsAloneAndAirplaneModeStillWins() {
        val lost = mobile.copy(noService = true, roaming = true)
        assertEquals(setOf(BarItem.SIGNAL, BarItem.BATTERY), lost.items)
        assertEquals(setOf(BarItem.SIGNAL, BarItem.BATTERY), BarFacts(noService = true, battery = BarBattery(30)).items)
        assertEquals(setOf(BarItem.AIRPLANE, BarItem.BATTERY), lost.copy(airplane = true).items)
    }

    @Test
    fun roamingShowsBesideTheSignalOnWifiToo() {
        assertEquals(setOf(BarItem.SIGNAL, BarItem.ROAMING, BarItem.NETWORK, BarItem.BATTERY), mobile.copy(roaming = true).items)
        assertEquals(setOf(BarItem.WIFI, BarItem.SIGNAL, BarItem.ROAMING, BarItem.BATTERY), mobile.copy(roaming = true, wifi = 2).items)
    }

    @Test
    fun hotspotAndDataSaverShowWhileTheyAreOn() {
        assertFalse(BarItem.HOTSPOT in mobile.items || BarItem.DATA_SAVER in mobile.items)
        assertTrue(mobile.copy(hotspot = true, dataSaver = true).items.containsAll(listOf(BarItem.HOTSPOT, BarItem.DATA_SAVER)))
    }

    @Test
    fun theConnectionOutlastsEveryOtherIconButTheBattery() {
        val all = mobile.copy(roaming = true, hotspot = true, dataSaver = true, vpn = true, alarmAt = 0L, bluetooth = true, doNotDisturb = true, ringer = BarRinger.SILENT)
        val offers = StatusBarPlan.request(all.copy(apps = listOf("a")), activity = false, fontScale = 1f).ends
        assertEquals(listOf(BarItem.NETWORK, BarItem.ROAMING, BarItem.SIGNAL, BarItem.BATTERY), offers.first { it.items.size == 4 }.items)
        assertEquals(BarItem.HOTSPOT, offers.first { it.items.size == 5 }.items.first())
    }

    @Test
    fun theUserTakesIconsOffButNeverTheOnesTheBarCannotDoWithout() {
        val full = mobile.copy(alarmAt = 0L, vpn = true)
        val hidden = BarItem.named(setOf("ALARM", "NETWORK", "BATTERY", "GONE_IN_THIS_VERSION"))
        assertEquals(setOf(BarItem.ALARM, BarItem.NETWORK), hidden)
        assertEquals(setOf(BarItem.VPN, BarItem.SIGNAL, BarItem.BATTERY), full.shown(apps = true, BatteryStyle.CLASSIC, batteryNumber = true, hidden).items)
        assertEquals(full, full.shown(apps = true, BatteryStyle.CLASSIC, batteryNumber = true, emptySet()))
    }

    @Test
    fun withoutNotificationIconsThePillStillHoldsTheRestOfTheBar() {
        val busy = mobile.copy(apps = listOf("a", "b")).shown(apps = false, BatteryStyle.LINE, batteryNumber = false, emptySet())
        val request = StatusBarPlan.request(busy, activity = false, fontScale = 1f)
        assertTrue(request.resting.all { it is RestingClock })
        assertNull(request.starts.single().apps)
        assertTrue(request.ends.first().items.containsAll(listOf(BarItem.NETWORK, BarItem.SIGNAL, BarItem.BATTERY)))
        assertEquals(BarBattery(30, numbered = false, style = BatteryStyle.LINE), busy.battery)
    }

    @Test
    fun aChargingBatteryIsNotLow() {
        assertTrue(BarBattery(20).low)
        assertFalse(BarBattery(21).low)
        assertFalse(BarBattery(5, charging = true).low)
    }

    @Test
    fun whatCountsInTheOrderOfTheShade() {
        val shown = BarNotifications.shown(
            listOf(
                BarNotification("a1", "chat", importance = 4),
                BarNotification("b1", "mail", importance = 2),
                BarNotification("a2", "chat", importance = 4),
                BarNotification("c1", "weather", importance = 1),
                BarNotification("d1", "news", importance = 3, suppressed = true),
                BarNotification("e1", "music", importance = 2, media = true),
            ),
        )
        assertEquals(listOf("a1", "b1", "a2"), shown.map { it.key })
    }

    @Test
    fun aLockedPhoneLeavesOutWhatAnotherUserOfThePhonePosted() {
        val posted = listOf(BarNotification("mine", "com.chat", importance = 3), BarNotification("work", "com.mail", importance = 3, otherUser = true))
        assertEquals(listOf("mine"), BarNotifications.shown(posted, LockScreenFacts(locked = true)).map { it.key })
        assertEquals(listOf("mine", "work"), BarNotifications.shown(posted, LockScreenFacts()).map { it.key })
    }

    @Test
    fun aLockedPhoneCountsOnlyWhatItsLockScreenLists() {
        val posted = listOf(
            BarNotification("private", "chat", importance = 4),
            BarNotification("secret", "bank", importance = 4, visibility = Notification.VISIBILITY_SECRET),
            BarNotification("theUsers", "health", importance = 4, visibility = Notification.VISIBILITY_PUBLIC, lockscreenVisibilityOverride = Notification.VISIBILITY_SECRET),
            BarNotification("silent", "weather", importance = 2, visibility = Notification.VISIBILITY_PUBLIC),
            BarNotification("child", "pay", importance = 3, visibility = Notification.VISIBILITY_SECRET, group = "pay"),
            BarNotification("summary", "pay", importance = 3, group = "pay", summary = true),
        )
        fun shown(lockScreen: LockScreenFacts) = BarNotifications.shown(posted, lockScreen).map { it.key }
        val locked = LockScreenFacts(locked = true)
        assertEquals(listOf("private", "silent"), shown(locked))
        assertEquals(listOf("private"), shown(locked.copy(showSilent = false)))
        assertEquals(emptyList<String>(), shown(locked.copy(showNotifications = false)))
        assertEquals("the choices count for nothing once unlocked", posted.map { it.key }, shown(LockScreenFacts(showNotifications = false, showSilent = false)))
    }

    @Test
    fun anAppTheIslandAlreadyShowsIsLeftOut() {
        val facts = BarFacts(apps = listOf("chat", "music", "mail"))
        assertEquals(listOf("chat", "mail"), facts.without(setOf("music", "maps")).apps)
        assertEquals(facts, facts.without(setOf("maps")))
    }

    @Test
    fun networkNames() {
        val none = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE
        assertEquals("5G+", networkName(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED))
        assertEquals("5G", networkName(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA))
        assertEquals("4G", networkName(TelephonyManager.NETWORK_TYPE_LTE, none))
        assertEquals("", networkName(TelephonyManager.NETWORK_TYPE_UNKNOWN, none))
    }

    @Test
    fun theSettingAsksForOneThingAtATime() {
        assertEquals(StatusBarNeed.SHIZUKU_RUNNING, statusBarNeed(ShizukuState.NOT_RUNNING))
        assertEquals(StatusBarNeed.SHIZUKU_ALLOWED, statusBarNeed(ShizukuState.NOT_ALLOWED))
        assertEquals(StatusBarNeed.NOTHING, statusBarNeed(ShizukuState.READY))
    }
}
