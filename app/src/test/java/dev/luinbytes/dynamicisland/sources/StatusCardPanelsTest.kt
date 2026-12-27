package dev.luinbytes.dynamicisland.sources

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.media.AudioManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Looper
import android.provider.Settings
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandGlance.Controls
import dev.luinbytes.dynamicisland.core.IslandInteractor
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.device.FocusLevel
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.PhoneSwitch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import java.time.Duration

/** A hold on a switch of the status card, against the phone's own services where an app may use them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class)
class StatusCardPanelsTest {
    private val engine = IslandStateEngine
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val audio get() = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notifications get() = app.getSystemService(NotificationManager::class.java)
    private var bar: BarFacts? = BarFacts(battery = BarBattery(48), wifi = 3, wifiOn = true, bluetoothOn = true)
    private val pressed = ArrayList<Pair<PhoneSwitch, Int>>()

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
        IslandRuntime.lockedForTest = false
        IslandSettingsStore.setForTest(IslandSettings(haptics = false))
        GlanceSource.bar = { bar }
        GlanceSource.carrying = { true }
        GlanceSource.press = { switch, value -> pressed.add(switch to value) }
        GlanceSource.nextEvent = null
        GlanceSource.start(app)
        assertTrue(engine.setExpanded(IslandGlance.ID, true))
    }

    @After
    fun tearDown() {
        engine.collapse()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        bar = null
        GlanceSource.refresh()
        IslandRuntime.lockedForTest = null
        IslandSettingsStore.setForTest(IslandSettings())
        engine.reset()
    }

    private val panel: IslandGlance.Panel? get() = engine.readyGlance?.status?.panel

    private fun rows() = (panel!!.controls as Controls.Rows).rows.map { "${it.name}: ${it.detail}" }

    private fun chosen() = (panel!!.controls as Controls.Choices).choices.filter { it.toggle!!.on }.map { it.label }

    private fun hold(id: String) = IslandInteractor.hold(IslandGlance.ID, id)

    private fun press(id: String) = IslandInteractor.action(IslandGlance.ID, id)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun aHoldOpensOneSetOfControlsAndTheSameHoldOrTheCardClosingFoldsThemAway() {
        assertNull(panel)
        assertTrue(hold("wifi"))
        assertEquals("wifi", panel?.id)
        assertTrue(hold("sound"))
        assertEquals("sound", panel?.id)
        assertTrue(hold("sound"))
        assertNull(panel)
        hold("dnd")
        engine.collapse()
        idle()
        assertNull("the card opens again without them", panel)
        assertFalse("and with no card there is nothing to hold", hold("dnd"))
        assertTrue("a hold flips nothing", pressed.isEmpty())
    }

    @Test
    fun aTapBesideTheControlsFoldsThemAwayAndOpensNoApp() {
        hold("sound")
        IslandInteractor.tap()
        assertNull(panel)
        assertTrue(engine.snapshot.glanceOpen)
        assertNull(shadowOf(app).nextStartedActivity)
        IslandInteractor.tap()
        assertFalse("then a tap opens Island as before", engine.snapshot.glanceOpen)
    }

    @Test
    fun aTapOnAnotherSwitchStillFlipsItWithControlsOpen() {
        hold("sound")
        assertTrue(press("airplane"))
        assertEquals(listOf(PhoneSwitch.AIRPLANE to 1), pressed)
        assertEquals("sound", panel?.id)
    }

    @Test
    fun settingsPagesOpenOnlyOnAnUnlockedPhoneAndCloseTheCard() {
        hold("wifi")
        IslandRuntime.lockedForTest = true
        assertFalse(press("wifi:settings"))
        assertFalse(hold("airplane"))
        assertNull(shadowOf(app).nextStartedActivity)
        IslandRuntime.lockedForTest = false
        assertTrue(press("wifi:settings"))
        assertEquals(Settings.ACTION_WIFI_SETTINGS, shadowOf(app).nextStartedActivity.action)
        assertFalse(engine.snapshot.glanceOpen)
        assertTrue(engine.setExpanded(IslandGlance.ID, true))
        assertTrue(hold("airplane"))
        assertEquals(Settings.ACTION_AIRPLANE_MODE_SETTINGS, shadowOf(app).nextStartedActivity.action)
        assertFalse(engine.snapshot.glanceOpen)
        assertTrue("a hold never flips it", pressed.isEmpty())
    }

    @Test
    fun theThreeVolumesAreThePhonesOwn() {
        hold("sound")
        val sliders = (panel!!.controls as Controls.Sliders).sliders
        assertEquals(listOf("Media", "Ring", "Alarm"), sliders.map { it.label })
        for ((slider, stream) in sliders.zip(listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_ALARM))) {
            assertEquals(audio.getStreamMaxVolume(stream), slider.level.max)
            assertTrue(IslandInteractor.slide(IslandGlance.ID, slider.id, 3))
            assertEquals(3, audio.getStreamVolume(stream))
            assertEquals(3, (panel!!.controls as Controls.Sliders).sliders.first { it.id == slider.id }.level.value)
        }
        assertFalse("none that is not shown", IslandInteractor.slide(IslandGlance.ID, "torch", 3))
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        app.sendBroadcast(Intent("android.media.VOLUME_CHANGED_ACTION").setPackage(app.packageName))
        idle()
        assertEquals("the volume keys move it too", 5, (panel!!.controls as Controls.Sliders).sliders.first().level.value)
    }

    @Test
    @Suppress("DEPRECATION")
    fun networksHaveNamesOnlyWithTheLocationPermissionAndTheLogNeverHasThem() {
        val wifi = app.getSystemService(WifiManager::class.java)
        val cafe = ScanResult().apply { SSID = "Cafe Guest"; capabilities = "[ESS]"; level = -60 }
        val home = ScanResult().apply { SSID = "Home 5G"; capabilities = "[WPA2-PSK-CCMP][ESS]"; level = -50 }
        shadowOf(wifi).setScanResults(listOf(cafe, home))
        shadowOf(wifi.connectionInfo).setSSID("Home 5G")
        hold("wifi")
        assertEquals(listOf("Wi-Fi: Connected"), rows())
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        GlanceSource.refresh()
        assertEquals(listOf("Home 5G: Connected", "Cafe Guest: Open"), rows())
        assertFalse(IslandLog.lines().any { "Home 5G" in it || "Cafe" in it })
    }

    @Test
    fun pairedDevicesAreListedOnlyWithNearbyDevicesAllowed() {
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val car = ShadowBluetoothDevice.newInstance("00:11:22:33:44:55")
        shadowOf(car).setName("Car")
        shadowOf(adapter).setBondedDevices(setOf(car))
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        hold("bluetooth")
        assertEquals("Allow Nearby devices to see yours", (panel!!.controls as Controls.Rows).hint)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        GlanceSource.refresh()
        assertEquals(listOf("Car: Paired"), rows())
        assertFalse(IslandLog.lines().any { "Car" in it.substringAfter("glance") && "Paired" in it })
    }

    /** Android's own answer to a change of Do Not Disturb, whoever made it. */
    private fun filter(value: Int) {
        notifications.setInterruptionFilter(value)
        announceFilter()
    }

    private fun announceFilter() {
        app.sendBroadcast(Intent(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED).setPackage(app.packageName))
        idle()
        bar = bar!!.copy(doNotDisturb = notifications.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL)
        GlanceSource.refresh()
    }

    /** One story in one test: [DeviceSource] is started once per process, as on a phone. */
    @Test
    fun doNotDisturbGoesFromOneEndToAnother() {
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        DeviceSource.start(app)
        idle()
        val alarm = System.currentTimeMillis() + 5 * StatusPanels.HOUR_MS
        bar = bar!!.copy(alarmAt = alarm)
        hold("dnd")
        assertEquals(emptyList<String>(), chosen())

        assertTrue(press(StatusPanels.FOR_AN_HOUR))
        announceFilter()
        assertEquals(FocusLevel.PRIORITY, DeviceSource.focusLevel)
        assertEquals(listOf("1 hour"), chosen())
        assertTrue("Island's own, without the helper", pressed.isEmpty())

        assertTrue(press(StatusPanels.UNTIL_ALARM))
        assertEquals(listOf("Until alarm"), chosen())
        assertEquals(alarm, DeviceSource.focusShown?.endsAtMillis)

        // Without an end: the countdown goes, and the phone's own Do Not Disturb takes over.
        assertTrue(press(StatusPanels.UNTIL_OFF))
        assertEquals(listOf(PhoneSwitch.DO_NOT_DISTURB to 1), pressed)
        filter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        assertNull(DeviceSource.focusShown)
        assertEquals(listOf("Until I turn it off"), chosen())

        // Island cannot end that one, so an hour starts once the helper has turned it off.
        assertTrue(press(StatusPanels.FOR_AN_HOUR))
        assertEquals(PhoneSwitch.DO_NOT_DISTURB to 0, pressed.last())
        assertNull(DeviceSource.focusShown)
        filter(NotificationManager.INTERRUPTION_FILTER_ALL)
        announceFilter()
        assertEquals(listOf("1 hour"), chosen())

        // The switch ends what Island counts down, which the helper cannot.
        val presses = pressed.size
        assertTrue(press("dnd"))
        announceFilter()
        assertNull(DeviceSource.focusShown)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, notifications.currentInterruptionFilter)
        assertEquals(presses, pressed.size)

        shadowOf(notifications).setNotificationPolicyAccessGranted(false)
        GlanceSource.refresh()
        assertEquals(listOf("Until I turn it off"), (panel!!.controls as Controls.Choices).choices.map { it.label })
    }
}
