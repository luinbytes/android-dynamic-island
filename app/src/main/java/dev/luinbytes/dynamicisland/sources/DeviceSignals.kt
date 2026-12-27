package dev.luinbytes.dynamicisland.sources

import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.sources.device.AccessoryBattery
import dev.luinbytes.dynamicisland.sources.device.AudioOutputKind
import dev.luinbytes.dynamicisland.sources.device.FocusLevel
import dev.luinbytes.dynamicisland.sources.media.MediaRoute
import dev.luinbytes.dynamicisland.sources.media.OutputKind

/** Read-only device facts. These do not by themselves assert an Island activity. */
internal data class DeviceSignalSnapshot(
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val batteryFull: Boolean? = null,
    /** BatteryManager.BATTERY_PLUGGED_*; 0 means running on battery. */
    val plugType: Int? = null,
    val ringerMode: Int? = null,
    /** How much Android lets through. Never which mode set it: Android keeps that to itself. */
    val focus: FocusLevel? = null,
    val torchAvailable: Boolean? = null,
    val torchEnabled: Boolean? = null,
    /**
     * How bright the flashlight is, from 1 to [torchMaxLevel], while it is on and the phone lets
     * the brightness be set. Null while it is off and on phones with one brightness only.
     */
    val torchLevel: Int? = null,
    /** The brightest level the flash has. 1 means it is only on or off. */
    val torchMaxLevel: Int = 1,
    /** External headphones and speakers connected right now, one entry per physical device. */
    val audioOutputs: List<String> = emptyList(),
    val airplaneMode: Boolean? = null,
    val powerSave: Boolean? = null,
    /**
     * The Wi-Fi and Bluetooth switches: on, off, or null while turning and while nobody asked
     * for them (see [DeviceSignals.watchConnectivity]). Only the switch, never a network or device.
     */
    val wifiOn: Boolean? = null,
    val bluetoothOn: Boolean? = null,
    /** Android's own estimate of the time until full, while charging. Null when it has none. */
    val chargeTimeRemainingMs: Long? = null,
)

/**
 * An external audio output that was plugged in, paired, unplugged or switched off.
 *
 * @property named false when the device gave no name of its own and [name] is a general word
 * such as "Bluetooth audio". Such a name identifies nothing, so nothing is ever matched to it.
 */
internal data class AudioOutputChange(
    val name: String,
    val kind: AudioOutputKind,
    val connected: Boolean,
    val named: Boolean = true,
)

/**
 * Whether a camera or the microphone counts as in use, which is when Android's own indicator
 * rests as a dot. Use has to last [holdMs] without a break before it counts, so face unlock and
 * other glances never move anything; the end of use counts at once. Plain values, so it can be
 * checked without a device.
 */
internal class SensorUse(private val holdMs: Long = HOLD_MS) {
    private var since: Long? = null

    /** What the phone says now. */
    fun onReading(inUse: Boolean, nowMs: Long) {
        if (!inUse) since = null else if (since == null) since = nowMs
    }

    fun inUse(nowMs: Long): Boolean = since?.let { nowMs - it >= holdMs } ?: false

    /** How long until use that is still going on will count, or null when nothing is waiting. */
    fun dueInMs(nowMs: Long): Long? = since?.let { holdMs - (nowMs - it) }?.takeIf { it > 0L }

    companion object {
        const val HOLD_MS = 1_000L

        /** A recording counts when it takes sound from a microphone a person would mean by the word. */
        fun usesMicrophone(audioSource: Int): Boolean = audioSource in MICROPHONE_SOURCES

        private val MICROPHONE_SOURCES = setOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.UNPROCESSED,
        )
    }
}

internal class DeviceSignals(
    context: Context,
    private val onAudioOutput: (AudioOutputChange) -> Unit,
    private val onChanged: (DeviceSignalSnapshot) -> Unit,
    /**
     * The flashlight's brightness alone changed. Kept apart from [onChanged] because it arrives
     * once for every step of a drag, and nothing but the flashlight card has to hear it.
     */
    private val onTorchLevel: () -> Unit = {},
    /**
     * A camera or the microphone came into use or was let go, after [SensorUse] had its say.
     * Only while [watchSensors] is on.
     */
    private val onSensorsInUse: (Boolean) -> Unit = {},
    /** A paired headset reported its battery. Only while [watchAccessoryBattery] is on. */
    onAccessoryBattery: (name: String, percent: Int) -> Unit = { _, _ -> },
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val cameraManager = appContext.getSystemService(CameraManager::class.java)
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val batteryManager = appContext.getSystemService(BatteryManager::class.java)
    private var started = false

    /** Whether the Wi-Fi and Bluetooth switches are wanted at all. Off until asked for. */
    private var connectivityWanted = false
    private var wifiRegistered = false
    private var bluetoothRegistered = false

    /** Whether camera and microphone use is wanted at all. Off until asked for. */
    private var sensorsWanted = false
    private var cameraRegistered = false
    private var recordingRegistered = false
    private val camerasBusy = HashSet<String>()
    private var microphoneBusy = false
    private val sensorUse = SensorUse()
    private var sensorsReported = false
    private val sensorsDue = Runnable { settleSensors() }

    private var accessoryWanted = false
    private val accessoryBattery = AccessoryBattery(appContext, onAccessoryBattery)

    /** True while [start] gathers the first values, so they arrive as one snapshot. */
    private var starting = false
    private var receiverRegistered = false
    private var torchRegistered = false
    private var audioRegistered = false
    private var audioEnumerated = false
    private var torchCameraId: String? = null
    private var torchMaxLevel = 1
    private var current = DeviceSignalSnapshot()
    private val outputs = LinkedHashMap<Int, AudioOutputChange>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> updateBattery(intent)
                // Do Not Disturb moves the ringer mode with it, in either broadcast order, so
                // both are read together and published as one change.
                AudioManager.RINGER_MODE_CHANGED_ACTION,
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> updateSoundModes()
                // What the broadcast carries is not used: the switch itself is read again.
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> publish(current.copy(airplaneMode = readAirplaneMode()))
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> publish(current.copy(powerSave = readPowerSave()))
            }
        }
    }

    /** Wi-Fi comes from the system itself, so this one is not exported. */
    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != WifiManager.WIFI_STATE_CHANGED_ACTION || !connectivityWanted) return
            val state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
            IslandLog.log("device", "wifi switch broadcast state=$state")
            // Turning on and turning off are not news; the last settled value stays.
            wifiOn(state)?.let { publish(current.copy(wifiOn = it)) }
        }
    }

    /**
     * Android asks for an exported receiver to hear the Bluetooth stack, so any app can send to
     * this one. It therefore believes nothing the broadcast says: it is only a nudge to read the
     * adapter again, and a made up broadcast finds the same state as before and changes nothing.
     */
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED || !connectivityWanted) return
            val on = readBluetooth()
            IslandLog.log("device", "bluetooth switch broadcast, adapter says on=$on")
            on?.let { publish(current.copy(bluetoothOn = it)) }
        }
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != torchCameraId) return
            // Off has no level: Android reports its default one then, which would read as a setting.
            val level = if (enabled) readTorchLevel(cameraId) else null
            publish(current.copy(torchAvailable = true, torchEnabled = enabled, torchLevel = level, torchMaxLevel = torchMaxLevel))
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == torchCameraId) publish(current.copy(torchAvailable = false, torchEnabled = null, torchLevel = null))
        }

        // Android 13 and newer only; an older phone never calls it. This is how the card stays in
        // step with the phone's own brightness control.
        override fun onTorchStrengthLevelChanged(cameraId: String, newStrengthLevel: Int) {
            if (cameraId != torchCameraId || torchMaxLevel <= 1 || current.torchEnabled != true) return
            val level = newStrengthLevel.coerceIn(1, torchMaxLevel)
            if (level == current.torchLevel) return
            current = current.copy(torchLevel = level)
            if (started && !starting) onTorchLevel()
        }
    }

    /**
     * Says only that some camera is open somewhere. Needs no permission, and never says which
     * app has it. The flashlight does not count: it has its own callback.
     */
    private val cameraCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            if (camerasBusy.remove(cameraId)) sensorsRead()
        }

        override fun onCameraUnavailable(cameraId: String) {
            if (camerasBusy.add(cameraId)) sensorsRead()
        }
    }

    /** Says only that something is recording. Needs no permission; Android hides who it is. */
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            val busy = recording(configs)
            if (busy == microphoneBusy) return
            microphoneBusy = busy
            sensorsRead()
        }
    }

    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            // Registration answers with everything already connected. That is state, not news.
            val announce = audioEnumerated
            audioEnumerated = true
            addedDevices?.forEach { device ->
                val output = describe(device) ?: return@forEach
                if (outputs.put(device.id, output) == null && announce) onAudioOutput(output)
            }
            publishOutputs()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            removedDevices?.forEach { device ->
                val output = outputs.remove(device.id) ?: return@forEach
                onAudioOutput(output.copy(connected = false))
            }
            publishOutputs()
        }
    }

    fun start() {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (started) return
        started = true
        starting = true
        updateSoundModes()
        publish(current.copy(airplaneMode = readAirplaneMode(), powerSave = readPowerSave()))
        try {
            val battery = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (battery != null) updateBattery(battery)
        } catch (_: RuntimeException) {
            // This signal remains unknown on devices that withhold it.
        }
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            // All of them are sent by the system only, so nothing needs to be exported.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
            receiverRegistered = true
        } catch (_: RuntimeException) {
            receiverRegistered = false
        }
        torchCameraId = findBackTorch()
        torchMaxLevel = torchCameraId?.let(::readTorchMaxLevel) ?: 1
        IslandLog.log("device", "flashlight found=${torchCameraId != null} levels=$torchMaxLevel sdk=${Build.VERSION.SDK_INT}")
        if (torchCameraId != null) {
            try {
                cameraManager.registerTorchCallback(torchCallback, mainHandler)
                torchRegistered = true
            } catch (_: RuntimeException) {
                publish(current.copy(torchAvailable = null, torchEnabled = null))
            }
        } else {
            publish(current.copy(torchAvailable = false, torchEnabled = null))
        }
        startAudioOutputs()
        if (connectivityWanted) startConnectivity()
        if (sensorsWanted) startSensors()
        accessoryBattery.watch(accessoryWanted)
        starting = false
        onChanged(current)
    }

    /**
     * Turns the watch on camera and microphone use on or off. While it is off nothing is
     * registered for it and use reads as none.
     */
    fun watchSensors(enabled: Boolean) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (sensorsWanted == enabled) return
        sensorsWanted = enabled
        if (!started) return
        if (enabled) startSensors() else stopSensors()
    }

    /** Whether a camera or the microphone is in use, as last told to the listener. */
    val sensorsInUse: Boolean get() = sensorsReported

    /** Whether anything behind [sensorsInUse] is registered. */
    val sensorsWatched: Boolean get() = cameraRegistered || recordingRegistered

    /**
     * Turns listening for a headset's battery level on or off. The caller has already checked
     * the setting and the permission: see [AccessoryBattery.wanted].
     */
    fun watchAccessoryBattery(enabled: Boolean) {
        check(Looper.myLooper() == Looper.getMainLooper())
        accessoryWanted = enabled
        if (started) accessoryBattery.watch(enabled)
    }

    /** Whether the battery receiver is registered, and how many levels it has heard since. */
    val accessoryBatteryListening: Boolean get() = accessoryBattery.listening
    val accessoryBatteryHeard: Int get() = accessoryBattery.heard

    /**
     * Turns the watch on the Wi-Fi and Bluetooth switches on or off. While it is off nothing is
     * registered for them and both read as unknown. Turning it on reads where they stand now,
     * which is state and not news.
     */
    fun watchConnectivity(enabled: Boolean) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (connectivityWanted == enabled) return
        connectivityWanted = enabled
        if (!started) return
        if (enabled) startConnectivity() else stopConnectivity()
    }

    fun stop() {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!started) return
        started = false
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(receiver)
            } catch (_: RuntimeException) {
                // Android may have already detached the receiver.
            }
            receiverRegistered = false
        }
        if (torchRegistered) {
            try {
                cameraManager.unregisterTorchCallback(torchCallback)
            } catch (_: RuntimeException) {
                // The camera service may be restarting; there is nothing left to detach.
            } finally {
                torchRegistered = false
            }
        }
        if (audioRegistered) {
            try {
                audioManager.unregisterAudioDeviceCallback(audioCallback)
            } catch (_: RuntimeException) {
                // The audio service may be restarting; there is nothing left to detach.
            }
            audioRegistered = false
        }
        outputs.clear()
        audioEnumerated = false
        unregisterConnectivity()
        unregisterSensors()
        sensorsReported = false
        accessoryBattery.watch(false)
    }

    private fun startSensors() {
        try {
            // Answers at once with every camera that is free; one that is open is reported busy.
            cameraManager.registerAvailabilityCallback(cameraCallback, mainHandler)
            cameraRegistered = true
        } catch (_: RuntimeException) {
            cameraRegistered = false
        }
        try {
            audioManager.registerAudioRecordingCallback(recordingCallback, mainHandler)
            recordingRegistered = true
            microphoneBusy = recording(audioManager.activeRecordingConfigurations)
        } catch (_: RuntimeException) {
            recordingRegistered = false
        }
        IslandLog.log("device", "sensor use watch on: camera listening=$cameraRegistered microphone listening=$recordingRegistered")
        sensorsRead()
    }

    private fun stopSensors() {
        unregisterSensors()
        IslandLog.log("device", "sensor use watch off")
        settleSensors()
    }

    private fun unregisterSensors() {
        if (cameraRegistered) {
            try {
                cameraManager.unregisterAvailabilityCallback(cameraCallback)
            } catch (_: RuntimeException) {
                // The camera service may be restarting; there is nothing left to detach.
            }
            cameraRegistered = false
        }
        if (recordingRegistered) {
            try {
                audioManager.unregisterAudioRecordingCallback(recordingCallback)
            } catch (_: RuntimeException) {
                // The audio service may be restarting; there is nothing left to detach.
            }
            recordingRegistered = false
        }
        camerasBusy.clear()
        microphoneBusy = false
        sensorUse.onReading(false, SystemClock.elapsedRealtime())
        mainHandler.removeCallbacks(sensorsDue)
    }

    /** True when something records from a microphone and Android has not silenced it. */
    private fun recording(configs: List<AudioRecordingConfiguration>?): Boolean = configs.orEmpty().any { config ->
        try {
            SensorUse.usesMicrophone(config.clientAudioSource) &&
                !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && config.isClientSilenced)
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun sensorsRead() {
        sensorUse.onReading(camerasBusy.isNotEmpty() || microphoneBusy, SystemClock.elapsedRealtime())
        settleSensors()
    }

    /** Tells the listener when use has lasted long enough to count, and at once when it ends. */
    private fun settleSensors() {
        val now = SystemClock.elapsedRealtime()
        mainHandler.removeCallbacks(sensorsDue)
        val inUse = sensorUse.inUse(now)
        if (!inUse) sensorUse.dueInMs(now)?.let { mainHandler.postDelayed(sensorsDue, it) }
        if (inUse == sensorsReported) return
        sensorsReported = inUse
        // A yes or a no. Which camera, which app and what was recorded are not known here at all.
        // The change is not written to the debug log either: the log stamps every line with the
        // time, and a list of when the camera or the microphone was in use is nobody's to keep.
        if (started) onSensorsInUse(inUse)
    }

    private fun startConnectivity() {
        var wifi: Boolean? = null
        try {
            // The last state Android announced, kept for late listeners. No permission involved,
            // unlike asking the Wi-Fi service, and no network name in it either.
            val filter = IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION)
            val last = appContext.registerReceiver(null, filter)
            wifi = last?.let { wifiOn(it.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(wifiReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(wifiReceiver, filter)
            }
            wifiRegistered = true
        } catch (_: RuntimeException) {
            wifiRegistered = false
        }
        var bluetooth: Boolean? = null
        // Older phones want the legacy Bluetooth permission for this, which Island does not take.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            bluetooth = readBluetooth()
            try {
                val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext.registerReceiver(bluetoothReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    appContext.registerReceiver(bluetoothReceiver, filter)
                }
                bluetoothRegistered = true
            } catch (_: RuntimeException) {
                bluetoothRegistered = false
            }
        }
        IslandLog.log(
            "device",
            "switch watch on: wifi listening=$wifiRegistered on=$wifi, " +
                "bluetooth listening=$bluetoothRegistered on=$bluetooth sdk=${Build.VERSION.SDK_INT}",
        )
        publish(current.copy(wifiOn = wifi, bluetoothOn = bluetooth))
    }

    private fun stopConnectivity() {
        unregisterConnectivity()
        IslandLog.log("device", "switch watch off")
        publish(current.copy(wifiOn = null, bluetoothOn = null))
    }

    private fun unregisterConnectivity() {
        if (wifiRegistered) {
            try {
                appContext.unregisterReceiver(wifiReceiver)
            } catch (_: RuntimeException) {
                // Android may have already detached the receiver.
            }
            wifiRegistered = false
        }
        if (bluetoothRegistered) {
            try {
                appContext.unregisterReceiver(bluetoothReceiver)
            } catch (_: RuntimeException) {
                // Android may have already detached the receiver.
            }
            bluetoothRegistered = false
        }
    }

    private fun wifiOn(state: Int): Boolean? = when (state) {
        WifiManager.WIFI_STATE_ENABLED -> true
        WifiManager.WIFI_STATE_DISABLED -> false
        else -> null
    }

    /** Whether the Bluetooth switch is fully on or fully off; null while turning or when unreadable. */
    private fun readBluetooth(): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            when (appContext.getSystemService(BluetoothManager::class.java)?.adapter?.state) {
                BluetoothAdapter.STATE_ON -> true
                BluetoothAdapter.STATE_OFF -> false
                else -> null
            }
        } catch (_: SecurityException) {
            // A build that still wants a permission for this. Bluetooth then stays unknown.
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun readAirplaneMode(): Boolean? = try {
        Settings.Global.getInt(appContext.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
    } catch (_: RuntimeException) {
        null
    }

    private fun readPowerSave(): Boolean? = try {
        powerManager?.isPowerSaveMode
    } catch (_: RuntimeException) {
        null
    }

    /** Switches the flashlight on or off. Needs no camera permission. Returns false if it could not. */
    fun setTorch(on: Boolean): Boolean {
        val cameraId = torchCameraId ?: return false
        return try {
            cameraManager.setTorchMode(cameraId, on)
            true
        } catch (_: CameraAccessException) {
            // The camera is in use by another app, which owns the flash for now.
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * Sets the ringer to one of `AudioManager.RINGER_MODE_*`. False when Android wants Do Not
     * Disturb access for it, which it does for a phone that is silent, and when Android let the
     * call pass and changed nothing, which it may for an app with nothing on screen.
     */
    fun setRinger(mode: Int): Boolean = try {
        audioManager.ringerMode = mode
        audioManager.ringerMode == mode
    } catch (_: RuntimeException) {
        false
    }

    /** Whether the user lets Island turn Do Not Disturb on and off. */
    val doNotDisturbAccess: Boolean
        get() = try {
            notificationManager.isNotificationPolicyAccessGranted
        } catch (_: RuntimeException) {
            false
        }

    /**
     * Turns Do Not Disturb on, letting through whoever the user's own settings let through, or
     * off. From Android 15 on this is a mode of Island's own beside the user's, and off ends only
     * that one. Before Android 15 there is a single Do Not Disturb, so the caller only ever turns
     * on one that was off. False without Do Not Disturb access.
     *
     * The answer arrives like any other change, with Android's broadcast. It is also read back
     * once the caller has returned, in case the broadcast is late or never comes.
     */
    fun setDoNotDisturb(on: Boolean): Boolean {
        try {
            if (!notificationManager.isNotificationPolicyAccessGranted) return false
            notificationManager.setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL,
            )
        } catch (_: RuntimeException) {
            // Access was taken back a moment ago, or the notification service is restarting.
            return false
        }
        mainHandler.post { if (started) updateSoundModes() }
        return true
    }

    /** The latest facts, for a listener that was only told that something changed. */
    val snapshot: DeviceSignalSnapshot get() = current

    /**
     * Sets how bright the flashlight is, from 1 to the phone's brightest level. Only while it is
     * already on, unless [turnOn] says to switch it on at that level. Needs no camera permission.
     * Returns false where the phone has one brightness only, the flashlight is off, or the camera
     * is in use.
     *
     * Android switches the flashlight off when the app that last turned it on goes away, and
     * setting a level counts as turning it on. So this is only ever called for a finger on the
     * slider, never to restore or copy a level.
     */
    fun setTorchLevel(level: Int, turnOn: Boolean = false): Boolean {
        val cameraId = torchCameraId ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || torchMaxLevel <= 1) return false
        if (current.torchEnabled != true && !turnOn) return false
        return try {
            cameraManager.turnOnTorchWithStrengthLevel(cameraId, level.coerceIn(1, torchMaxLevel))
            true
        } catch (_: CameraAccessException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun readTorchLevel(cameraId: String): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || torchMaxLevel <= 1) return null
        return try {
            cameraManager.getTorchStrengthLevel(cameraId).coerceIn(1, torchMaxLevel)
        } catch (_: CameraAccessException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** The brightest level of the flash of [cameraId], or 1 where it cannot be set or read. */
    private fun readTorchMaxLevel(cameraId: String): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return 1
        return try {
            cameraManager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)?.coerceAtLeast(1) ?: 1
        } catch (_: CameraAccessException) {
            1
        } catch (_: RuntimeException) {
            1
        }
    }

    private fun startAudioOutputs() {
        try {
            // Known before the callback is registered, so its first delivery adds nothing new
            // even if the system were to split it across several calls.
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { device ->
                describe(device)?.let { outputs[device.id] = it }
            }
            audioManager.registerAudioDeviceCallback(audioCallback, mainHandler)
            audioRegistered = true
        } catch (_: RuntimeException) {
            audioRegistered = false
        }
        publishOutputs()
    }

    /** Null for anything that is not an external output a person would recognise by name. */
    private fun describe(device: AudioDeviceInfo): AudioOutputChange? {
        if (!device.isSink) return null
        val wired = when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET -> true
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> false
            else -> {
                val lowEnergy = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET || device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
                if (!lowEnergy) return null
                false
            }
        }
        // The words come from the same rules the music card names its output by.
        val route = MediaRoute.describeOutput(device.type, device.productName?.toString(), Build.MODEL)
        val name = route.name ?: if (wired) MediaRoute.HEADPHONES else MediaRoute.BLUETOOTH
        return AudioOutputChange(
            name = name,
            kind = if (route.kind == OutputKind.SPEAKER) AudioOutputKind.SPEAKER else AudioOutputKind.HEADPHONES,
            connected = true,
            named = route.name != null && route.name != MediaRoute.HEADPHONES && route.name != MediaRoute.BLUETOOTH,
        )
    }

    private fun publishOutputs() {
        publish(current.copy(audioOutputs = outputs.values.map { it.name }.distinct()))
    }

    private fun findBackTorch(): String? = try {
        cameraManager.cameraIdList.firstOrNull { id ->
            val camera = cameraManager.getCameraCharacteristics(id)
            camera.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK &&
                camera.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    } catch (_: CameraAccessException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun updateBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else null
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
            BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
            else -> null
        }
        val full = when (status) {
            BatteryManager.BATTERY_STATUS_FULL -> true
            BatteryManager.BATTERY_STATUS_CHARGING,
            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
            else -> null
        }
        val plugType = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1).takeIf { it >= 0 }
        // Asked only when the battery reports, so it costs nothing in between.
        val remaining = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && plugType != null && plugType != 0) {
            try {
                batteryManager?.computeChargeTimeRemaining()?.takeIf { it > 0L }
            } catch (_: RuntimeException) {
                null
            }
        } else {
            null
        }
        publish(
            current.copy(
                batteryPercent = percent,
                charging = charging,
                batteryFull = full,
                plugType = plugType,
                chargeTimeRemainingMs = remaining,
            ),
        )
    }

    private fun updateSoundModes() {
        val mode = try { audioManager.ringerMode } catch (_: RuntimeException) { null }
        val focus = try {
            when (notificationManager.currentInterruptionFilter) {
                NotificationManager.INTERRUPTION_FILTER_ALL -> FocusLevel.OFF
                NotificationManager.INTERRUPTION_FILTER_PRIORITY -> FocusLevel.PRIORITY
                NotificationManager.INTERRUPTION_FILTER_ALARMS -> FocusLevel.ALARMS
                NotificationManager.INTERRUPTION_FILTER_NONE -> FocusLevel.NONE
                else -> null
            }
        } catch (_: RuntimeException) {
            null
        }
        publish(current.copy(ringerMode = mode, focus = focus))
    }

    private fun publish(next: DeviceSignalSnapshot) {
        if (next == current) return
        current = next
        if (started && !starting) onChanged(next)
    }
}
