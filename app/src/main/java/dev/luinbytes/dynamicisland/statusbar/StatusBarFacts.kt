package dev.luinbytes.dynamicisland.statusbar

import android.app.Notification
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import dev.luinbytes.dynamicisland.core.BatteryStyle
import dev.luinbytes.dynamicisland.sources.notification.LockScreenFacts
import dev.luinbytes.dynamicisland.sources.notification.NotificationFacts

/** The battery as the status bar shows it. */
data class BarBattery(
    val percent: Int,
    val charging: Boolean = false,
    val saver: Boolean = false,
    /** The percentage is written in or beside it. A [style] that is only a number has it either way. */
    val numbered: Boolean = true,
    /** The user's choice on the pill, see [BarFacts.shown]. The status card always draws the classic one. */
    val style: BatteryStyle = BatteryStyle.CLASSIC,
) {
    val low: Boolean get() = percent <= 20 && !charging
}

enum class BarRinger { NORMAL, VIBRATE, SILENT }

/** Everything the phone's status bar shows at one moment. Strengths go from 0 to 4; null means there is no such connection. */
data class BarFacts(
    val time: String = "",
    val battery: BarBattery? = null,
    val wifi: Int? = null,
    /** False while the Wi-Fi it is joined to does not reach the internet. */
    val wifiOnline: Boolean = true,
    /** The Wi-Fi switch, whether or not it has found a network. Null until Android has said. */
    val wifiOn: Boolean? = null,
    val signal: Int? = null,
    /** A phone whose SIM is missing or finds no network. */
    val noService: Boolean = false,
    val roaming: Boolean = false,
    /** "5G", "4G+" and the like, or empty when unknown. */
    val network: String = "",
    /** Who runs the mobile network, as the phone names them, or empty when unknown. */
    val carrier: String = "",
    val airplane: Boolean = false,
    /** True while something is connected. */
    val bluetooth: Boolean = false,
    /** The Bluetooth switch. Null when it cannot be read. */
    val bluetoothOn: Boolean? = null,
    val ringer: BarRinger = BarRinger.NORMAL,
    val doNotDisturb: Boolean = false,
    /** When the next alarm rings, or null when none is set. */
    val alarmAt: Long? = null,
    val vpn: Boolean = false,
    val hotspot: Boolean = false,
    val dataSaver: Boolean = false,
    /** The package of each app with a notification, the most important first. */
    val apps: List<String> = emptyList(),
    /** False keeps the [apps] off the pill. They still count for how much of the bar it holds. */
    val showApps: Boolean = true,
    /** What the user took off the bar. */
    val hidden: Set<BarItem> = emptySet(),
) {
    /** This as the user's settings want it shown. */
    fun shown(apps: Boolean, batteryStyle: BatteryStyle, batteryNumber: Boolean, hidden: Set<BarItem>): BarFacts =
        copy(showApps = apps, hidden = hidden, battery = battery?.copy(numbered = batteryNumber, style = batteryStyle))

    /** This, less the apps in [packages], which the Island already shows. */
    fun without(packages: Set<String>): BarFacts = if (apps.none(packages::contains)) this else copy(apps = apps - packages)

    /**
     * The phone's state. The network's name goes while Wi-Fi carries the data, as on the phone's own bar,
     * and with no service the signal stands alone, crossed out.
     */
    val items: Set<BarItem>
        get() = buildSet {
            if (alarmAt != null) add(BarItem.ALARM)
            if (doNotDisturb) add(BarItem.DO_NOT_DISTURB)
            if (bluetooth) add(BarItem.BLUETOOTH)
            if (ringer != BarRinger.NORMAL) add(BarItem.RINGER)
            if (dataSaver) add(BarItem.DATA_SAVER)
            if (vpn) add(BarItem.VPN)
            if (hotspot) add(BarItem.HOTSPOT)
            if (wifi != null) add(BarItem.WIFI)
            if (airplane) {
                add(BarItem.AIRPLANE)
            } else if (noService) {
                add(BarItem.SIGNAL)
            } else if (signal != null) {
                add(BarItem.SIGNAL)
                if (roaming) add(BarItem.ROAMING)
                if (wifi == null && network.isNotEmpty()) add(BarItem.NETWORK)
            }
            if (battery != null) add(BarItem.BATTERY)
            removeAll(hidden)
        }

    /** Those of the [items] that tell of the connection in use: Wi-Fi before airplane mode, and that before the mobile network. */
    val connection: Set<BarItem>
        get() = items intersect when {
            wifi != null -> setOf(BarItem.WIFI)
            airplane -> setOf(BarItem.AIRPLANE)
            else -> setOf(BarItem.NETWORK, BarItem.ROAMING, BarItem.SIGNAL)
        }

    /** The rest of the [items], less the battery. On Wi-Fi the signal of the mobile network is one. */
    val extras: Set<BarItem> get() = items - connection - BarItem.BATTERY
}

/** What decides whether a notification puts its app on the pill. Holds nothing the notification says. */
internal data class BarNotification(
    val key: String,
    /** The package that posted it. */
    val app: String,
    val importance: Int,
    /** The user or Do Not Disturb keeps it off the status bar. */
    val suppressed: Boolean = false,
    /** A media player's. The phone keeps those in Quick Settings only. */
    val media: Boolean = false,
    /** What its app lets a lock screen show, and what the user does, as in [NotificationFacts]. */
    val visibility: Int = Notification.VISIBILITY_PRIVATE,
    val lockscreenVisibilityOverride: Int = NotificationFacts.VISIBILITY_NO_OVERRIDE,
    /** The group its app put it in. */
    val group: String = key,
    /** It stands for the whole [group]. */
    val summary: Boolean = false,
    /**
     * Posted for another user of the phone, such as a work profile. That user has lock screen
     * choices and policies of its own, which Island cannot read, so a locked phone leaves it out.
     */
    val otherUser: Boolean = false,
)

internal object BarNotifications {
    /** `NotificationManager.IMPORTANCE_MIN`: in the shade only. */
    private const val SHADE_ONLY = 1

    /**
     * The ones that count, in the order given. On a locked phone only what Android's own lock
     * screen lists: a summary goes with the notifications it would tell of.
     */
    fun shown(ranked: List<BarNotification>, lockScreen: LockScreenFacts = LockScreenFacts()): List<BarNotification> {
        val counted = ranked.filter { it.importance > SHADE_ONLY && !it.suppressed && !it.media }
        if (!lockScreen.locked) return counted
        val (hidden, listed) = counted.partition {
            it.otherUser ||
                lockScreen.hides(NotificationFacts.strictest(it.visibility, it.lockscreenVisibilityOverride)) ||
                (it.importance < NotificationFacts.IMPORTANCE_DEFAULT && !lockScreen.showSilent)
        }
        val groups = hidden.mapTo(HashSet(), BarNotification::group)
        return listed.filterNot { it.summary && it.group in groups }
    }
}

/** The short name of a mobile network, as European phones write it. */
@Suppress("DEPRECATION")
internal fun networkName(type: Int, override: Int): String = when (override) {
    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G+"
    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE -> "5G"
    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> "4G+"
    else -> when (type) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        TelephonyManager.NETWORK_TYPE_LTE -> "4G"
        TelephonyManager.NETWORK_TYPE_HSPAP -> "H+"
        TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA -> "H"
        TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
        TelephonyManager.NETWORK_TYPE_EDGE -> "E"
        TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_GSM -> "2G"
        else -> ""
    }
}
