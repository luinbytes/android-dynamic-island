package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandGlance.Controls
import dev.luinbytes.dynamicisland.core.IslandGlance.Panel
import dev.luinbytes.dynamicisland.core.UNLOCK_TO_SEE
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.sources.device.FocusSession
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the controls behind a held switch say, for each state of the phone. */
class StatusPanelsTest {
    private val phone = BarFacts(wifi = 3, wifiOn = true, bluetoothOn = true)

    private fun rows(panel: Panel) = (panel.controls as Controls.Rows).rows.map { "${it.name}: ${it.detail}" }

    private fun hint(panel: Panel) = (panel.controls as Controls.Rows).hint

    private fun choices(panel: Panel) = (panel.controls as Controls.Choices).choices.map { it.label + if (it.toggle!!.on) " *" else "" }

    @Test
    fun theTorchDimsOnlyWhereItsFlashCan() {
        val dims = DeviceSignalSnapshot(torchEnabled = true, torchLevel = 27, torchMaxLevel = 45)
        val panel = StatusPanels.torch(dims)
        assertEquals("60%", panel.value)
        val slider = (panel.controls as Controls.Sliders).sliders.single()
        assertEquals(27, slider.level.value)
        assertEquals("never dragged to off", 1, slider.min)
        assertEquals("Off", StatusPanels.torch(dims.copy(torchEnabled = false, torchLevel = null)).value)
        assertEquals("This phone can't dim its torch", hint(StatusPanels.torch(DeviceSignalSnapshot(torchEnabled = true))))
        assertEquals("a camera has the flash", "The torch can't be used right now", hint(StatusPanels.torch(dims.copy(torchEnabled = null))))
    }

    @Test
    fun theNetworkInUseIsFirstThenTheSavedThenTheStrongest() {
        val nearby = listOf(
            NearbyNetwork("Neighbour", -50, open = false),
            NearbyNetwork("Home 2.4", -70, open = false),
            NearbyNetwork("Home 5G", -80, open = false),
            NearbyNetwork("Cafe Guest", -60, open = true),
            NearbyNetwork("Neighbour", -55, open = false),
            NearbyNetwork("", -40, open = true),
            NearbyNetwork("Far", -90, open = false),
        )
        val panel = StatusPanels.wifi(phone, WifiNames.Known("Home 5G", nearby, setOf("Home 5G", "Home 2.4", "Office")))
        assertEquals(listOf("Home 5G: Connected", "Home 2.4: Saved", "Neighbour: Secured", "Cafe Guest: Open"), rows(panel))
        assertNull(hint(panel))
    }

    @Test
    fun withoutNamesTheWifiSaysWhereItStandsAndWhatIsMissing() {
        fun said(names: WifiNames, bar: BarFacts = phone) = StatusPanels.wifi(bar, names).let { rows(it) to hint(it) }
        assertEquals(listOf("Wi-Fi: Connected") to "Allow Location to see network names", said(WifiNames.NotAllowed))
        assertEquals(listOf("Wi-Fi: Not connected") to "Turn on Location to see network names", said(WifiNames.LocationOff, phone.copy(wifi = null)))
        assertEquals(listOf("Wi-Fi: Connected") to "Android names no networks right now", said(WifiNames.Known(null, emptyList(), emptySet())))
        assertEquals(emptyList<String>() to "Wi-Fi is off", said(WifiNames.NotAllowed, phone.copy(wifi = null, wifiOn = false)))
    }

    @Test
    fun connectedDevicesComeFirstAndTheRestAreCounted() {
        fun device(name: String, connected: Boolean = false, percent: Int? = null) = PairedDevice(name, connected, audio = true, percent = percent)
        val few = listOf(device("Car"), device("Pixel Buds Pro", connected = true, percent = 82), device("Pixel Watch", connected = true))
        assertEquals(
            listOf("Pixel Buds Pro: Connected \u00B7 82%", "Pixel Watch: Connected", "Car: Paired"),
            rows(StatusPanels.bluetooth(phone, few)),
        )
        val many = StatusPanels.bluetooth(phone, few + device("Desk") + device("Tablet"))
        assertEquals(3, rows(many).size)
        assertEquals("2 more in Settings", hint(many))
        assertEquals("Allow Nearby devices to see yours", hint(StatusPanels.bluetooth(phone, null)))
        assertEquals("No paired devices", hint(StatusPanels.bluetooth(phone, emptyList())))
        assertEquals("Bluetooth is off", hint(StatusPanels.bluetooth(phone.copy(bluetoothOn = false), few)))
    }

    @Test
    fun doNotDisturbOffersOnlyWhatIslandCanEndAndMarksWhatRuns() {
        val now = 1_000_000L
        val alarm = now + 5 * StatusPanels.HOUR_MS
        assertEquals(listOf("Until I turn it off *"), choices(StatusPanels.doNotDisturb(true, null, timed = false, alarmAt = alarm)))
        assertEquals(listOf("1 hour", "Until I turn it off"), choices(StatusPanels.doNotDisturb(false, null, timed = true, alarmAt = null)))
        val hour = FocusSession(now, now + StatusPanels.HOUR_MS + 3, seenOn = true)
        assertEquals(listOf("1 hour *", "Until I turn it off", "Until alarm"), choices(StatusPanels.doNotDisturb(true, hour, timed = true, alarmAt = alarm)))
        val untilAlarm = FocusSession(now, alarm, seenOn = true)
        assertEquals(listOf("1 hour", "Until I turn it off", "Until alarm *"), choices(StatusPanels.doNotDisturb(true, untilAlarm, timed = true, alarmAt = alarm)))
    }

    @Test
    fun aLockedPhoneNamesNoNetworkOrDeviceAndLinksNowhere() {
        fun locked(panel: Panel) = IslandGlance("Sun 27 Dec", status = IslandGlance.Status(null, emptyList(), emptyList(), phone, panel))
            .source(1L).content.forDisplay(locked = true).glance!!.status!!.panel!!
        for (panel in listOf(
            StatusPanels.wifi(phone, WifiNames.Known("Home 5G", emptyList(), emptySet())),
            StatusPanels.bluetooth(phone, listOf(PairedDevice("Car", connected = true, audio = true))),
        )) {
            assertEquals(Panel(panel.id, panel.title, Controls.Rows(hint = UNLOCK_TO_SEE), needsUnlock = true), locked(panel))
        }
        val focus = StatusPanels.doNotDisturb(false, null, timed = true, alarmAt = null)
        assertEquals("the choices stay, as its switch does", focus.copy(settings = null), locked(focus))
    }
}
