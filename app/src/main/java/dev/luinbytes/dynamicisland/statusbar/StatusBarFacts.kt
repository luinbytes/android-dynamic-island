package dev.luinbytes.dynamicisland.statusbar

import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager

/** The battery as the status bar shows it. */
data class BarBattery(val percent: Int, val charging: Boolean = false, val saver: Boolean = false, /** The percentage is written in it. */ val numbered: Boolean = true) {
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
    val signal: Int? = null,
    /** A phone whose SIM is missing or finds no network. */
    val noService: Boolean = false,
    val roaming: Boolean = false,
    /** "5G", "4G+" and the like, or empty when unknown. */
    val network: String = "",
    val airplane: Boolean = false,
    val bluetooth: Boolean = false,
    val ringer: BarRinger = BarRinger.NORMAL,
    val doNotDisturb: Boolean = false,
    val alarm: Boolean = false,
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
    fun shown(apps: Boolean, batteryNumber: Boolean, hidden: Set<BarItem>): BarFacts =
        if (apps == showApps && hidden == this.hidden && battery?.numbered != !batteryNumber) this
        else copy(showApps = apps, hidden = hidden, battery = battery?.copy(numbered = batteryNumber))

    /** This, less the apps in [packages], which the Island already shows. */
    fun without(packages: Set<String>): BarFacts = if (apps.none(packages::contains)) this else copy(apps = apps - packages)

    /**
     * The phone's state. The network's name goes while Wi-Fi carries the data, as on the phone's own bar,
     * and with no service the signal stands alone, crossed out.
     */
    val items: Set<BarItem>
        get() = buildSet {
            if (alarm) add(BarItem.ALARM)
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
)

internal object BarNotifications {
    /** `NotificationManager.IMPORTANCE_MIN`: in the shade only. */
    private const val SHADE_ONLY = 1

    /** The apps that show, in the order given, each once. */
    fun apps(ranked: List<BarNotification>): List<String> =
        ranked.filter { it.importance > SHADE_ONLY && !it.suppressed && !it.media }.map(BarNotification::app).distinct()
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
