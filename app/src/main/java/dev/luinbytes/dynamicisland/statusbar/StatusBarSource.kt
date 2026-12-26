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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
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
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import android.util.LruCache
import androidx.annotation.RequiresApi
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import java.util.Date
import java.util.concurrent.Executors

/**
 * Follows everything the status bar shows, only while Island draws the bar. Main thread only.
 *
 * Of a notification it keeps the app, its importance and its small icon, in memory and only for
 * as long as the notification exists. Of a network it keeps the kind and the strength, never a
 * name.
 */
@RequiresApi(Build.VERSION_CODES.S)
@SuppressLint("StaticFieldLeak")
internal object StatusBarSource {
    private const val MAX_LEVEL = 4
    private const val ICON_CACHE = 48

    /** Sent when mobile data moves to the other SIM. The platform has no public name for it. */
    private const val DATA_SIM_CHANGED = "android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED"

    private val handler = Handler(Looper.getMainLooper())
    private val iconLoader = Executors.newSingleThreadExecutor { Thread(it, "status-bar-icons").apply { isDaemon = true } }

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
        guarded("receiver") { context.unregisterReceiver(receiver) }
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        guarded("wifi") { connectivity?.unregisterNetworkCallback(wifiCallback) }
        guarded("vpn") { connectivity?.unregisterNetworkCallback(vpnCallback) }
        stopMobile()
        notifications.clear()
        iconCache.evictAll()
        iconRequest++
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
            val now = Date()
            val pattern = if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm"
            update { facts ->
                facts.copy(
                    time = DateFormat.format(pattern, now).toString(),
                    battery = facts.battery?.copy(saver = powerSaving()),
                    airplane = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0,
                    bluetooth = bluetoothConnected(context),
                    ringer = when (audio?.ringerMode) {
                        AudioManager.RINGER_MODE_VIBRATE -> BarRinger.VIBRATE
                        AudioManager.RINGER_MODE_SILENT -> BarRinger.SILENT
                        else -> BarRinger.NORMAL
                    },
                    doNotDisturb = filter != null && filter > NotificationManager.INTERRUPTION_FILTER_ALL,
                    alarm = alarm != null,
                )
            }
        }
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
            update { it.copy(wifi = level) }
        }

        override fun onLost(network: Network) {
            wifiNetworks -= network
            if (wifiNetworks.isEmpty()) update { it.copy(wifi = null) }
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
            update { it.copy(network = networkName(info.networkType, info.overrideNetworkType)) }
    }

    private var mobile: Pair<TelephonyManager, MobileCallback>? = null

    /** The SIM that carries mobile data. A second SIM has no bars of its own here. */
    private fun watchMobile(context: Context) {
        guarded("mobile") {
            val sim = SubscriptionManager.getDefaultDataSubscriptionId()
            if (sim == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return
            val telephony = context.getSystemService(TelephonyManager::class.java)?.createForSubscriptionId(sim) ?: return
            val callback = MobileCallback()
            telephony.registerTelephonyCallback(context.mainExecutor, callback)
            mobile = telephony to callback
        }
    }

    private fun stopMobile() {
        mobile?.let { (telephony, callback) -> guarded("mobile") { telephony.unregisterTelephonyCallback(callback) } }
        mobile = null
        update { it.copy(signal = null, network = "") }
    }

    // endregion

    // region Notification icons

    private class Held(val notification: BarNotification, val icon: Icon)

    private var listener: NotificationListenerService? = null
    private val notifications = LinkedHashMap<String, Held>()
    private val iconCache = LruCache<String, Bitmap>(ICON_CACHE)
    private var iconRequest = 0

    fun onListener(service: NotificationListenerService?) {
        listener = service
        notifications.clear()
        if (service != null) loadNotifications() else publishIcons(null)
    }

    fun onPosted(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        if (context == null) return
        hold(sbn, ranking)
        publishIcons(ranking)
    }

    fun onRemoved(key: String, ranking: NotificationListenerService.RankingMap?) {
        if (notifications.remove(key) != null) publishIcons(ranking)
    }

    /** Importance, order and Do Not Disturb can change with no new post. */
    fun onRanking(ranking: NotificationListenerService.RankingMap) {
        if (context == null) return
        notifications.entries.forEach { entry ->
            val held = entry.value
            entry.setValue(Held(ranked(held.notification, ranking), held.icon))
        }
        publishIcons(ranking)
    }

    private fun loadNotifications() {
        val service = listener ?: return
        if (context == null) return
        guarded("notifications") {
            val ranking = service.currentRanking
            service.activeNotifications.orEmpty().forEach { hold(it, ranking) }
            publishIcons(ranking)
        }
    }

    private fun hold(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?) {
        val icon = sbn.notification.smallIcon ?: return
        // The notification that keeps Island running says nothing the Island does not.
        if (sbn.packageName == context?.packageName) return
        val base = BarNotification(
            key = sbn.key,
            app = "${sbn.packageName}/${sbn.user.hashCode()}",
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            media = sbn.notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION),
        )
        notifications[sbn.key] = Held(ranked(base, ranking), icon)
    }

    private fun ranked(notification: BarNotification, map: NotificationListenerService.RankingMap?): BarNotification {
        val ranking = NotificationListenerService.Ranking()
        if (map == null || !map.getRanking(notification.key, ranking)) return notification
        return notification.copy(
            importance = ranking.importance,
            suppressed = ranking.suppressedVisualEffects and NotificationManager.Policy.SUPPRESSED_EFFECT_STATUS_BAR != 0,
        )
    }

    /** Works out which icons show and loads them away from the main thread: they are other apps' resources. */
    private fun publishIcons(ranking: NotificationListenerService.RankingMap?) {
        val context = context ?: return
        val order = ranking?.orderedKeys.orEmpty().withIndex().associate { (index, key) -> key to index }
        val ranked = notifications.values.map(Held::notification).sortedBy { order[it.key] ?: Int.MAX_VALUE }
        val icons = BarNotifications.shown(ranked).map { notifications.getValue(it.key).icon }
        val size = (ICON_DP * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val id = ++iconRequest
        iconLoader.execute {
            val bitmaps = icons.mapNotNull { load(context, it, size) }
            handler.post { if (id == iconRequest) update { it.copy(icons = bitmaps) } }
        }
    }

    private fun load(context: Context, icon: Icon, size: Int): Bitmap? = try {
        val id = if (icon.type == Icon.TYPE_RESOURCE) "${icon.resPackage}:${icon.resId}:$size" else null
        id?.let(iconCache::get) ?: icon.loadDrawable(context)?.let { drawable ->
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
                drawable.setBounds(0, 0, size, size)
                drawable.draw(Canvas(bitmap))
                if (id != null) iconCache.put(id, bitmap)
            }
        }
    } catch (_: RuntimeException) {
        null
    }

    /** As the phone's own bar draws them. */
    const val ICON_DP = 15f

    // endregion
}
