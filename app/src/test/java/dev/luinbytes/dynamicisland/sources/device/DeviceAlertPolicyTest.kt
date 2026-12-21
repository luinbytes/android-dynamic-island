package dev.luinbytes.dynamicisland.sources.device

import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        // The plug in banner now waits for the battery to say it takes charge. These readings
        // are of a phone that says so in the same breath as the plug, unless a test says otherwise.
        charging: Boolean? = powered,
        focus: FocusLevel? = dnd?.let { if (it) FocusLevel.PRIORITY else FocusLevel.OFF },
        airplane: Boolean? = null,
        saver: Boolean? = null,
        wifi: Boolean? = null,
        bluetooth: Boolean? = null,
        to: DeviceAlertPolicy = policy,
    ): List<DeviceAlertSpec> {
        clock += advanceMs
        val reading = DeviceReading(
            batteryPercent = percent,
            powered = powered,
            batteryFull = full,
            ringer = ringer,
            focus = focus,
            charging = charging,
            airplaneMode = airplane,
            powerSave = saver,
            wifiOn = wifi,
            bluetoothOn = bluetooth,
        )
        return to.onReading(reading, toggles, clock)
    }

    private fun settle(toggles: DeviceAlertToggles = on, afterMs: Long = DeviceAlertPolicy.SETTLE_MS): DeviceAlertSpec? {
        clock += afterMs
        return policy.onSettle(toggles, clock)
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
        // Re pinned: the ringer pop ups were one word, which left the far side of the camera
        // empty. They now name the ringer and carry how it is set as their value.
        assertEquals("Ringer", vibrate.title)
        assertEquals("Vibrate", vibrate.label)
        assertEquals(IslandGlyph.VIBRATE, vibrate.glyph)
        assertEquals(IslandPalette.WARNING, vibrate.accent)

        val silent = read(ringer = RingerMode.SILENT, dnd = false).single()
        assertEquals("Ringer", silent.title)
        assertEquals("Silent", silent.label)
        assertEquals(IslandGlyph.BELL_OFF, silent.glyph)
        assertEquals(IslandPalette.DANGER, silent.accent)

        val ring = read(ringer = RingerMode.RING, dnd = false).single()
        assertEquals("Ringer", ring.title)
        assertEquals("On", ring.label)
        assertEquals(IslandGlyph.BELL, ring.glyph)
        assertEquals(IslandPalette.WHITE, ring.accent)

        assertEquals(setOf(DeviceAlertPolicy.ID_RINGER), setOf(vibrate.id, silent.id, ring.id))
        assertTrue(read(ringer = RingerMode.RING, dnd = false).isEmpty())
    }

    @Test
    fun ringerAlertRespectsItsToggle() {
        read(ringer = RingerMode.RING)
        assertTrue(read(ringer = RingerMode.SILENT, toggles = on.copy(ringer = false)).isEmpty())
        assertEquals("On", read(ringer = RingerMode.RING).single().label)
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
        val turnedOff = read(dnd = false).single()
        assertEquals("Off", turnedOff.subtitle)
        // Accent is for what is on. "Off" in purple would be colour outside the brief's rule.
        assertEquals(IslandPalette.WHITE, turnedOff.accent)
        assertTrue(read(dnd = false, toggles = on.copy(focus = false)).isEmpty())
    }

    @Test
    fun focusLevelsAreNamedAndALevelToLevelChangeAlertsOnce() {
        read(focus = FocusLevel.OFF)
        val alarms = read(focus = FocusLevel.ALARMS).single()
        assertEquals("Do Not Disturb", alarms.title)
        assertEquals("Alarms only", alarms.subtitle)
        assertEquals(IslandPalette.FOCUS, alarms.accent)
        assertEquals(DeviceAlertPolicy.ID_FOCUS, alarms.id)
        assertTrue(read(focus = FocusLevel.ALARMS).isEmpty())

        val silence = read(focus = FocusLevel.NONE).single()
        assertEquals("Total silence", silence.subtitle)
        assertEquals("On", read(focus = FocusLevel.PRIORITY).single().subtitle)
        // A filter Android does not explain leaves everything as it was.
        assertTrue(read(focus = null).isEmpty())
        assertTrue(read(focus = FocusLevel.PRIORITY).isEmpty())
        assertEquals("Off", read(focus = FocusLevel.OFF).single().subtitle)
    }

    @Test
    fun fromAndroid15OnThePopUpSaysModeBecauseAndroidDoesNotSayWhichOne() {
        val modes = DeviceAlertPolicy(modesEra = true)
        read(focus = FocusLevel.OFF, to = modes)
        val started = read(focus = FocusLevel.PRIORITY, to = modes).single()
        // Re pinned: "Mode On" did not say what changed. The plain on and off are now "Modes",
        // as the phone's settings call them, and Do Not Disturb's own two levels keep its name.
        assertEquals("Modes", started.title)
        assertEquals("On", started.subtitle)
        assertEquals(IslandGlyph.MOON, started.glyph)
        val silence = read(focus = FocusLevel.NONE, to = modes).single()
        assertEquals("Do Not Disturb", silence.title)
        assertEquals("Total silence", silence.subtitle)
        val alarms = read(focus = FocusLevel.ALARMS, to = modes).single()
        assertEquals("Do Not Disturb", alarms.title)
        assertEquals("Alarms only", alarms.subtitle)
        val ended = read(focus = FocusLevel.OFF, to = modes).single()
        assertEquals("the Off that ends a Do Not Disturb level", "Do Not Disturb", ended.title)
        assertEquals("Off", ended.subtitle)
        assertEquals(IslandPalette.WHITE, ended.accent)
        read(focus = FocusLevel.PRIORITY, to = modes)
        assertEquals("the Off that ends a mode", "Modes", read(focus = FocusLevel.OFF, to = modes).single().title)
    }

    @Test
    fun whatIslandTurnsOnItselfIsNotNewsButItsEndIsNamed() {
        val modes = DeviceAlertPolicy(modesEra = true)
        read(focus = FocusLevel.OFF, to = modes)
        // The countdown in the pill says it is on, so the pop up does not.
        modes.islandSwitchesFocus(clock)
        assertTrue(read(focus = FocusLevel.PRIORITY, advanceMs = 300L, to = modes).isEmpty())
        // When it is Island's own that ends, Island knows it was Do Not Disturb, not some mode.
        modes.islandSwitchesFocus(clock)
        val ended = read(focus = FocusLevel.OFF, advanceMs = 300L, to = modes).single()
        assertEquals("Do Not Disturb", ended.title)
        assertEquals("Off", ended.subtitle)
        // Whatever the user does next is theirs again: a mode, said as usual.
        assertEquals("Modes", read(focus = FocusLevel.PRIORITY, advanceMs = 300L, to = modes).single().title)
        // And a request Android never carried out does not swallow a change long after it.
        modes.islandSwitchesFocus(clock)
        assertEquals("Modes", read(focus = FocusLevel.OFF, to = modes).single().title)
    }

    @Test
    fun ringerEchoOfALevelToLevelChangeIsNotASecondAlert() {
        read(ringer = RingerMode.SILENT, focus = FocusLevel.PRIORITY)
        // Total silence to off, with the ringer following in its own broadcast a moment later.
        assertEquals(listOf(DeviceAlertPolicy.ID_FOCUS), read(ringer = RingerMode.SILENT, focus = FocusLevel.NONE).map { it.id })
        assertEquals(listOf(DeviceAlertPolicy.ID_FOCUS), read(ringer = RingerMode.SILENT, focus = FocusLevel.ALARMS).map { it.id })
        assertTrue(read(ringer = RingerMode.VIBRATE, focus = FocusLevel.ALARMS, advanceMs = 300L).isEmpty())
        // Past the window the ringer speaks for itself again.
        assertEquals("On", read(ringer = RingerMode.RING, focus = FocusLevel.ALARMS).single().label)
    }

    // Charging: the plug in banner waits for the battery.

    @Test
    fun connectingWithTheBatteryAlreadyChargingSaysChargingAtOnce() {
        read(percent = 54, powered = false, full = false)
        assertEquals("Charging", read(percent = 54, powered = true, full = false, charging = true).single().title)
        assertFalse(policy.awaitingSettle)
        assertNull(settle())
    }

    @Test
    fun connectingBeforeTheBatteryChargesWaitsThenSaysChargingOnce() {
        read(percent = 54, powered = false, full = false)
        // The plug is in; the status still says discharging, as it does for a moment on most phones.
        assertTrue(read(percent = 54, powered = true, full = false, charging = false).isEmpty())
        assertTrue(policy.awaitingSettle)
        val alert = read(percent = 54, powered = true, full = false, charging = true, advanceMs = 400L).single()
        assertEquals("Charging", alert.title)
        assertEquals("54%", alert.label)
        assertEquals(IslandPalette.CHARGE, alert.accent)
        assertFalse(policy.awaitingSettle)
        // The deadline passing afterwards adds nothing.
        assertNull(settle())
        assertTrue(read(percent = 55, powered = true, full = false, charging = true).isEmpty())
    }

    @Test
    fun aPhoneThatHoldsItsChargeSaysNotChargingOnceTheWaitIsOver() {
        read(percent = 80, powered = false, full = false)
        assertTrue(read(percent = 80, powered = true, full = false, charging = false).isEmpty())
        val alert = settle()!!
        assertEquals("Not charging", alert.title)
        assertEquals("80%", alert.label)
        assertEquals(IslandGlyph.BOLT, alert.glyph)
        assertEquals(IslandPalette.WHITE, alert.accent)
        assertEquals(DeviceAlertPolicy.ID_POWER, alert.id)
        // Only once, and not again when the hold ends later.
        assertNull(settle())
        assertFalse(policy.awaitingSettle)
        assertTrue(read(percent = 80, powered = true, full = false, charging = true).isEmpty())
        assertTrue(read(percent = 80, powered = true, full = false, charging = false).isEmpty())
    }

    @Test
    fun aBatteryThatNeverReportsItsStatusStillSaysCharging() {
        read(percent = 40, powered = false)
        assertTrue(read(percent = 40, powered = true, charging = null).isEmpty())
        // Nothing said it is not charging, and the plug is in.
        assertEquals("Charging", settle()!!.title)
    }

    @Test
    fun unpluggingBeforeTheWaitIsOverSaysNothing() {
        read(percent = 54, powered = false)
        assertTrue(read(percent = 54, powered = true, charging = false).isEmpty())
        assertTrue(read(percent = 54, powered = false, charging = false, advanceMs = 500L).isEmpty())
        assertFalse(policy.awaitingSettle)
        assertNull(settle())
    }

    @Test
    fun chargingAlertsOffSilencesTheWaitAsWell() {
        val off = on.copy(charging = false)
        read(percent = 54, powered = false)
        assertTrue(read(percent = 54, powered = true, charging = false, toggles = off).isEmpty())
        assertNull(settle(off))
        assertNull(settle())

        read(percent = 54, powered = false)
        assertTrue(read(percent = 54, powered = true, charging = false, toggles = off).isEmpty())
        assertTrue(read(percent = 54, powered = true, charging = true, toggles = off, advanceMs = 300L).isEmpty())
        assertNull(settle())
    }

    @Test
    fun aFullBatteryPluggedInBeforeItsStatusSettlesSaysFullAndNothingElse() {
        read(percent = 100, powered = false, full = false)
        assertEquals("Fully charged", read(percent = 100, powered = true, full = false, charging = false).single().title)
        assertNull(settle())
    }

    @Test
    fun fullInSaysTheTimeLeftInWholeMinutesAndHours() {
        assertNull(fullIn(null))
        assertNull(fullIn(-1L))
        assertNull(fullIn(0L))
        assertNull(fullIn(59_000L))
        assertEquals("Full in 1 min", fullIn(60_000L))
        assertEquals("Full in 43 min", fullIn(43 * 60_000L))
        // Rounded up: a minute that has started is still to come.
        assertEquals("Full in 43 min", fullIn(42 * 60_000L + 1L))
        assertEquals("Full in 1 hr", fullIn(60 * 60_000L))
        assertEquals("Full in 1 hr", fullIn(59 * 60_000L + 30_000L))
        assertEquals("Full in 1 hr 12 min", fullIn(72 * 60_000L))
        assertEquals("Full in 2 hr", fullIn(120 * 60_000L))
    }

    @Test
    fun chargingCardSaysThePercentageOnceAndTheTimeLeftWhenKnown() {
        val card = chargingContent(percent = 62, full = false, charging = true, wireless = false, remainingMs = 43 * 60_000L)
        assertEquals("Charging", card.title)
        assertEquals("Full in 43 min", card.subtitle)
        assertEquals(IslandAccessory.Label("62%"), card.accessory)
        assertEquals(IslandProgress.Fraction(0.62f), card.progress)
        assertEquals(IslandPalette.CHARGE, card.accent)
        assertNull(card.details)

        val pad = chargingContent(percent = 62, full = false, charging = true, wireless = true, remainingMs = null)
        assertEquals("Wireless", pad.details?.headerText)
        assertNull("no estimate, no line", pad.subtitle)

        val holding = chargingContent(percent = 80, full = false, charging = false, wireless = false, remainingMs = 10 * 60_000L)
        assertEquals("Not charging", holding.title)
        assertNull("a phone that holds has no time until full", holding.subtitle)
        assertEquals(IslandPalette.WHITE, holding.accent)

        val full = chargingContent(percent = 100, full = false, charging = false, wireless = false, remainingMs = 5 * 60_000L)
        assertEquals("Fully charged", full.title)
        assertNull(full.subtitle)
        assertEquals("Fully charged", chargingContent(99, full = true, charging = true, wireless = false, remainingMs = null).title)

        // An unknown status is not a reason to say "Not charging".
        assertEquals("Charging", chargingContent(50, full = false, charging = null, wireless = false, remainingMs = null).title)
        assertEquals(IslandAccessory.Glyph(IslandGlyph.BOLT), chargingContent(null, false, true, false, null).accessory)
    }

    // Airplane mode and Battery Saver.

    @Test
    fun airplaneModeAlertsOncePerChangeAndNeverForTheStateItFinds() {
        assertTrue(read(airplane = true).isEmpty())
        assertTrue(read(airplane = true).isEmpty())
        val off = read(airplane = false).single()
        assertEquals("Airplane mode", off.title)
        assertEquals("Off", off.label)
        assertNull(off.subtitle)
        assertEquals(IslandGlyph.AIRPLANE, off.glyph)
        assertEquals(IslandPalette.WHITE, off.accent)
        assertEquals(IslandHaptic.LIGHT, off.haptic)
        assertEquals(3_000L, off.durationMillis)
        assertEquals(DeviceAlertPolicy.ID_CONNECTION, off.id)

        val turnedOn = read(airplane = true).single()
        assertEquals("On", turnedOn.label)
        assertEquals(IslandPalette.AIRPLANE, turnedOn.accent)
        assertTrue(read(airplane = true).isEmpty())
    }

    @Test
    fun anUnknownSwitchIsNotAChange() {
        assertTrue(read(airplane = null, saver = null, wifi = null, bluetooth = null).isEmpty())
        assertTrue(read(airplane = false, saver = false, wifi = true, bluetooth = true).isEmpty())
        assertTrue(read().isEmpty())
        assertTrue(read(airplane = false, saver = false, wifi = true, bluetooth = true).isEmpty())
    }

    @Test
    fun airplaneAndSaverAlertsRespectTheirTogglesAndStillTrackState() {
        val off = on.copy(airplane = false, batterySaver = false)
        read(airplane = false, saver = false)
        assertTrue(read(airplane = true, saver = true, toggles = off).isEmpty())
        // Back on: the change that was not shown is not replayed, the next one is.
        assertTrue(read(airplane = true, saver = true).isEmpty())
        assertEquals(listOf("Airplane mode", "Battery Saver"), read(airplane = false, saver = false).map { it.title })
    }

    @Test
    fun batterySaverAlertsOncePerChange() {
        read(percent = 60, powered = false, saver = false)
        val turnedOn = read(percent = 60, powered = false, saver = true).single()
        assertEquals("Battery Saver", turnedOn.title)
        assertEquals("On", turnedOn.label)
        assertEquals(IslandGlyph.BATTERY_SAVER, turnedOn.glyph)
        assertEquals(IslandPalette.WARNING, turnedOn.accent)
        assertEquals(DeviceAlertPolicy.ID_SAVER, turnedOn.id)
        assertTrue(read(percent = 60, powered = false, saver = true).isEmpty())
        val turnedOff = read(percent = 60, powered = false, saver = false).single()
        assertEquals("Off", turnedOff.label)
        assertEquals(IslandPalette.WHITE, turnedOff.accent)
        assertTrue(policy.withdrawn.isEmpty())
    }

    @Test
    fun batterySaverThatFollowsTheChargerIsNotNews() {
        read(percent = 30, powered = false, saver = true)
        // Plugged in, and Battery Saver ends by itself: in one reading, and a moment later.
        assertEquals(listOf("Charging"), read(percent = 30, powered = true, saver = false).map { it.title })
        read(percent = 30, powered = false, saver = false)
        assertTrue(read(percent = 30, powered = false, saver = true, advanceMs = 2_000L).isEmpty())
        assertEquals(listOf("Charging"), read(percent = 30, powered = true, saver = true).map { it.title })
        assertTrue(read(percent = 30, powered = true, saver = false, advanceMs = 1_500L).isEmpty())
        assertTrue(policy.withdrawn.isEmpty())
        // After the window it is somebody pressing the switch.
        assertEquals("Battery Saver", read(percent = 30, powered = true, saver = true, advanceMs = 2_001L).single().title)
    }

    @Test
    fun batterySaverThatWasAnnouncedJustBeforeTheChargerIsTakenBack() {
        // The two broadcasts come in either order. Saver first: it is shown, then withdrawn.
        read(percent = 30, powered = true, saver = false)
        assertEquals("Battery Saver", read(percent = 30, powered = true, saver = true).single().title)
        assertTrue(read(percent = 30, powered = false, saver = true, advanceMs = 800L).isEmpty())
        assertEquals(listOf(DeviceAlertPolicy.ID_SAVER), policy.withdrawn)
        // Taken back once, not on every reading after.
        assertTrue(read(percent = 30, powered = false, saver = true, advanceMs = 100L).isEmpty())
        assertTrue(policy.withdrawn.isEmpty())

        // The other direction: saver off, then the plug.
        assertEquals("Off", read(percent = 30, powered = false, saver = false).single().label)
        assertEquals(listOf("Charging"), read(percent = 30, powered = true, saver = false, advanceMs = 2_000L).map { it.title })
        assertEquals(listOf(DeviceAlertPolicy.ID_SAVER), policy.withdrawn)

        // A plug long after the banner leaves it alone.
        assertEquals("On", read(percent = 30, powered = true, saver = true).single().label)
        read(percent = 30, powered = false, saver = true, advanceMs = 2_001L)
        // Re pinned: this used to be "nothing is withdrawn". The Battery Saver banner is still
        // left alone, but pulling the cable now takes back the "Charging" said three lines up.
        assertEquals(listOf(DeviceAlertPolicy.ID_POWER), policy.withdrawn)
    }

    @Test
    fun batterySaverTurningOnWithTheLowBatteryWarningIsNotASecondAlert() {
        read(percent = 21, powered = false, saver = false)
        // In one reading, with the crossing.
        assertEquals(listOf("Low battery"), read(percent = 20, powered = false, saver = true).map { it.title })
        read(percent = 20, powered = false, saver = false, advanceMs = 60_000L)
        // A moment after the crossing, also with battery warnings switched off.
        read(percent = 11, powered = false, saver = false)
        assertTrue(read(percent = 10, powered = false, saver = false, toggles = on.copy(battery = false)).isEmpty())
        assertTrue(read(percent = 10, powered = false, saver = true, advanceMs = 2_000L).isEmpty())
        // Turning it off again is the user's doing, and so is turning it on later.
        assertEquals("Off", read(percent = 10, powered = false, saver = false, advanceMs = 1_000L).single().label)
        assertEquals("On", read(percent = 10, powered = false, saver = true, advanceMs = 2_001L).single().label)
    }

    @Test
    fun batterySaverAnnouncedJustBeforeTheLowBatteryWarningIsTakenBack() {
        read(percent = 21, powered = false, saver = false)
        assertEquals("Battery Saver", read(percent = 21, powered = false, saver = true).single().title)
        assertEquals(listOf("Low battery"), read(percent = 20, powered = false, saver = true, advanceMs = 900L).map { it.title })
        assertEquals(listOf(DeviceAlertPolicy.ID_SAVER), policy.withdrawn)
    }

    // Wi-Fi and Bluetooth, which only speak when asked to.

    private val radios = on.copy(connectivity = true)

    @Test
    fun wifiAndBluetoothPopUpsAreOffUnlessAskedFor() {
        assertFalse(DeviceAlertToggles().connectivity)
        read(wifi = true, bluetooth = true)
        assertTrue(read(wifi = false, bluetooth = true).isEmpty())
        assertTrue(read(wifi = false, bluetooth = false).isEmpty())
        // Asked for later: what changed meanwhile is not replayed.
        assertTrue(read(wifi = false, bluetooth = false, toggles = radios).isEmpty())
        assertEquals("Wi-Fi", read(wifi = true, bluetooth = false, toggles = radios).single().title)
    }

    @Test
    fun wifiAndBluetoothAlertOncePerSwitchChange() {
        read(wifi = true, bluetooth = false, toggles = radios)
        val wifiOff = read(wifi = false, bluetooth = false, toggles = radios).single()
        assertEquals("Wi-Fi", wifiOff.title)
        assertEquals("Off", wifiOff.label)
        assertNull(wifiOff.subtitle)
        assertEquals(IslandGlyph.WIFI, wifiOff.glyph)
        assertEquals(IslandPalette.WHITE, wifiOff.accent)
        assertEquals(DeviceAlertPolicy.ID_CONNECTION, wifiOff.id)
        assertTrue(read(wifi = false, bluetooth = false, toggles = radios).isEmpty())

        val bluetoothOn = read(wifi = false, bluetooth = true, toggles = radios).single()
        assertEquals("Bluetooth", bluetoothOn.title)
        assertEquals("On", bluetoothOn.label)
        assertEquals(IslandGlyph.BLUETOOTH, bluetoothOn.glyph)
        assertEquals(IslandPalette.INFO, bluetoothOn.accent)

        // A switch that is turning says nothing, and what it settles on is compared to before.
        assertTrue(read(wifi = null, bluetooth = null, toggles = radios).isEmpty())
        assertTrue(read(wifi = false, bluetooth = true, toggles = radios).isEmpty())
        assertEquals("Wi-Fi", read(wifi = true, bluetooth = null, toggles = radios).single().title)
    }

    @Test
    fun bothSwitchesChangingInOneReadingGiveOneAlert() {
        read(wifi = true, bluetooth = true, toggles = radios)
        assertEquals("Wi-Fi", read(wifi = false, bluetooth = false, toggles = radios).single().title)
        // Both are tracked: neither is reported again.
        assertTrue(read(wifi = false, bluetooth = false, toggles = radios).isEmpty())
    }

    @Test
    fun radiosThatFollowAirplaneModeAreItsEchoNotNews() {
        read(airplane = false, wifi = true, bluetooth = true, toggles = radios)
        assertEquals(listOf("Airplane mode"), read(airplane = true, wifi = true, bluetooth = true, toggles = radios).map { it.title })
        assertTrue(read(airplane = true, wifi = false, bluetooth = true, toggles = radios, advanceMs = 700L).isEmpty())
        assertTrue(read(airplane = true, wifi = false, bluetooth = false, toggles = radios, advanceMs = 2_300L).isEmpty())
        // Android 15 can keep a radio on through airplane mode; switching it later is the user.
        assertEquals("Bluetooth", read(airplane = true, wifi = false, bluetooth = true, toggles = radios, advanceMs = 3_001L).single().title)

        // In one reading, and with the airplane banner itself switched off.
        assertEquals(listOf("Airplane mode"), read(airplane = false, wifi = true, bluetooth = true, toggles = radios).map { it.title })
        val quiet = radios.copy(airplane = false)
        assertTrue(read(airplane = true, wifi = true, bluetooth = true, toggles = quiet).isEmpty())
        assertTrue(read(airplane = true, wifi = false, bluetooth = true, toggles = quiet, advanceMs = 500L).isEmpty())
        assertEquals("Wi-Fi", read(airplane = true, wifi = true, bluetooth = true, toggles = quiet).single().title)
    }

    @Test
    fun aRadioThatMovesFirstSharesItsPlaceWithTheAirplaneBannerThatFollows() {
        read(airplane = false, wifi = true, toggles = radios)
        val wifi = read(airplane = false, wifi = false, toggles = radios).single()
        val airplane = read(airplane = true, wifi = false, toggles = radios, advanceMs = 300L).single()
        // The same ID, so the engine replaces the first with the second in place.
        assertEquals(wifi.id, airplane.id)
        assertEquals("Airplane mode", airplane.title)
    }

    @Test
    fun forgettingTheSwitchesMakesTheNextReadingAStartingPoint() {
        read(wifi = true, bluetooth = true, toggles = radios)
        policy.forgetConnectivity()
        assertTrue(read(wifi = false, bluetooth = false, toggles = radios).isEmpty())
        assertEquals("Bluetooth", read(wifi = false, bluetooth = true, toggles = radios).single().title)
    }

    // Accessory battery: the level a headset reports, on the pop up that says it connected.

    private fun connect(name: String = "Pixel Buds", atMs: Long, named: Boolean = true, toggles: DeviceAlertToggles = on) =
        policy.onAudioOutput(name, AudioOutputKind.HEADPHONES, connected = true, toggles = toggles, nowMs = atMs, named = named)

    @Test
    fun aBatteryLevelSoonAfterTheConnectReplacesThePopUpWithoutASecondBuzz() {
        val connected = connect(atMs = 50_000L)!!
        assertEquals("Connected", connected.subtitle)
        assertEquals(IslandHaptic.LIGHT, connected.haptic)

        val level = policy.onAccessoryBattery("Pixel Buds", 82, on, 52_000L)!!
        // The same ID, so it takes the place of the pop up that is showing.
        assertEquals(DeviceAlertPolicy.ID_AUDIO, level.id)
        assertEquals("Pixel Buds", level.title)
        assertNull(level.subtitle)
        // Re pinned: the level was the label "82%". It is now a ring with its number.
        assertNull(level.label)
        assertEquals(82, level.battery)
        assertEquals(IslandGlyph.HEADPHONES, level.glyph)
        assertEquals(IslandHaptic.NONE, level.haptic)
        assertEquals(IslandAccessory.Battery(82), level.toAlert().content.accessory)
    }

    @Test
    fun aBatteryLevelIsMatchedToTheHeadsetByNameWhateverTheCaseOrSpacing() {
        connect("Pixel Buds", atMs = 50_000L)
        assertEquals("Pixel Buds", policy.onAccessoryBattery(" pixel buds ", 40, on, 50_500L)!!.title)
    }

    @Test
    fun aBatteryLevelAtTheEdgeOfTheWindowCountsAndOnePastItDoesNot() {
        connect(atMs = 50_000L)
        assertNotNull(policy.onAccessoryBattery("Pixel Buds", 82, on, 50_000L + DeviceAlertPolicy.BATTERY_WINDOW_MS))
        assertNull(policy.onAccessoryBattery("Pixel Buds", 81, on, 50_001L + DeviceAlertPolicy.BATTERY_WINDOW_MS))
    }

    @Test
    fun aBatteryLevelFromAnotherDeviceNeverLandsOnThePopUp() {
        connect("Pixel Buds", atMs = 50_000L)
        // A watch reporting at the same moment.
        assertNull(policy.onAccessoryBattery("Pixel Watch", 55, on, 51_000L))
        // The right one still gets through after it.
        assertEquals(82, policy.onAccessoryBattery("Pixel Buds", 82, on, 52_000L)!!.battery)
    }

    @Test
    fun aHeadsetWithoutANameOfItsOwnNeverGetsALevel() {
        // "Bluetooth audio" is Island's own word for a headset that gave no name.
        assertEquals("Bluetooth audio", connect("Bluetooth audio", atMs = 50_000L, named = false)!!.title)
        assertNull(policy.onAccessoryBattery("Pixel Buds", 82, on, 51_000L))
        assertNull(policy.onAccessoryBattery("Bluetooth audio", 82, on, 51_500L))
    }

    @Test
    fun aLevelOutsideZeroToAHundredIsNotALevel() {
        connect(atMs = 50_000L)
        assertNull(policy.onAccessoryBattery("Pixel Buds", -1, on, 51_000L))
        assertNull(policy.onAccessoryBattery("Pixel Buds", 101, on, 51_000L))
        assertEquals(0, policy.onAccessoryBattery("Pixel Buds", 0, on, 51_000L)!!.battery)
        assertEquals(100, policy.onAccessoryBattery("Pixel Buds", 100, on, 51_000L)!!.battery)
    }

    @Test
    fun noBatteryPopUpWhileHeadphonePopUpsAreOff() {
        val off = DeviceAlertToggles(audio = false)
        assertNull(connect(atMs = 50_000L, toggles = off))
        assertNull(policy.onAccessoryBattery("Pixel Buds", 82, off, 51_000L))
    }

    @Test
    fun aDisconnectForgetsTheHeadsetSoALateLevelShowsNothing() {
        connect(atMs = 50_000L)
        policy.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, connected = false, toggles = on, nowMs = 51_000L)
        assertNull(policy.onAccessoryBattery("Pixel Buds", 82, on, 51_500L))
    }

    @Test
    fun theWindowRunsFromTheFirstReportOfAHeadsetNotFromItsEchoes() {
        assertNotNull(connect(atMs = 50_000L))
        // The same headset again as a second system device: still one event, as before.
        assertNull(connect(atMs = 50_800L))
        assertNull(policy.onAccessoryBattery("Pixel Buds", 82, on, 50_801L + DeviceAlertPolicy.BATTERY_WINDOW_MS))
    }

    @Test
    fun aLevelHeardJustBeforeTheHeadsetIsAnnouncedJoinsItsConnectPopUp() {
        // The Bluetooth app can report the battery before the audio system lists the headset.
        assertNull(policy.onAccessoryBattery("Pixel Buds", 82, on, 49_000L))
        val joined = connect(atMs = 50_000L)!!
        assertEquals("Pixel Buds", joined.title)
        assertNull(joined.subtitle)
        assertEquals(82, joined.battery)
        // It is the first pop up for this headset, so it buzzes like any connect.
        assertEquals(IslandHaptic.LIGHT, joined.haptic)
    }

    @Test
    fun anEarlyLevelIsNotKeptForAnotherHeadsetOrForLong() {
        assertNull(policy.onAccessoryBattery("Pixel Watch", 55, on, 49_000L))
        assertEquals("Connected", connect("Pixel Buds", atMs = 50_000L)!!.subtitle)

        val later = DeviceAlertPolicy()
        assertNull(later.onAccessoryBattery("Pixel Buds", 82, on, 10_000L))
        val stale = later.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, on, 10_001L + DeviceAlertPolicy.BATTERY_WINDOW_MS)!!
        assertEquals("Connected", stale.subtitle)

        // A disconnect pop up never carries a level.
        val leaving = DeviceAlertPolicy()
        assertNull(leaving.onAccessoryBattery("Pixel Buds", 82, on, 10_000L))
        assertEquals("Disconnected", leaving.onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, false, on, 10_500L)!!.subtitle)
    }

    @Test
    fun aDeviceNameIsHeldOnlyForTheMomentItIsNeeded() {
        assertFalse(policy.holdsAccessory)
        // A watch reports its level: no headset has connected, so it is held in case one follows.
        assertNull(policy.onAccessoryBattery("Pixel Watch", 55, on, 10_000L))
        assertTrue(policy.holdsAccessory)
        policy.expireAccessory(10_000L + DeviceAlertPolicy.BATTERY_WINDOW_MS)
        assertTrue("still inside the window", policy.holdsAccessory)
        policy.expireAccessory(10_001L + DeviceAlertPolicy.BATTERY_WINDOW_MS)
        assertFalse("and gone after it", policy.holdsAccessory)

        // The headset that connected is forgotten the same way.
        assertNotNull(connect(atMs = 50_000L))
        assertTrue(policy.holdsAccessory)
        policy.expireAccessory(50_001L + DeviceAlertPolicy.BATTERY_WINDOW_MS)
        assertFalse(policy.holdsAccessory)
        // Nothing is lost by it: a level this late was refused before as well.
        assertNull(policy.onAccessoryBattery("Pixel Buds", 82, on, 50_002L + DeviceAlertPolicy.BATTERY_WINDOW_MS))
    }

    @Test
    fun switchingTheFeatureOffForgetsEveryDeviceNameAtOnce() {
        assertNotNull(connect(atMs = 50_000L))
        assertNull(policy.onAccessoryBattery("Pixel Watch", 55, on, 50_500L))
        assertTrue(policy.holdsAccessory)

        policy.forgetAccessory()

        assertFalse(policy.holdsAccessory)
        // The level that would have joined the pop up a moment ago has no headset to join now.
        assertNull(policy.onAccessoryBattery("Pixel Buds", 82, on, 51_000L))
    }

    @Test
    fun pullingTheCableTakesBackWhatWasSaidAboutCharging() {
        read(percent = 50, powered = false)
        assertEquals(listOf("Charging"), read(percent = 50, powered = true).map { it.title })
        assertTrue(read(percent = 50, powered = false).isEmpty())
        assertEquals(listOf(DeviceAlertPolicy.ID_POWER), policy.withdrawn)
        // Once, not on every reading after.
        read(percent = 50, powered = false)
        assertTrue(policy.withdrawn.isEmpty())
    }

    @Test
    fun connectingTheCableTakesBackALowBatteryWarning() {
        read(percent = 25, powered = false)
        assertEquals(listOf("Low battery"), read(percent = 19, powered = false).map { it.title })
        assertEquals(listOf("Charging"), read(percent = 19, powered = true).map { it.title })
        assertEquals("never the pop up this same reading raised", listOf(DeviceAlertPolicy.ID_BATTERY), policy.withdrawn)
    }

    @Test
    fun aNewLevelWhileThePopUpIsStillUpUpdatesItInPlaceAfterTheWindow() {
        connect(atMs = 50_000L)
        assertEquals(82, policy.onAccessoryBattery("Pixel Buds", 82, on, 51_000L)!!.battery)
        val late = 50_001L + DeviceAlertPolicy.BATTERY_WINDOW_MS + 10_000L
        // Pulled open or held under a finger, the pop up outlives the window.
        policy.expireAccessory(late, popUpShowing = true)
        val update = policy.onAccessoryBattery("Pixel Buds", 79, on, late, popUpShowing = true)!!
        assertEquals(DeviceAlertPolicy.ID_AUDIO, update.id)
        assertEquals("Pixel Buds", update.title)
        assertEquals(79, update.battery)
        assertEquals("an update does not buzz", IslandHaptic.NONE, update.haptic)
        // Gone from the Island, the same late level shows nothing.
        assertNull(policy.onAccessoryBattery("Pixel Buds", 78, on, late + 1L, popUpShowing = false))
    }

    @Test
    fun aPopUpThatIsStillUpTakesNoLevelFromAnotherDevice() {
        connect("Pixel Buds", atMs = 50_000L)
        val late = 50_001L + DeviceAlertPolicy.BATTERY_WINDOW_MS
        assertNull(policy.onAccessoryBattery("Pixel Watch", 55, on, late, popUpShowing = true))
        assertNotNull(policy.onAccessoryBattery("Pixel Buds", 82, on, late, popUpShowing = true))
    }

    @Test
    fun theHeadsetIsHeldWhileItsPopUpIsUpAndForgottenOnceItGoes() {
        assertNotNull(connect(atMs = 50_000L))
        val late = 50_001L + DeviceAlertPolicy.BATTERY_WINDOW_MS
        policy.expireAccessory(late, popUpShowing = true)
        assertTrue("its name is on screen", policy.holdsAccessory)
        policy.expireAccessory(late + 30_000L, popUpShowing = false)
        assertFalse(policy.holdsAccessory)
        assertNull(policy.onAccessoryBattery("Pixel Buds", 82, on, late + 30_001L, popUpShowing = true))
    }

    @Test
    fun aBatteryPopUpOpensToItsRingAndSaysTheHeadsetIsConnected() {
        connect(atMs = 50_000L)
        val alert = policy.onAccessoryBattery("Pixel Buds", 15, on, 51_000L)!!.toAlert()
        assertEquals(IslandAccessory.Battery(15), alert.content.accessory)
        val detail = alert.detail!!
        assertEquals("Pixel Buds", detail.title)
        assertEquals("Connected", detail.subtitle)
        assertEquals(IslandAccessory.Battery(15), detail.accessory)
        // A pop up without a level has nothing more to show.
        assertNull(DeviceAlertPolicy().onAudioOutput("Pixel Buds", AudioOutputKind.HEADPHONES, true, on, 10_000L)!!.toAlert().detail)
    }

    @Test
    fun aSpeakerKeepsItsOwnDrawingWhenItsLevelArrives() {
        policy.onAudioOutput("Kitchen", AudioOutputKind.SPEAKER, connected = true, toggles = on, nowMs = 50_000L)
        assertEquals(IslandGlyph.SPEAKER, policy.onAccessoryBattery("Kitchen", 64, on, 51_000L)!!.glyph)
    }
}
