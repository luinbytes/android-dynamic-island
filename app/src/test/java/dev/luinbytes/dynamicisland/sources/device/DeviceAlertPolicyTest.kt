package dev.luinbytes.dynamicisland.sources.device

import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAlertPolicyTest {
    private val policy = DeviceAlertPolicy()
    private val on = DeviceAlertToggles()
    private var clock = 10_000L

    private fun read(
        percent: Int? = null,
        powered: Boolean? = null,
        full: Boolean? = null,
        ringer: RingerMode? = null,
        dnd: Boolean? = null,
        toggles: DeviceAlertToggles = on,
        advanceMs: Long = 5_000L,
    ): List<DeviceAlertSpec> {
        clock += advanceMs
        return policy.onReading(DeviceReading(percent, powered, full, ringer, dnd), toggles, clock)
    }

    @Test
    fun firstReadNeverAlerts() {
        assertTrue(read(percent = 8, powered = true, full = false, ringer = RingerMode.SILENT, dnd = true).isEmpty())
    }

    @Test
    fun firstReadOnBatteryBelowThresholdStaysQuiet() {
        assertTrue(read(percent = 15, powered = false).isEmpty())
        assertTrue(read(percent = 14, powered = false).isEmpty())
        // Ten was not crossed yet, so it is still due.
        assertEquals(1, read(percent = 10, powered = false).size)
    }

    @Test
    fun connectingPowerSaysChargingWithLevel() {
        read(percent = 54, powered = false, full = false)
        val alert = read(percent = 54, powered = true, full = false).single()
        assertEquals("Charging", alert.title)
        assertEquals("54%", alert.label)
        assertEquals(IslandGlyph.BOLT, alert.glyph)
        assertEquals(IslandPalette.CHARGE, alert.accent)
        assertEquals(IslandHaptic.LIGHT, alert.haptic)
        assertEquals(DeviceAlertPolicy.ID_POWER, alert.id)
        // Staying plugged in says nothing more.
        assertTrue(read(percent = 55, powered = true, full = false).isEmpty())
    }

    @Test
    fun chargingAlertRespectsItsToggle() {
        val off = on.copy(charging = false)
        read(percent = 54, powered = false)
        assertTrue(read(percent = 54, powered = true, toggles = off).isEmpty())
        // Turning the toggle back on does not replay the connection.
        assertTrue(read(percent = 55, powered = true).isEmpty())
    }

    @Test
    fun fullIsAnnouncedOncePerChargingSession() {
        read(percent = 97, powered = false, full = false)
        read(percent = 97, powered = true, full = false)
        val full = read(percent = 100, powered = true, full = true).single()
        assertEquals("Fully charged", full.title)
        assertEquals(IslandGlyph.BATTERY_FULL, full.glyph)
        // Trickle charging dips and recovers without a second banner.
        assertTrue(read(percent = 99, powered = true, full = false).isEmpty())
        assertTrue(read(percent = 100, powered = true, full = true).isEmpty())

        // A new session may say it again.
        assertTrue(read(percent = 100, powered = false, full = false).isEmpty())
        read(percent = 96, powered = false, full = false)
        assertEquals("Charging", read(percent = 96, powered = true, full = false).single().title)
        assertEquals("Fully charged", read(percent = 100, powered = true, full = false).single().title)
    }

    @Test
    fun alreadyFullAtStartIsNotAnnounced() {
        assertTrue(read(percent = 100, powered = true, full = true).isEmpty())
        assertTrue(read(percent = 100, powered = true, full = true).isEmpty())
    }

    @Test
    fun pluggingInWhileFullSaysFullInsteadOfCharging() {
        read(percent = 100, powered = false, full = false)
        assertEquals("Fully charged", read(percent = 100, powered = true, full = true).single().title)
        assertTrue(read(percent = 100, powered = true, full = true).isEmpty())
    }

    @Test
    fun lowBatteryFiresOncePerCrossing() {
        read(percent = 22, powered = false)
        assertTrue(read(percent = 21, powered = false).isEmpty())
        val twenty = read(percent = 20, powered = false).single()
        assertEquals("Low battery", twenty.title)
        assertEquals("20% remaining", twenty.subtitle)
        assertEquals(IslandPalette.WARNING, twenty.accent)
        assertEquals(IslandGlyph.BATTERY_LOW, twenty.glyph)
        assertEquals(IslandHaptic.ALERT, twenty.haptic)
        assertTrue(read(percent = 19, powered = false).isEmpty())
        assertTrue(read(percent = 11, powered = false).isEmpty())

        val ten = read(percent = 10, powered = false).single()
        assertEquals("10% remaining", ten.subtitle)
        assertEquals(IslandPalette.DANGER, ten.accent)
        assertTrue(read(percent = 9, powered = false).isEmpty())
    }

    @Test
    fun lowBatteryRearmsOnlyAfterChargingAboveTheThreshold() {
        read(percent = 21, powered = false)
        assertEquals(1, read(percent = 20, powered = false).size)

        // A short top-up that never clears twenty does not re-arm it.
        read(percent = 20, powered = true)
        read(percent = 20, powered = false)
        assertTrue(read(percent = 19, powered = false).isEmpty())

        read(percent = 19, powered = true)
        read(percent = 25, powered = true)
        read(percent = 25, powered = false)
        assertEquals(1, read(percent = 20, powered = false).size)
    }

    @Test
    fun noLowBatteryAlertWhileOnPower() {
        read(percent = 22, powered = true)
        assertTrue(read(percent = 20, powered = true).isEmpty())
        assertTrue(read(percent = 19, powered = true).isEmpty())
    }

    @Test
    fun oneDropAcrossBothThresholdsGivesOnlyTheSevereAlert() {
        read(percent = 30, powered = false)
        val alert = read(percent = 9, powered = false).single()
        assertEquals(IslandPalette.DANGER, alert.accent)
        assertTrue(read(percent = 8, powered = false).isEmpty())
    }

    @Test
    fun batteryAlertRespectsItsToggleWithoutQueueingItForLater() {
        read(percent = 21, powered = false)
        assertTrue(read(percent = 20, powered = false, toggles = on.copy(battery = false)).isEmpty())
        assertTrue(read(percent = 19, powered = false).isEmpty())
    }

    @Test
    fun unknownReadingsAreNotTransitions() {
        read(percent = 50, powered = false, ringer = RingerMode.RING, dnd = false)
        assertTrue(read().isEmpty())
        assertTrue(read(percent = 50, powered = false, ringer = RingerMode.RING, dnd = false).isEmpty())
    }

    @Test
    fun ringerTransitions() {
        read(ringer = RingerMode.RING, dnd = false)
        val vibrate = read(ringer = RingerMode.VIBRATE, dnd = false).single()
        assertEquals("Vibrate", vibrate.title)
        assertEquals(IslandGlyph.VIBRATE, vibrate.glyph)
        assertEquals(IslandPalette.WARNING, vibrate.accent)

        val silent = read(ringer = RingerMode.SILENT, dnd = false).single()
        assertEquals("Silent", silent.title)
        assertEquals(IslandGlyph.BELL_OFF, silent.glyph)
        assertEquals(IslandPalette.DANGER, silent.accent)

        val ring = read(ringer = RingerMode.RING, dnd = false).single()
        assertEquals("Ring", ring.title)
        assertEquals(IslandGlyph.BELL, ring.glyph)
        assertEquals(IslandPalette.WHITE, ring.accent)

        assertEquals(setOf(DeviceAlertPolicy.ID_RINGER), setOf(vibrate.id, silent.id, ring.id))
        assertTrue(read(ringer = RingerMode.RING, dnd = false).isEmpty())
    }

    @Test
    fun ringerAlertRespectsItsToggle() {
        read(ringer = RingerMode.RING)
        assertTrue(read(ringer = RingerMode.SILENT, toggles = on.copy(ringer = false)).isEmpty())
        assertEquals("Ring", read(ringer = RingerMode.RING).single().title)
    }

    @Test
    fun doNotDisturbTransitions() {
        read(dnd = false)
        val turnedOn = read(dnd = true).single()
        assertEquals("Do Not Disturb", turnedOn.title)
        assertEquals("On", turnedOn.subtitle)
        assertEquals(IslandGlyph.MOON, turnedOn.glyph)
        assertEquals(IslandPalette.FOCUS, turnedOn.accent)
        assertTrue(read(dnd = true).isEmpty())
        assertEquals("Off", read(dnd = false).single().subtitle)
        assertTrue(read(dnd = false, toggles = on.copy(focus = false)).isEmpty())
    }

    @Test
    fun ringerEchoOfDoNotDisturbIsNotASecondAlert() {
        read(ringer = RingerMode.RING, dnd = false)
        // Android reports the ringer as silent while Do Not Disturb is on.
        val together = read(ringer = RingerMode.SILENT, dnd = true)
        assertEquals(listOf(DeviceAlertPolicy.ID_FOCUS), together.map { it.id })

        // The same echo arriving as a separate broadcast a moment later.
        val off = read(ringer = RingerMode.SILENT, dnd = false)
        assertEquals(listOf(DeviceAlertPolicy.ID_FOCUS), off.map { it.id })
        assertTrue(read(ringer = RingerMode.RING, dnd = false, advanceMs = 200L).isEmpty())

        // A real change later on is still reported.
        assertEquals("Vibrate", read(ringer = RingerMode.VIBRATE, dnd = false).single().title)
    }

    @Test
    fun audioOutputConnectAndDisconnect() {
        val connected = policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, on, 1_000L)
        assertNotNull(connected)
        assertEquals("Pixel Buds", connected!!.title)
        assertEquals("Connected", connected.subtitle)
        assertEquals(IslandGlyph.HEADPHONES, connected.glyph)
        assertEquals(IslandPalette.INFO, connected.accent)

        val gone = policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, false, on, 60_000L)
        assertEquals("Disconnected", gone!!.subtitle)
        assertEquals(connected.id, gone.id)

        val speaker = policy.onAudioOutput("Kitchen", AudioOutputKind.SPEAKER, true, on, 90_000L)
        assertEquals(IslandGlyph.SPEAKER, speaker!!.glyph)
    }

    @Test
    fun severalSystemDevicesForOneHeadsetCollapseIntoOneAlert() {
        assertNotNull(policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, on, 1_000L))
        assertNull(policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, on, 1_300L))
        assertNull(policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, on, 2_200L))
        // Past the window it is a new event, as is a different device or direction inside it.
        assertNotNull(policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, on, 3_300L))
        assertNotNull(policy.onAudioOutput("Car", AudioOutputKind.HEADPHONES, true, on, 3_400L))
        assertNotNull(policy.onAudioOutput("Car", AudioOutputKind.HEADPHONES, false, on, 3_500L))
    }

    @Test
    fun audioAlertRespectsItsToggle() {
        val off = on.copy(audio = false)
        assertNull(policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, off, 1_000L))
        // The second system device of the same connection must not slip through afterwards.
        assertNull(policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, on, 1_200L))
    }
}
