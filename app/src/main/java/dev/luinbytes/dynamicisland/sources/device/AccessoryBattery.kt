package dev.luinbytes.dynamicisland.sources.device

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import dev.luinbytes.dynamicisland.core.IslandLog

/**
 * Hears the battery level a Bluetooth headset reports to the phone, for the one pop up that says
 * the headset connected. Optional and off until the user asks for it.
 *
 * What it rests on, plainly:
 * - Android has no documented way to ask a headset for its battery. The Bluetooth app announces
 *   a level with a broadcast that the SDK does not list, so it is named here by its text. It may
 *   stop arriving on any Android release, and then the pop up simply says "Connected" as before.
 * - Hearing it needs the Nearby devices permission (`BLUETOOTH_CONNECT`), which also lets an app
 *   see paired devices. This class uses it for nothing but the level, and Island never connects
 *   to or disconnects anything and calls no hidden method. The one place that lists them is the
 *   status card's Bluetooth controls, see [dev.luinbytes.dynamicisland.sources.PanelPhone].
 * - One level per device. Left, right and case levels are kept by the system for itself: no
 *   public class in `android.bluetooth` or `android.companion` has a battery member, and the one
 *   public headset broadcast for vendor AT commands relays commands that carry a single level.
 * - Nothing is stored and the device's name never reaches the log.
 *
 * Android 12 and newer only. Main thread only.
 */
// Every call that needs the permission is inside a try that expects to be refused.
@SuppressLint("MissingPermission")
internal class AccessoryBattery(
    context: Context,
    private val onLevel: (name: String, percent: Int) -> Unit,
) {
    private val appContext = context.applicationContext
    private var registered = false

    /** How many usable levels arrived since listening began, for the diagnostics. */
    var heard = 0
        private set

    /** True while the receiver is registered. */
    val listening: Boolean get() = registered

    /**
     * Android asks for an exported receiver to hear the Bluetooth app, so another app could send
     * a made up level to this one. It therefore takes only a level for a device that is paired
     * with this phone, and the worst a forgery can then do is put a wrong number on a pop up
     * that names a headset the user has just connected.
     */
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_BATTERY_LEVEL_CHANGED) return
            val raw = intent.getIntExtra(EXTRA_BATTERY_LEVEL, UNKNOWN)
            val percent = level(raw)
            val device = device(intent)
            val name = device?.let(::nameOf)
            val paired = device?.let(::paired) == true
            // The level and whether a name came with it. Never the name or the address.
            IslandLog.log(
                "device",
                "accessory battery broadcast level=$raw usable=${percent != null} hasDevice=${device != null} " +
                    "paired=$paired hasName=${name != null}",
            )
            if (percent == null || name == null || !paired) return
            heard++
            onLevel(name, percent)
        }
    }

    /** Starts or stops listening. Safe to call again with the same answer. */
    fun watch(wanted: Boolean) {
        if (wanted == registered) return
        if (!wanted) {
            try {
                appContext.unregisterReceiver(receiver)
            } catch (_: RuntimeException) {
                // Android may have already detached the receiver.
            }
            registered = false
            IslandLog.log("device", "accessory battery watch off")
            return
        }
        heard = 0
        registered = try {
            val filter = IntentFilter(ACTION_BATTERY_LEVEL_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
            true
        } catch (error: RuntimeException) {
            IslandLog.log("device", "accessory battery watch FAILED: ${IslandLog.failure(error)}")
            false
        }
        IslandLog.log("device", "accessory battery watch on listening=$registered sdk=${Build.VERSION.SDK_INT}")
    }

    private fun device(intent: Intent): BluetoothDevice? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    } catch (_: RuntimeException) {
        // A parcel that is not what it claims to be.
        null
    }

    /** The name the user gave the device, or else its own. Null without the permission. */
    private fun nameOf(device: BluetoothDevice): String? = try {
        val alias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) device.alias else null
        (alias?.takeIf { it.isNotBlank() } ?: device.name)?.trim()?.takeIf { it.isNotEmpty() }
    } catch (_: SecurityException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun paired(device: BluetoothDevice): Boolean = try {
        device.bondState == BluetoothDevice.BOND_BONDED
    } catch (_: SecurityException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    companion object {
        /** Not in the SDK: the Bluetooth app sends it when a connected device reports its battery. */
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
        private const val UNKNOWN = -1

        /** Before Android 12 the same broadcast wants the old Bluetooth permission, which Island does not take. */
        val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        /** A level worth showing. Android sends -1 for "not known", among other things when a device leaves. */
        fun level(raw: Int): Int? = raw.takeIf { it in 0..100 }

        /** Whether to listen at all: only on a phone that can, only when asked, only when allowed. */
        fun wanted(sdk: Int, setting: Boolean, audioAlerts: Boolean, permitted: Boolean): Boolean =
            sdk >= Build.VERSION_CODES.S && setting && audioAlerts && permitted

        /** Whether the user has allowed Nearby devices. Always false before Android 12. */
        fun permitted(context: Context): Boolean = supported && try {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } catch (_: RuntimeException) {
            false
        }
    }
}
