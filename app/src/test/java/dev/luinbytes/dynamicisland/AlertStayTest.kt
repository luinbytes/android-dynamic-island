package dev.luinbytes.dynamicisland

import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long a pop up stays, and which waiting ones are dropped as old news. */
class AlertStayTest {
    private val content = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.BELL),
        accent = IslandPalette.TIMER,
        title = "Alarm",
    )
    private val message = IslandAlert("message", content, durationMillis = 4_500L)
    private val alarm = IslandAlert("alarm", content, untilDismissed = true, sourceId = "notif:alarm")

    @Test
    fun anOrdinaryPopUpStaysForWhatTheSettingSays() {
        // A message is the baseline: it stays exactly as many seconds as the setting says.
        assertEquals(4_000L, IslandRuntime.alertStayMs(message, opened = false, autoCollapseSeconds = 6, popUpSeconds = 4))
        assertEquals(8_000L, IslandRuntime.alertStayMs(message, opened = false, autoCollapseSeconds = 6, popUpSeconds = 8))
        // A call asks for longer than a message and gets it in the same proportion.
        assertEquals(16_000L, IslandRuntime.alertStayMs(message.copy(durationMillis = 9_000L), opened = false, autoCollapseSeconds = 6, popUpSeconds = 8))
        // Never so short that it cannot be read.
        assertEquals(1_500L, IslandRuntime.alertStayMs(message.copy(durationMillis = 300L), opened = false, autoCollapseSeconds = 6, popUpSeconds = 2))
    }

    @Test
    fun aPopUpPulledOpenStaysAsLongAsACard() {
        assertEquals(6_000L, IslandRuntime.alertStayMs(message, opened = true, autoCollapseSeconds = 6, popUpSeconds = 4))
        // Zero is "until closed".
        assertEquals(0L, IslandRuntime.alertStayMs(message, opened = true, autoCollapseSeconds = 0, popUpSeconds = 4))
    }

    @Test
    fun somethingGoingOffStaysWhateverTheSettingsSay() {
        val half = 30 * 60_000L
        assertEquals(half, IslandRuntime.UNTIL_DISMISSED_CAP_MS)
        for (popUpSeconds in listOf(2, 4, 8)) {
            for (autoCollapse in listOf(0, 4, 30)) {
                for (opened in listOf(false, true)) {
                    assertEquals(half, IslandRuntime.alertStayMs(alarm, opened, autoCollapse, popUpSeconds))
                }
            }
        }
        // Its own duration is not used either.
        assertEquals(half, IslandRuntime.alertStayMs(alarm.copy(durationMillis = 1L), opened = false, autoCollapseSeconds = 6, popUpSeconds = 4))
    }

    @Test
    fun itStillLeavesInTheEnd() {
        // There is a last moment, so a phone left alone is not covered for good. The pill stays.
        val stay = IslandRuntime.alertStayMs(alarm, opened = false, autoCollapseSeconds = 0, popUpSeconds = 4)
        assertTrue(stay > 0L)
        assertTrue(stay < Long.MAX_VALUE)
    }

    @Test
    fun aWaitingPopUpThatSleptThroughItsTurnIsDropped() {
        assertFalse(IslandRuntime.isStaleWhileQueued(message, IslandRuntime.STALE_ALERT_MS - 1L))
        assertTrue(IslandRuntime.isStaleWhileQueued(message, IslandRuntime.STALE_ALERT_MS))
        assertTrue(IslandRuntime.isStaleWhileQueued(message, 10 * 60_000L))
    }

    @Test
    fun aWaitingAlarmIsNeverDroppedAsOldNews() {
        // An alarm that waited behind a message pop up is still ringing, however long it waited.
        for (waited in listOf(0L, IslandRuntime.STALE_ALERT_MS, 10 * 60_000L, Long.MAX_VALUE)) {
            assertFalse(IslandRuntime.isStaleWhileQueued(alarm, waited))
        }
    }
}
