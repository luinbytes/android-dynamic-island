package dev.luinbytes.dynamicisland.ui.app

import dev.luinbytes.dynamicisland.core.IslandSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Finding a setting by typing, and the words of closed drop downs and sliders. */
class SettingsIndexTest {
    private val settings = IslandSettings()

    private fun found(query: String, with: IslandSettings = settings) = findSettings(query, with)

    @Test
    fun aSettingIsFoundByItsNameAndByWhatElseItMayBeCalled() {
        assertEquals(Setting.HAPTICS, found("hapt").first())
        assertTrue(Setting.HAPTICS in found("vibration"))
        assertTrue(Setting.COPY_CODES in found("otp"))
        assertTrue(Setting.PHONE_COLOURS in found("color"))
        assertEquals(found("wifi"), found("Wi-Fi"))
        assertTrue(Setting.CONNECTIVITY in found("wifi"))
    }

    @Test
    fun everyWordHasToMatchAndNamesComeBeforeOtherWords() {
        assertEquals(listOf(Setting.LOW_BATTERY), found("low battery"))
        assertTrue(found("haptics zebra").isEmpty())
        val battery = found("battery")
        val firstOther = battery.indexOfFirst { !it.title.contains("battery", ignoreCase = true) }
        assertTrue(firstOther > 0)
        assertTrue(battery.drop(firstOther).none { it.title.contains("battery", ignoreCase = true) })
        assertTrue(found("   ").isEmpty())
    }

    @Test
    fun whatThePageLeavesOutIsNotFound() {
        assertFalse(Setting.CLOCK_SECONDS in found("seconds"))
        assertTrue(Setting.CLOCK_SECONDS in found("seconds", settings.copy(replaceStatusBar = true)))
        assertFalse(Setting.CALENDARS in found("calendars"))
        assertTrue(Setting.CALENDARS in found("calendars", settings.copy(nextUp = true)))
    }

    @Test
    fun theSliderEndsInNeverAndKeepsEveryTimeInBetween() {
        assertEquals(NEVER, closePlace(0))
        assertEquals(0, closeSeconds(NEVER))
        for (seconds in listOf(4, 8, 15, 30)) assertEquals(seconds, closeSeconds(closePlace(seconds)))
    }

    @Test
    fun aClosedDropDownNamesTwoAndCountsTheRest() {
        fun ticks(vararg on: Boolean) = on.mapIndexed { index, value -> Tick("${'A' + index}", value) { } }
        assertEquals("None", ticked(ticks(false, false)))
        assertEquals("A, B", ticked(ticks(true, true)))
        assertEquals("A, C +1", ticked(ticks(true, false, true, true)))
        assertEquals("All 3", ticked(ticks(true, true, true)))
        // One that needs another that is off does nothing, so it does not count as on.
        assertEquals("None", ticked(listOf(Tick("A", on = true, enabled = false) { })))
    }
}
