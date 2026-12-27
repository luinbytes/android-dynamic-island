package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandGlance.Line
import dev.luinbytes.dynamicisland.core.IslandGlance.LineKind
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.statusbar.BarBattery
import dev.luinbytes.dynamicisland.statusbar.BarFacts
import dev.luinbytes.dynamicisland.statusbar.BarRinger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words and switches of the status card for each state of the phone. */
class StatusCardTest {
    private val phone = BarFacts(battery = BarBattery(48), signal = 3, network = "5G+", carrier = "Vodafone", wifiOn = false, bluetoothOn = true)
    private val device = DeviceSignalSnapshot(plugType = 0, torchEnabled = false)

    private fun card(bar: BarFacts = phone, device: DeviceSignalSnapshot = this.device, headphones: Int? = null, waiting: Set<String> = emptySet()) =
        StatusCard.of(bar, device, headphones, alarm = null, waiting)

    private fun battery(battery: BarBattery, device: DeviceSignalSnapshot) = card(phone.copy(battery = battery), device).lines.first().detail

    private fun connection(bar: BarFacts) = card(bar).lines.first { it.kind != LineKind.BATTERY }

    @Test
    fun theBatterySaysWhenItIsFullOnlyWhereAndroidKnows() {
        val plugged = DeviceSignalSnapshot(plugType = 1)
        val charging = BarBattery(48, charging = true)
        assertEquals("Full in 40 min", battery(charging, plugged.copy(chargeTimeRemainingMs = 40 * 60_000L)))
        assertEquals("Charging", battery(charging, plugged))
        assertEquals("Fully charged", battery(BarBattery(100, charging = true), plugged))
        assertEquals("Not charging", battery(BarBattery(80), plugged))
        assertEquals("Battery Saver", battery(BarBattery(12, saver = true), device))
        assertEquals(null, battery(BarBattery(48), device))
    }

    @Test
    fun theConnectionIsTheOneThatCarriesTheData() {
        assertEquals(Line(LineKind.MOBILE, "5G+ Vodafone", "Wi-Fi off"), connection(phone))
        assertEquals(Line(LineKind.MOBILE, "5G+ mobile data", "Wi-Fi not connected"), connection(phone.copy(carrier = "", wifiOn = true)))
        assertEquals("Mobile data", connection(phone.copy(network = "", carrier = "")).name)
        assertEquals("Roaming", connection(phone.copy(roaming = true)).detail)
        assertEquals(Line(LineKind.WIFI, "Wi-Fi", "Connected"), connection(phone.copy(wifi = 3, wifiOn = true)))
        assertEquals("No internet", connection(phone.copy(wifi = 3, wifiOnline = false)).detail)
        assertEquals(Line(LineKind.AIRPLANE, "Airplane mode", "Wi-Fi off"), connection(phone.copy(airplane = true)))
        assertEquals("Wi-Fi kept on in the air", Line(LineKind.WIFI, "Wi-Fi", "Airplane mode"), connection(phone.copy(airplane = true, wifi = 3)))
        assertEquals("No service", connection(phone.copy(noService = true)).name)
        assertEquals("a tablet without Wi-Fi", "No connection", connection(BarFacts()).name)
    }

    @Test
    fun headphonesAreTheLastLine() {
        assertEquals(Line(LineKind.HEADPHONES, "Headphones", "82%"), card(headphones = 82).lines.last())
    }

    @Test
    fun theSwitchesShowWhatThePhoneSaysAndSayItInWords() {
        val on = phone.copy(ringer = BarRinger.VIBRATE, airplane = true)
        assertEquals(
            listOf("Wi-Fi Off", "Bluetooth On", "Do Not Disturb Off", "Sound Vibrate", "Flashlight On", "Airplane mode On"),
            card(on, device.copy(torchEnabled = true)).switches.map { "${it.label} ${it.toggle?.spoken}" },
        )
        assertEquals(listOf("wifi", "bluetooth", "airplane"), card().switches.filter { it.needsUnlock }.map { it.id })
        assertTrue(card().switches.all { it.enabled })
    }

    @Test
    fun oneThatCannotBePressedNowIsOff() {
        fun off(bar: BarFacts = phone, device: DeviceSignalSnapshot = this.device, waiting: Set<String> = emptySet()) =
            card(bar, device, waiting = waiting).switches.filterNot { it.enabled }.map { it.id }
        assertEquals("a camera has the flash", listOf("torch"), off(device = DeviceSignalSnapshot(torchAvailable = false)))
        assertEquals("pressed a moment ago", listOf("wifi"), off(waiting = setOf("wifi")))
        assertEquals("Android has not said", listOf("wifi", "bluetooth"), off(phone.copy(wifiOn = null, bluetoothOn = null)))
        assertEquals(listOf("sound"), off(phone.copy(doNotDisturb = true, ringer = BarRinger.SILENT)))
    }

    @Test
    fun doNotDisturbHoldsTheSound() {
        val sound = card(phone.copy(doNotDisturb = true, ringer = BarRinger.SILENT)).switches.first { it.id == StatusCard.SOUND }
        assertFalse(sound.toggle!!.on)
        assertEquals(IslandGlyph.BELL_OFF, sound.glyph)
        assertEquals("Held by Do Not Disturb", sound.toggle?.spoken)
    }
}
