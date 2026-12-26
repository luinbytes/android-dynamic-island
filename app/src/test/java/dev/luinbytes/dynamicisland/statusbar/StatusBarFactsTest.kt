package dev.luinbytes.dynamicisland.statusbar

import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import dev.luinbytes.dynamicisland.ui.app.StatusBarNeed
import dev.luinbytes.dynamicisland.ui.app.statusBarNeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun aChargingBatteryIsNotLow() {
        assertTrue(BarBattery(20).low)
        assertFalse(BarBattery(21).low)
        assertFalse(BarBattery(5, charging = true).low)
    }

    @Test
    fun eachAppOnceInTheOrderOfTheShade() {
        val shown = BarNotifications.apps(
            listOf(
                BarNotification("a1", "chat", importance = 4),
                BarNotification("b1", "mail", importance = 2),
                BarNotification("a2", "chat", importance = 4),
                BarNotification("c1", "weather", importance = 1),
                BarNotification("d1", "news", importance = 3, suppressed = true),
                BarNotification("e1", "music", importance = 2, media = true),
            ),
        )
        assertEquals(listOf("chat", "mail"), shown)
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
