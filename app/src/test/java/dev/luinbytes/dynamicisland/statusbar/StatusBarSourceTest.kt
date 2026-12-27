package dev.luinbytes.dynamicisland.statusbar

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35], application = Application::class)
class StatusBarSourceTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private var changes = 0

    @After
    fun stop() = StatusBarSource.stop()

    private fun send(intent: Intent) {
        app.sendBroadcast(intent)
        ShadowLooper.idleMainLooper()
    }

    private fun battery(level: Int, plugged: Boolean) = Intent(Intent.ACTION_BATTERY_CHANGED)
        .putExtra(BatteryManager.EXTRA_LEVEL, level)
        .putExtra(BatteryManager.EXTRA_SCALE, 100)
        .putExtra(BatteryManager.EXTRA_PLUGGED, if (plugged) BatteryManager.BATTERY_PLUGGED_AC else 0)
        .putExtra(BatteryManager.EXTRA_STATUS, if (plugged) BatteryManager.BATTERY_STATUS_CHARGING else BatteryManager.BATTERY_STATUS_DISCHARGING)

    @Test
    fun followsThePhoneOnlyWhileStarted() {
        StatusBarSource.start(app) { changes++ }
        assertTrue(StatusBarSource.facts.time.isNotEmpty())

        send(battery(30, plugged = true))
        assertEquals(BarBattery(30, charging = true), StatusBarSource.facts.battery)
        send(battery(31, plugged = false))
        assertEquals(BarBattery(31), StatusBarSource.facts.battery)

        val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        send(Intent(AudioManager.RINGER_MODE_CHANGED_ACTION))
        assertEquals(BarRinger.VIBRATE, StatusBarSource.facts.ringer)
        assertTrue(changes >= 3)

        StatusBarSource.stop()
        val before = changes
        send(battery(50, plugged = false))
        assertEquals(before, changes)
        assertEquals(BarFacts(), StatusBarSource.facts)
        assertTrue(shadowOf(app).registeredReceivers.none { it.broadcastReceiver.javaClass.name.contains("StatusBarSource") })
    }

    @Test
    fun theCardsFactsComeWithoutAPermission() {
        val alarms = app.getSystemService(AlarmManager::class.java)
        alarms.setAlarmClock(AlarmManager.AlarmClockInfo(1_900_000_000_000L, null), PendingIntent.getBroadcast(app, 0, Intent("ring"), PendingIntent.FLAG_IMMUTABLE))
        StatusBarSource.start(app) { changes++ }
        assertEquals(1_900_000_000_000L, StatusBarSource.facts.alarmAt)

        fun wifi(state: Int) = send(Intent(WifiManager.WIFI_STATE_CHANGED_ACTION).putExtra(WifiManager.EXTRA_WIFI_STATE, state))
        wifi(WifiManager.WIFI_STATE_ENABLED)
        assertEquals(true, StatusBarSource.facts.wifiOn)
        wifi(WifiManager.WIFI_STATE_DISABLING)
        assertEquals("on until it is off", true, StatusBarSource.facts.wifiOn)
        wifi(WifiManager.WIFI_STATE_DISABLED)
        assertEquals(false, StatusBarSource.facts.wifiOn)

        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        for ((state, on) in listOf(BluetoothAdapter.STATE_ON to true, BluetoothAdapter.STATE_TURNING_OFF to true, BluetoothAdapter.STATE_OFF to false)) {
            shadowOf(adapter).setState(state)
            send(Intent(BluetoothAdapter.ACTION_STATE_CHANGED))
            assertEquals("state $state", on, StatusBarSource.facts.bluetoothOn)
        }
    }
}
