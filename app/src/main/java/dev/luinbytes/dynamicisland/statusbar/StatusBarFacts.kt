package dev.luinbytes.dynamicisland.statusbar

import android.graphics.Bitmap
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager

/** The battery as the status bar shows it. */
internal data class BarBattery(val percent: Int, val charging: Boolean = false, val saver: Boolean = false) {
    val low: Boolean get() = percent <= 20 && !charging
}

internal enum class BarRinger { NORMAL, VIBRATE, SILENT }

/** Everything on the bar at one moment. Strengths go from 0 to 4; null means there is no such connection. */
internal data class BarFacts(
    val time: String = "",
    val battery: BarBattery? = null,
    val wifi: Int? = null,
    val signal: Int? = null,
    /** "5G", "4G+" and the like, or empty when unknown. */
    val network: String = "",
    val airplane: Boolean = false,
    val bluetooth: Boolean = false,
    val ringer: BarRinger = BarRinger.NORMAL,
    val doNotDisturb: Boolean = false,
    val alarm: Boolean = false,
    val vpn: Boolean = false,
    /** One icon for each app with a notification, the most important first. */
    val icons: List<Bitmap> = emptyList(),
) {
    /** What stands on the right. The network's name goes while Wi-Fi carries the data, as on the phone's own bar. */
    val items: Set<BarItem>
        get() = buildSet {
            if (alarm) add(BarItem.ALARM)
            if (doNotDisturb) add(BarItem.DO_NOT_DISTURB)
            if (bluetooth) add(BarItem.BLUETOOTH)
            if (ringer != BarRinger.NORMAL) add(BarItem.RINGER)
            if (vpn) add(BarItem.VPN)
            if (wifi != null) add(BarItem.WIFI)
            if (airplane) {
                add(BarItem.AIRPLANE)
            } else if (signal != null) {
                add(BarItem.SIGNAL)
                if (wifi == null && network.isNotEmpty()) add(BarItem.NETWORK)
            }
            if (battery != null) add(BarItem.BATTERY)
        }
}

/** What decides whether a notification has an icon on the bar. Holds nothing the notification says. */
internal data class BarNotification(
    val key: String,
    /** The app, and the user profile it runs in. */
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

    /** The notifications whose icons show, in the order given, one for each app. */
    fun shown(ranked: List<BarNotification>): List<BarNotification> =
        ranked.filter { it.importance > SHADE_ONLY && !it.suppressed && !it.media }.distinctBy(BarNotification::app)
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
