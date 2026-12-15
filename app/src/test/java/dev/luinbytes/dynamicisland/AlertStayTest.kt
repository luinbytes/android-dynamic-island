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
        // Re pinned: zero, "until closed" for a card, used to mean the same for a pulled open
        // pop up. It then held every later pop up behind it for good, so it now has a last moment.
        assertEquals(IslandRuntime.OPENED_POP_UP_CAP_MS, IslandRuntime.alertStayMs(message, opened = true, autoCollapseSeconds = 0, popUpSeconds = 4))
        assertEquals(30_000L, IslandRuntime.OPENED_POP_UP_CAP_MS)
    }

    @Test
    fun aWaitingCallIsNeverDroppedAsOldNews() {
        // Its source takes the banner back when the call stops ringing, so one that waits still rings.
        val call = IslandAlert("call", content, durationMillis = 9_000L, urgent = true, sourceId = "notif:call")
        for (waited in listOf(0L, IslandRuntime.STALE_ALERT_MS, 10 * 60_000L, Long.MAX_VALUE)) {
            assertFalse(IslandRuntime.isStaleWhileQueued(call, waited))
        }
        val postedAt = java.util.IdentityHashMap<IslandAlert, Long>().apply {
            put(message, 0L)
            put(call, 0L)
        }
        assertEquals(listOf(message), IslandRuntime.staleQueued(listOf(message, call), postedAt, 60_000L))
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
    fun whatWaitedTooLongBehindAnAlarmIsPickedOutWhenItsTurnComes() {
        val old = message.copy(id = "old")
        val fresh = message.copy(id = "fresh")
        val now = 20 * 60_000L
        val postedAt = java.util.IdentityHashMap<IslandAlert, Long>().apply {
            put(alarm, 0L)
            put(old, now - 10 * 60_000L)
            put(fresh, now - 2_000L)
        }
        assertEquals(listOf(old), IslandRuntime.staleQueued(listOf(alarm, old, fresh), postedAt, now))
        // One the runtime has not seen yet has not waited at all.
        assertEquals(emptyList<IslandAlert>(), IslandRuntime.staleQueued(listOf(message.copy(id = "new")), postedAt, now))
    }

    @Test
    fun aWaitingAlarmIsNeverDroppedAsOldNews() {
        // An alarm that waited behind a message pop up is still ringing, however long it waited.
        for (waited in listOf(0L, IslandRuntime.STALE_ALERT_MS, 10 * 60_000L, Long.MAX_VALUE)) {
            assertFalse(IslandRuntime.isStaleWhileQueued(alarm, waited))
        }
    }

    // What Android's "Time to take action" setting answers: the longer of the two, as the platform does.
    private fun userAsksFor(ms: Int) = { original: Int, _: Int -> maxOf(original, ms) }

    @Test
    fun aPopUpStaysAsLongAsThePhonesTimeToTakeActionAsks() {
        val untouched = { original: Int, _: Int -> original }
        // Nobody set anything: the time is exactly what it was.
        assertEquals(4_000L, IslandRuntime.accessibleStayMs(4_000L, controls = false, untouched))
        assertEquals(30_000L, IslandRuntime.accessibleStayMs(4_000L, controls = false, userAsksFor(30_000)))
        // Never shorter than Island's own time, whatever comes back.
        assertEquals(60_000L, IslandRuntime.accessibleStayMs(60_000L, controls = true, userAsksFor(10_000)))
        assertEquals(4_000L, IslandRuntime.accessibleStayMs(4_000L, controls = false) { _, _ -> 0 })
    }

    @Test
    fun untilClosedStaysUntilClosed() {
        var asked = 0
        val counting = { original: Int, _: Int -> asked++; original + 60_000 }
        assertEquals(0L, IslandRuntime.accessibleStayMs(0L, controls = true, counting))
        assertEquals("zero is not a time to stretch", 0, asked)
    }

    @Test
    fun buttonsAreNamedOnlyWhereThereAreButtons() {
        val seen = ArrayList<Int>()
        val recording = { original: Int, flags: Int -> seen += flags; original }
        IslandRuntime.accessibleStayMs(4_000L, controls = false, recording)
        IslandRuntime.accessibleStayMs(4_000L, controls = true, recording)
        val text = android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT
        val icons = android.view.accessibility.AccessibilityManager.FLAG_CONTENT_ICONS
        val controls = android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS
        assertEquals(listOf(text or icons, text or icons or controls), seen)
    }

    @Test
    fun aPhoneThatCannotAnswerChangesNothing() {
        assertEquals(4_000L, IslandRuntime.accessibleStayMs(4_000L, controls = true) { _, _ -> throw IllegalStateException("no service") })
        // A stay too long for the platform's int is asked for as the longest it can express.
        val long = Int.MAX_VALUE.toLong() + 5_000L
        assertEquals(long, IslandRuntime.accessibleStayMs(long, controls = false) { original, _ -> original })
    }
}
