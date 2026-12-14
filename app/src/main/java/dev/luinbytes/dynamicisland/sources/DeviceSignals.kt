package dev.luinbytes.dynamicisland.sources

import android.app.NotificationManager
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
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import dev.luinbytes.dynamicisland.sources.device.AudioOutputKind

/** Read-only device facts. These do not by themselves assert an Island activity. */
internal data class DeviceSignalSnapshot(
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val batteryFull: Boolean? = null,
    /** BatteryManager.BATTERY_PLUGGED_*; 0 means running on battery. */
    val plugType: Int? = null,
    val ringerMode: Int? = null,
    val doNotDisturb: Boolean? = null,
    val torchAvailable: Boolean? = null,
    val torchEnabled: Boolean? = null,
    /** External headphones and speakers connected right now, one entry per physical device. */
    val audioOutputs: List<String> = emptyList(),
)

/** An external audio output that was plugged in, paired, unplugged or switched off. */
internal data class AudioOutputChange(val name: String, val kind: AudioOutputKind, val connected: Boolean)

internal class DeviceSignals(
    context: Context,
    private val onAudioOutput: (AudioOutputChange) -> Unit,
    private val onChanged: (DeviceSignalSnapshot) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val cameraManager = appContext.getSystemService(CameraManager::class.java)
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)
    private var started = false

    /** True while [start] gathers the first values, so they arrive as one snapshot. */
    private var starting = false
    private var receiverRegistered = false
    private var torchRegistered = false
    private var audioRegistered = false
    private var audioEnumerated = false
    private var torchCameraId: String? = null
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
            }
        }
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId) publish(current.copy(torchAvailable = true, torchEnabled = enabled))
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == torchCameraId) publish(current.copy(torchAvailable = false, torchEnabled = null))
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
            }
            // All three are sent by the system only, so nothing needs to be exported.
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
        starting = false
        onChanged(current)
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
            cameraManager.unregisterTorchCallback(torchCallback)
            torchRegistered = false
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
    }

    /** Switches the flashlight off. Needs no camera permission. Returns false if it could not. */
    fun turnTorchOff(): Boolean {
        val cameraId = torchCameraId ?: return false
        return try {
            cameraManager.setTorchMode(cameraId, false)
            true
        } catch (_: CameraAccessException) {
            // The camera is in use by another app, which owns the flash for now.
            false
        } catch (_: RuntimeException) {
            false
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
        val product = device.productName?.toString()?.trim().orEmpty()
        // A plain headphone jack has no name of its own and reports the phone's model instead.
        val unnamed = product.isEmpty() || product.equals(Build.MODEL, ignoreCase = true)
        val name = when {
            !unnamed -> product
            wired -> "Headphones"
            else -> "Bluetooth audio"
        }
        val speaker = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER) ||
            SPEAKER_WORDS.any { name.contains(it, ignoreCase = true) }
        return AudioOutputChange(
            name = name,
            kind = if (speaker) AudioOutputKind.SPEAKER else AudioOutputKind.HEADPHONES,
            connected = true,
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
        publish(current.copy(batteryPercent = percent, charging = charging, batteryFull = full, plugType = plugType))
    }

    private fun updateSoundModes() {
        val mode = try { audioManager.ringerMode } catch (_: RuntimeException) { null }
        val doNotDisturb = try {
            when (notificationManager.currentInterruptionFilter) {
                NotificationManager.INTERRUPTION_FILTER_ALL -> false
                NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                NotificationManager.INTERRUPTION_FILTER_ALARMS,
                NotificationManager.INTERRUPTION_FILTER_NONE -> true
                else -> null
            }
        } catch (_: RuntimeException) {
            null
        }
        publish(current.copy(ringerMode = mode, doNotDisturb = doNotDisturb))
    }

    private fun publish(next: DeviceSignalSnapshot) {
        if (next == current) return
        current = next
        if (started && !starting) onChanged(next)
    }

    private companion object {
        val SPEAKER_WORDS = listOf("speaker", "soundbar", "sound bar")
    }
}
