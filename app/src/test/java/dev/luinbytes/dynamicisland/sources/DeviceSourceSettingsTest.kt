package dev.luinbytes.dynamicisland.sources

import android.app.Application
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertPolicy
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A pop up of the phone's own goes the moment its switch in the app is turned off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DeviceSourceSettingsTest {
    private val engine = IslandStateEngine
    private val popUps = IslandSamples.devicePopUps(modesEra = true)
    private val all = IslandSettings(
        chargingAlerts = true, batteryAlerts = true, ringerAlerts = true, focusAlerts = true,
        audioDeviceAlerts = true, batterySaverAlerts = true, airplaneAlerts = true, connectivityAlerts = true,
    )

    private fun popUp(name: String): IslandAlert = popUps.getValue(name)

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
    }

    @After
    fun tearDown() {
        engine.reset()
    }

    @Test
    fun thePopUpOnScreenGoesWithItsSwitch() {
        val ringer = popUp("ringer-silent")
        assertEquals(DeviceAlertPolicy.ID_RINGER, ringer.id)
        engine.postAlert(ringer)
        assertEquals(ringer.id, engine.snapshot.alert?.id)

        // Some other switch: it stays.
        DeviceSource.onSettingsChanged(all, all.copy(focusAlerts = false))
        assertEquals(ringer.id, engine.snapshot.alert?.id)

        DeviceSource.onSettingsChanged(all, all.copy(ringerAlerts = false))
        assertNull(engine.snapshot.alert)
    }

    @Test
    fun oneThatWaitsItsTurnGoesToo() {
        engine.postAlert(popUp("ringer-silent"))
        engine.postAlert(popUp("focus-on"))
        engine.postAlert(popUp("saver-on"))
        assertEquals(3, engine.alerts.size)

        DeviceSource.onSettingsChanged(all, all.copy(focusAlerts = false))
        assertEquals(DeviceAlertPolicy.ID_RINGER, engine.snapshot.alert?.id)
        assertEquals(listOf(DeviceAlertPolicy.ID_RINGER, DeviceAlertPolicy.ID_SAVER), engine.alerts.map { it.id })

        // Switching one on, or leaving it off, takes nothing away.
        DeviceSource.onSettingsChanged(all.copy(batterySaverAlerts = false), all)
        DeviceSource.onSettingsChanged(all.copy(batterySaverAlerts = false), all.copy(batterySaverAlerts = false))
        assertEquals(2, engine.alerts.size)
    }

    @Test
    fun airplaneModeAndTheTwoRadiosShareAPlaceButNotASwitch() {
        val airplane = popUp("airplane-on")
        val wifi = popUp("wifi-off")
        assertEquals(DeviceAlertPolicy.ID_CONNECTION, airplane.id)
        assertEquals(DeviceAlertPolicy.ID_CONNECTION, wifi.id)

        engine.postAlert(airplane)
        DeviceSource.onSettingsChanged(all, all.copy(connectivityAlerts = false))
        assertEquals("the radios' switch leaves airplane mode alone", airplane.id, engine.snapshot.alert?.id)
        DeviceSource.onSettingsChanged(all, all.copy(airplaneAlerts = false))
        assertNull(engine.snapshot.alert)

        engine.postAlert(wifi)
        DeviceSource.onSettingsChanged(all, all.copy(airplaneAlerts = false))
        assertEquals(wifi.id, engine.snapshot.alert?.id)
        DeviceSource.onSettingsChanged(all, all.copy(connectivityAlerts = false))
        assertNull(engine.snapshot.alert)

        val bluetooth = popUp("bluetooth-on")
        engine.postAlert(bluetooth)
        DeviceSource.onSettingsChanged(all, all.copy(connectivityAlerts = false))
        assertNull(engine.snapshot.alert)
    }
}
