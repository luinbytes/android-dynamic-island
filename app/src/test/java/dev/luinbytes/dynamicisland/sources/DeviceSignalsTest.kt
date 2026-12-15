package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import dev.luinbytes.dynamicisland.sources.device.FocusLevel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What [DeviceSignals] listens for, and that it reads a switch itself instead of believing a broadcast. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DeviceSignalsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val seen = ArrayList<DeviceSignalSnapshot>()
    private val signals = DeviceSignals(app, onAudioOutput = {}, onChanged = { seen += it })

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun send(intent: Intent) {
        app.sendBroadcast(intent)
        idle()
    }

    private fun actions(): Set<String> = shadowOf(app).registeredReceivers
        .flatMap { wrapper -> wrapper.intentFilter.actionsIterator().asSequence().toList() }
        .toSet()

    private fun adapter(): BluetoothAdapter = app.getSystemService(BluetoothManager::class.java).adapter

    private fun setBluetooth(state: Int) = shadowOf(adapter()).setState(state)

    private fun setAirplane(on: Boolean) {
        Settings.Global.putInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, if (on) 1 else 0)
    }

    private fun wifi(state: Int) = Intent(WifiManager.WIFI_STATE_CHANGED_ACTION).putExtra(WifiManager.EXTRA_WIFI_STATE, state)

    @After
    fun tearDown() {
        signals.stop()
    }

    @Test
    fun theFirstSnapshotCarriesWhereTheSwitchesStandAndIsDeliveredOnce() {
        setAirplane(true)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        signals.start()
        assertEquals(1, seen.size)
        assertEquals(true, seen.single().airplaneMode)
        assertEquals(true, seen.single().powerSave)
        assertEquals(FocusLevel.OFF, seen.single().focus)
        // Nobody asked for Wi-Fi or Bluetooth.
        assertNull(seen.single().wifiOn)
        assertNull(seen.single().bluetoothOn)
    }

    @Test
    fun airplaneModeAndBatterySaverAreReadAgainNotTakenFromTheBroadcast() {
        signals.start()
        assertEquals(false, seen.last().airplaneMode)
        assertEquals(false, seen.last().powerSave)

        // A broadcast that claims a change the phone does not have changes nothing.
        send(Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).putExtra("state", true))
        assertEquals(1, seen.size)

        setAirplane(true)
        send(Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).putExtra("state", false))
        assertEquals(true, seen.last().airplaneMode)

        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        send(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        assertEquals(true, seen.last().powerSave)
        assertEquals(3, seen.size)
    }

    @Test
    fun nothingListensForWifiOrBluetoothUntilAskedTo() {
        signals.start()
        assertFalse(WifiManager.WIFI_STATE_CHANGED_ACTION in actions())
        assertFalse(BluetoothAdapter.ACTION_STATE_CHANGED in actions())
        send(wifi(WifiManager.WIFI_STATE_DISABLED))
        send(Intent(BluetoothAdapter.ACTION_STATE_CHANGED))
        assertEquals(1, seen.size)
    }

    @Test
    fun watchingTheSwitchesReadsWhereTheyStandThenFollowsThem() {
        app.sendStickyBroadcast(wifi(WifiManager.WIFI_STATE_ENABLED))
        setBluetooth(BluetoothAdapter.STATE_ON)
        signals.start()
        signals.watchConnectivity(true)
        idle()
        assertTrue(WifiManager.WIFI_STATE_CHANGED_ACTION in actions())
        assertTrue(BluetoothAdapter.ACTION_STATE_CHANGED in actions())
        assertEquals(true, seen.last().wifiOn)
        assertEquals(true, seen.last().bluetoothOn)
        val before = seen.size

        // Turning is not a state; the last settled value stays.
        send(wifi(WifiManager.WIFI_STATE_DISABLING))
        assertEquals(before, seen.size)
        send(wifi(WifiManager.WIFI_STATE_DISABLED))
        assertEquals(false, seen.last().wifiOn)
        assertEquals(true, seen.last().bluetoothOn)
    }

    @Test
    fun aBluetoothBroadcastIsOnlyANudgeToReadTheAdapter() {
        setBluetooth(BluetoothAdapter.STATE_ON)
        signals.start()
        signals.watchConnectivity(true)
        idle()
        val before = seen.size

        // Any app can send to an exported receiver. What it claims is not believed.
        send(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF))
        assertEquals(before, seen.size)
        assertEquals(true, seen.last().bluetoothOn)

        // The real thing, even with an extra that says the opposite.
        setBluetooth(BluetoothAdapter.STATE_TURNING_OFF)
        send(Intent(BluetoothAdapter.ACTION_STATE_CHANGED))
        assertEquals(before, seen.size)
        setBluetooth(BluetoothAdapter.STATE_OFF)
        send(Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_ON))
        assertEquals(false, seen.last().bluetoothOn)
    }

    @Test
    fun turningTheWatchOffStopsListeningAndForgetsBothSwitches() {
        app.sendStickyBroadcast(wifi(WifiManager.WIFI_STATE_ENABLED))
        setBluetooth(BluetoothAdapter.STATE_ON)
        signals.watchConnectivity(true)
        signals.start()
        idle()
        // Asked for before the start: part of the one first snapshot.
        assertEquals(true, seen.first().wifiOn)
        assertEquals(true, seen.first().bluetoothOn)

        signals.watchConnectivity(false)
        assertNull(seen.last().wifiOn)
        assertNull(seen.last().bluetoothOn)
        assertFalse(WifiManager.WIFI_STATE_CHANGED_ACTION in actions())
        assertFalse(BluetoothAdapter.ACTION_STATE_CHANGED in actions())
        val after = seen.size
        send(wifi(WifiManager.WIFI_STATE_DISABLED))
        assertEquals(after, seen.size)
    }

    @Test
    fun stoppingDetachesEverything() {
        signals.watchConnectivity(true)
        signals.start()
        signals.stop()
        assertTrue(actions().none { it == WifiManager.WIFI_STATE_CHANGED_ACTION || it == BluetoothAdapter.ACTION_STATE_CHANGED })
        assertFalse(Intent.ACTION_AIRPLANE_MODE_CHANGED in actions())
    }

    @Test
    @Config(sdk = [30], application = Application::class)
    fun beforeAndroid12BluetoothIsLeftAloneBecauseItWouldNeedAPermission() {
        app.sendStickyBroadcast(wifi(WifiManager.WIFI_STATE_ENABLED))
        signals.watchConnectivity(true)
        signals.start()
        idle()
        assertEquals(true, seen.last().wifiOn)
        assertNull(seen.last().bluetoothOn)
        assertTrue(WifiManager.WIFI_STATE_CHANGED_ACTION in actions())
        assertFalse(BluetoothAdapter.ACTION_STATE_CHANGED in actions())
    }
}
