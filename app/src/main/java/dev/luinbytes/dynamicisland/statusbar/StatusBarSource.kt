package dev.luinbytes.dynamicisland.statusbar

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.AccessNetworkConstants
import android.telephony.NetworkRegistrationInfo
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import androidx.annotation.RequiresApi
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import dev.luinbytes.dynamicisland.sources.notification.LockScreenFacts
import java.util.Date

/**
 * Follows everything the status bar and the card behind it show, only while the pill is to carry
 * it. Main thread only.
 *
 * Of a notification it keeps the app, its importance, its group and whether a lock screen may show
 * it, in memory and only for as long as the notification exists. Of a mobile network it keeps the
 * kind, the strength and who runs it, of a Wi-Fi only the strength, never its name. None of it
 * goes into the debug log.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("StaticFieldLeak")
internal object StatusBarSource {
    private const val MAX_LEVEL = 4
    private const val SECOND_MS = 1_000L

    /** Sent when mobile data moves to the other SIM. The platform has no public name for it. */
    private const val DATA_SIM_CHANGED = "android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED"

    /** Sent, and kept for late listeners, when the Wi-Fi hotspot goes on or off. The platform has no public name for it either. */
    private const val HOTSPOT_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    private const val HOTSPOT_STATE = "wifi_state"
    private const val HOTSPOT_ON = 13

    private val handler = Handler(Looper.getMainLooper())

    var facts = BarFacts()
        private set

    private var context: Context? = null
    private var onChange: () -> Unit = {}

    fun start(context: Context, onChange: () -> Unit) {
        if (this.context != null) return
        this.context = context
        this.onChange = onChange
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(HOTSPOT_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            STATE_CHANGES.forEach(::addAction)
        }
        // Every one of these is sent by the system alone. Bluetooth's come from another process of it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        readSwitches()
        watchNetworks(context)
        watchMobile(context)
        loadNotifications()
    }

    fun stop() {
        val context = context ?: return
        this.context = null
        seconds = false
        handler.removeCallbacks(everySecond)
        guarded("receiver") { context.unregisterReceiver(receiver) }
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        guarded("wifi") { connectivity?.unregisterNetworkCallback(wifiCallback) }
        guarded("vpn") { connectivity?.unregisterNetworkCallback(vpnCallback) }
        stopMobile()
        notifications.clear()
        ordered = emptyList()
        wifiNetworks.clear()
        vpnNetworks.clear()
        facts = BarFacts()
    }

    private fun update(change: (BarFacts) -> BarFacts) {
        if (context == null) return
        val next = change(facts)
        if (next == facts) return
        facts = next
        onChange()
    }

    /** One part failing leaves its icon out, never the bar. */
    private inline fun guarded(what: String, block: () -> Unit) {
        try {
            block()
        } catch (error: RuntimeException) {
            IslandLog.log("statusbar", "$what could not be read: ${error.javaClass.simpleName}")
        }
    }

    // region Clock, battery and switches

    private val STATE_CHANGES = listOf(
        Intent.ACTION_TIME_TICK,
        Intent.ACTION_TIME_CHANGED,
        Intent.ACTION_TIMEZONE_CHANGED,
        Intent.ACTION_LOCALE_CHANGED,
        Intent.ACTION_AIRPLANE_MODE_CHANGED,
        PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
        AudioManager.RINGER_MODE_CHANGED_ACTION,
        NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED,
        ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED,
        AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED,
        BluetoothAdapter.ACTION_STATE_CHANGED,
        BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
        BluetoothDevice.ACTION_ACL_CONNECTED,
        BluetoothDevice.ACTION_ACL_DISCONNECTED,
        DATA_SIM_CHANGED,
        WifiManager.RSSI_CHANGED_ACTION,
    )

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> readBattery(intent)
                WifiManager.RSSI_CHANGED_ACTION -> {
                    val rssi = intent.getIntExtra(WifiManager.EXTRA_NEW_RSSI, Int.MIN_VALUE)
                    if (rssi != Int.MIN_VALUE && facts.wifi != null) update { it.copy(wifi = wifiLevel(context, rssi)) }
                }
                // On the way on or off is neither: the switch keeps what it last said.
                WifiManager.WIFI_STATE_CHANGED_ACTION -> when (intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, -1)) {
                    WifiManager.WIFI_STATE_ENABLED -> update { it.copy(wifiOn = true) }
                    WifiManager.WIFI_STATE_DISABLED -> update { it.copy(wifiOn = false) }
                }
                HOTSPOT_CHANGED -> update { it.copy(hotspot = intent.getIntExtra(HOTSPOT_STATE, 0) == HOTSPOT_ON) }
                DATA_SIM_CHANGED -> {
                    stopMobile()
                    watchMobile(context)
                }
                else -> readSwitches()
            }
        }
    }

    private fun readBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val charging = plugged && (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
        update { it.copy(battery = BarBattery(level * 100 / scale, charging, powerSaving())) }
    }

    private fun powerSaving(): Boolean = context?.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

    /** Each of these is a cheap look at a cached value, so any change reads them all. */
    private fun readSwitches() {
        val context = context ?: return
        guarded("switches") {
            val audio = context.getSystemService(AudioManager::class.java)
            val filter = context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
            val alarm = context.getSystemService(AlarmManager::class.java)?.nextAlarmClock
            val saver = context.getSystemService(ConnectivityManager::class.java)?.restrictBackgroundStatus
            update { facts ->
                facts.copy(
                    time = clock(context),
                    battery = facts.battery?.copy(saver = powerSaving()),
                    airplane = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0,
                    bluetooth = bluetoothConnected(context),
                    bluetoothOn = bluetoothOn(context) ?: facts.bluetoothOn,
                    ringer = when (audio?.ringerMode) {
                        AudioManager.RINGER_MODE_VIBRATE -> BarRinger.VIBRATE
                        AudioManager.RINGER_MODE_SILENT -> BarRinger.SILENT
                        else -> BarRinger.NORMAL
                    },
                    doNotDisturb = filter != null && filter > NotificationManager.INTERRUPTION_FILTER_ALL,
                    alarmAt = alarm?.triggerTime,
                    dataSaver = saver != null && saver != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED,
                )
            }
        }
    }

    private fun clock(context: Context): String {
        val pattern = (if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm") + if (seconds) ":ss" else ""
        return DateFormat.format(pattern, Date()).toString()
    }

    private var seconds = false

    private val everySecond = object : Runnable {
        override fun run() {
            val context = context ?: return
            update { it.copy(time = clock(context)) }
            if (seconds) handler.postDelayed(this, SECOND_MS - System.currentTimeMillis() % SECOND_MS)
        }
    }

    /** Whether the clock counts seconds. Asked for only while the pill shows it, since it wakes Island every second. */
    fun countSeconds(on: Boolean) {
        if (on == seconds) return
        seconds = on
        handler.removeCallbacks(everySecond)
        // Not from inside the overlay's pass that asked: a new time asks for another pass.
        handler.post(everySecond)
    }

    /** False too without the Nearby devices permission, which Android asks for to say what is connected. */
    @SuppressLint("MissingPermission")
    private fun bluetoothConnected(context: Context): Boolean {
        if (!AccessoryBattery.permitted(context)) return false
        val manager = context.getSystemService(BluetoothManager::class.java) ?: return false
        val adapter = manager.adapter?.takeIf { it.isEnabled } ?: return false
        return PROFILES.any { adapter.getProfileConnectionState(it) == BluetoothAdapter.STATE_CONNECTED } ||
            manager.getConnectedDevices(BluetoothProfile.GATT).isNotEmpty()
    }

    /** Null on the way on or off. */
    private fun bluetoothOn(context: Context): Boolean? = when (context.getSystemService(BluetoothManager::class.java)?.adapter?.state) {
        BluetoothAdapter.STATE_ON -> true
        BluetoothAdapter.STATE_OFF -> false
        else -> null
    }

    private val PROFILES = buildList {
        add(BluetoothProfile.HEADSET)
        add(BluetoothProfile.A2DP)
        add(BluetoothProfile.HEARING_AID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(BluetoothProfile.LE_AUDIO)
    }

    // endregion

    // region Networks

    private val wifiNetworks = HashSet<Network>()
    private val vpnNetworks = HashSet<Network>()

    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val context = context ?: return
            wifiNetworks += network
            val rssi = capabilities.signalStrength
            val level = if (rssi == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) facts.wifi ?: MAX_LEVEL else wifiLevel(context, rssi)
            update { it.copy(wifi = level, wifiOnline = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) }
        }

        override fun onLost(network: Network) {
            wifiNetworks -= network
            if (wifiNetworks.isEmpty()) update { it.copy(wifi = null, wifiOnline = true) }
        }
    }

    private val vpnCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            vpnNetworks += network
            update { it.copy(vpn = true) }
        }

        override fun onLost(network: Network) {
            vpnNetworks -= network
            update { it.copy(vpn = vpnNetworks.isNotEmpty()) }
        }
    }

    private fun wifiLevel(context: Context, rssi: Int): Int {
        val wifi = context.getSystemService(WifiManager::class.java) ?: return MAX_LEVEL
        val most = wifi.maxSignalLevel.coerceAtLeast(1)
        return wifi.calculateSignalLevel(rssi) * MAX_LEVEL / most
    }

    private fun watchNetworks(context: Context) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        guarded("wifi") {
            val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            connectivity.registerNetworkCallback(wifi, wifiCallback, handler)
        }
        guarded("vpn") {
            val vpn = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            connectivity.registerNetworkCallback(vpn, vpnCallback, handler)
        }
    }

    private class MobileCallback :
        TelephonyCallback(),
        TelephonyCallback.SignalStrengthsListener,
        TelephonyCallback.DisplayInfoListener {
        override fun onSignalStrengthsChanged(strength: SignalStrength) = update { it.copy(signal = strength.level.coerceIn(0, MAX_LEVEL)) }

        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) =
            update { it.copy(network = networkName(info.networkType, info.overrideNetworkType), carrier = carrier()) }
    }

    /** On its own, so a phone that keeps this from Island still shows its bars. */
    private class ServiceCallback :
        TelephonyCallback(),
        TelephonyCallback.ServiceStateListener {
        override fun onServiceStateChanged(state: ServiceState) =
            update { it.copy(noService = !inService(state), roaming = state.roaming, carrier = carrier()) }

        /** A SIM for data alone never registers for calls, and its bars are as real. */
        @Suppress("DEPRECATION")
        private fun inService(state: ServiceState): Boolean = state.state == ServiceState.STATE_IN_SERVICE ||
            state.networkRegistrationInfoList.any {
                it.domain == NetworkRegistrationInfo.DOMAIN_PS && it.transportType == AccessNetworkConstants.TRANSPORT_TYPE_WWAN && it.isRegistered
            }
    }

    private var mobile: Pair<TelephonyManager, List<TelephonyCallback>>? = null

    /** The network's own name for itself, or where it gives none, the SIM's. */
    private fun carrier(): String =
        mobile?.first?.run { networkOperatorName.orEmpty().ifBlank { simOperatorName.orEmpty() } }.orEmpty().trim()

    /** The SIM that carries mobile data. A second SIM has no bars of its own here. */
    private fun watchMobile(context: Context) {
        guarded("mobile") {
            val sim = SubscriptionManager.getDefaultDataSubscriptionId()
            if (sim == SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                update { it.copy(noService = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) }
                return
            }
            val telephony = context.getSystemService(TelephonyManager::class.java)?.createForSubscriptionId(sim) ?: return
            val callbacks = ArrayList<TelephonyCallback>()
            mobile = telephony to callbacks
            MobileCallback().let {
                telephony.registerTelephonyCallback(context.mainExecutor, it)
                callbacks += it
            }
            guarded("service") {
                ServiceCallback().let {
                    telephony.registerTelephonyCallback(context.mainExecutor, it)
                    callbacks += it
                }
            }
        }
    }

    private fun stopMobile() {
        mobile?.let { (telephony, callbacks) -> callbacks.forEach { guarded("mobile") { telephony.unregisterTelephonyCallback(it) } } }
        mobile = null
        update { it.copy(signal = null, network = "", noService = false, roaming = false, carrier = "") }
    }

    // endregion

    // region Apps with notifications

    private var listener: NotificationListenerService? = null
    private val notifications = LinkedHashMap<String, BarNotification>()

    /** [notifications], the most important first. */
    private var ordered: List<BarNotification> = emptyList()

    /** What the lock screen lets the pill count. The overlay says, before it draws. */
    var lockScreen = LockScreenFacts()
        set(value) {
            if (field == value) return
            field = value
            countApps()
        }

    /** The notifications that count with [lockScreen] as it is, the most important first. */
    fun keys(lockScreen: LockScreenFacts): List<String> = BarNotifications.shown(ordered, lockScreen).map(BarNotification::key)

    fun onListener(service: NotificationListenerService?) {
        listener = service
        notifications.clear()
        if (service != null) loadNotifications() else publishApps(null)
    }

    fun onPosted(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        if (context == null) return
        hold(sbn, ranking)
        publishApps(ranking)
    }

    fun onRemoved(key: String, ranking: NotificationListenerService.RankingMap?) {
        if (notifications.remove(key) != null) publishApps(ranking)
    }

    /** Importance, order and Do Not Disturb can change with no new post. */
    fun onRanking(ranking: NotificationListenerService.RankingMap) {
        if (context == null) return
        notifications.entries.forEach { it.setValue(ranked(it.value, ranking)) }
        publishApps(ranking)
    }

    private fun loadNotifications() {
        val service = listener ?: return
        if (context == null) return
        guarded("notifications") {
            val ranking = service.currentRanking
            service.activeNotifications.orEmpty().forEach { hold(it, ranking) }
            publishApps(ranking)
        }
    }

    private fun hold(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        // The notification that keeps Island running says nothing the Island does not.
        if (sbn.packageName == context?.packageName) return
        val base = BarNotification(
            key = sbn.key,
            app = sbn.packageName,
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            media = sbn.notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION),
            visibility = sbn.notification.visibility,
            group = sbn.groupKey,
            summary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            otherUser = sbn.user != Process.myUserHandle(),
        )
        notifications[sbn.key] = ranked(base, ranking)
    }

    private fun ranked(notification: BarNotification, map: NotificationListenerService.RankingMap?): BarNotification {
        val ranking = NotificationListenerService.Ranking()
        if (map == null || !map.getRanking(notification.key, ranking)) return notification
        return notification.copy(
            importance = ranking.importance,
            suppressed = ranking.suppressedVisualEffects and NotificationManager.Policy.SUPPRESSED_EFFECT_STATUS_BAR != 0,
            lockscreenVisibilityOverride = ranking.lockscreenVisibilityOverride,
        )
    }

    private fun publishApps(ranking: NotificationListenerService.RankingMap?) {
        val order = ranking?.orderedKeys.orEmpty().withIndex().associate { (index, key) -> key to index }
        ordered = notifications.values.sortedBy { order[it.key] ?: Int.MAX_VALUE }
        countApps()
    }

    private fun countApps() = update { it.copy(apps = BarNotifications.shown(ordered, lockScreen).map(BarNotification::app).distinct()) }

    // endregion
}
