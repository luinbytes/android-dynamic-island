package dev.luinbytes.dynamicisland.sources

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import dev.luinbytes.dynamicisland.core.IslandGlance.Slider
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import dev.luinbytes.dynamicisland.statusbar.StatusBarControl
import dev.luinbytes.dynamicisland.statusbar.StatusBarSource

/**
 * What the open controls of the status card read from the phone and set on it. It listens and
 * holds names only between [open] and [close], and no name of a network or a device is ever
 * logged. [onChange] hears that something may read differently now. Main thread only.
 */
// Every call that needs a permission follows a check for it, or is inside a try that expects to be refused.
@SuppressLint("MissingPermission")
internal class PanelPhone(context: Context, private val onChange: () -> Unit) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private var listening = false
    private var saved: Set<String> = emptySet()
    private val profiles = HashMap<Int, BluetoothProfile>()

    /** Counts openings, so an answer to an earlier one is not taken for this one's. */
    private var opening = 0

    /** Only a nudge to read again: nothing a broadcast says is used, so a made up one changes nothing. */
    private val nudge = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onChange()
    }

    /** Starts following what the controls of [switch] show. */
    fun open(switch: String) {
        close()
        val actions = when (switch) {
            StatusCard.SOUND -> listOf(VOLUME_CHANGED)
            StatusCard.WIFI -> listOf(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION, WifiManager.NETWORK_STATE_CHANGED_ACTION)
            StatusCard.BLUETOOTH -> listOf(
                BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
            )
            else -> return
        }
        val filter = IntentFilter().apply { actions.forEach(::addAction) }
        listening = guarded("changes") {
            // Bluetooth's come from a process that is not the system's own.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) app.registerReceiver(nudge, filter, Context.RECEIVER_EXPORTED)
            else app.registerReceiver(nudge, filter)
            true
        } == true
        val now = opening
        if (switch == StatusCard.WIFI && mayNameNetworks(app)) {
            StatusBarControl.savedNetworks { names ->
                if (now != opening) return@savedNetworks
                saved = names
                onChange()
            }
        }
        if (switch == StatusCard.BLUETOOTH && AccessoryBattery.permitted(app)) followProfiles(now)
    }

    fun close() {
        opening++
        if (listening) guarded("changes") { app.unregisterReceiver(nudge) }
        listening = false
        saved = emptySet()
        profiles.forEach { (id, proxy) -> guarded("profile") { adapter()?.closeProfileProxy(id, proxy) } }
        profiles.clear()
    }

    // region Sound

    fun volumes(): List<Slider> = STREAMS.mapNotNull { (id, stream) ->
        guarded("volume") {
            val least = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) audio.getStreamMinVolume(stream.type) else 0
            Slider(id, stream.label, IslandLevel(audio.getStreamVolume(stream.type), audio.getStreamMaxVolume(stream.type)), min = least)
        }
    }

    /** False where Android refuses, as it does for the ringer while Do Not Disturb is on. */
    fun setVolume(id: String, value: Int): Boolean {
        val stream = STREAMS[id] ?: return false
        return guarded("volume change") {
            audio.setStreamVolume(stream.type, value, 0)
            audio.getStreamVolume(stream.type) == value
        } == true
    }

    private class Stream(val type: Int, val label: String)

    // endregion

    // region Wi-Fi

    @Suppress("DEPRECATION")
    fun wifi(): WifiNames {
        if (!mayNameNetworks(app)) return WifiNames.NotAllowed
        val location = app.getSystemService(LocationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && location?.isLocationEnabled == false) return WifiNames.LocationOff
        val wifi = app.getSystemService(WifiManager::class.java)
        return WifiNames.Known(
            connected = guarded("network") { wifi.connectionInfo?.ssid }?.takeUnless { it == WifiManager.UNKNOWN_SSID }?.removeSurrounding("\""),
            // What the phone found when it last looked. Island does not make it look.
            nearby = guarded("networks") { wifi.scanResults }.orEmpty().map { NearbyNetwork(it.SSID.orEmpty(), it.level, open(it)) },
            saved = saved,
        )
    }

    private fun open(found: ScanResult): Boolean = SECURITY.none { it in found.capabilities.orEmpty() }

    // endregion

    // region Bluetooth

    /** The paired devices, or null while Island may not see them. */
    fun devices(): List<PairedDevice>? {
        if (!AccessoryBattery.permitted(app)) return null
        return guarded("devices") {
            val connected = profiles.values.flatMap { it.connectedDevices } + bluetooth()?.getConnectedDevices(BluetoothProfile.GATT).orEmpty()
            val addresses = connected.mapTo(HashSet(), BluetoothDevice::getAddress)
            adapter()?.bondedDevices.orEmpty().mapNotNull { device ->
                val name = nameOf(device) ?: return@mapNotNull null
                val here = device.address in addresses
                PairedDevice(
                    name = name,
                    connected = here,
                    audio = device.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO,
                    percent = if (here) DeviceSource.headsetLevel(name) else null,
                )
            }
        }
    }

    private fun nameOf(device: BluetoothDevice): String? {
        val alias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) device.alias else null
        return (alias?.takeIf(String::isNotBlank) ?: device.name)?.trim()?.takeIf(String::isNotEmpty)
    }

    /** Android says which devices are connected only profile by profile, and only through a proxy it hands over later. */
    private fun followProfiles(now: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (now != opening) {
                    guarded("profile") { adapter()?.closeProfileProxy(profile, proxy) }
                    return
                }
                profiles[profile] = proxy
                onChange()
            }

            override fun onServiceDisconnected(profile: Int) {
                if (now == opening && profiles.remove(profile) != null) onChange()
            }
        }
        for (profile in StatusBarSource.PROFILES) guarded("profile") { adapter()?.getProfileProxy(app, listener, profile) }
    }

    private fun bluetooth(): BluetoothManager? = app.getSystemService(BluetoothManager::class.java)

    private fun adapter(): BluetoothAdapter? = bluetooth()?.adapter

    // endregion

    private inline fun <T> guarded(what: String, block: () -> T): T? = try {
        block()
    } catch (error: RuntimeException) {
        IslandLog.log("glance", "$what refused: ${error.javaClass.simpleName}")
        null
    }

    companion object {
        /** Sent for every step of a volume. The platform has no public name for it. */
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

        private val STREAMS = linkedMapOf(
            StatusPanels.MEDIA to Stream(AudioManager.STREAM_MUSIC, "Media"),
            StatusPanels.RING to Stream(AudioManager.STREAM_RING, "Ring"),
            StatusPanels.ALARM to Stream(AudioManager.STREAM_ALARM, "Alarm"),
        )

        /** How Android marks a network that wants a password or a sign in. */
        private val SECURITY = listOf("WEP", "PSK", "SAE", "EAP", "WAPI")

        /** Android gives the names of networks only to an app that may know the exact location. */
        fun mayNameNetworks(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}
