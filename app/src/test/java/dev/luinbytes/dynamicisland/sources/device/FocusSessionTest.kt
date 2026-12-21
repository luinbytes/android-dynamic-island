package dev.luinbytes.dynamicisland.sources.device

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.geometry.IslandCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusSessionTest {
    private val minute = 60_000L

    /** 14:00 to 15:00, on a wall clock that reads 14:00 at [start]. */
    private val start = 1_800_000_000_000L
    private val hour = FocusSession(start, start + 60 * minute)

    @Test
    fun itCountsDownToItsEndAndIsOverThen() {
        val on = hour.after(FocusLevel.PRIORITY, start + 1_000L)!!
        assertTrue(on.seenOn)
        assertSame("nothing changes while it runs", on, on.after(FocusLevel.PRIORITY, start + 59 * minute))
        assertNull(on.after(FocusLevel.PRIORITY, start + 60 * minute))
        assertNull("also when Android has not said anything", on.after(null, start + 61 * minute))
        assertEquals("nothing left to count down while it waits to turn off", false, on.showsWith(FocusLevel.PRIORITY, start + 60 * minute))
    }

    @Test
    fun anOffThatIsOlderThanTheRequestDoesNotEndIt() {
        // The reading Android had before it carried the request out.
        val waiting = hour.after(FocusLevel.OFF, start + 10L)
        assertSame(hour, waiting)
        assertEquals(false, hour.showsWith(FocusLevel.OFF, start + 10L))
        assertEquals("not shown before Android says it is on", false, hour.showsWith(FocusLevel.PRIORITY, start + 10L))
        assertTrue(hour.after(FocusLevel.PRIORITY, start + 20L)!!.showsWith(FocusLevel.PRIORITY, start + 20L))
    }

    @Test
    fun turnedOffElsewhereItIsOver() {
        val on = hour.after(FocusLevel.PRIORITY, start + 1_000L)!!
        assertNull("the user turned it off", on.after(FocusLevel.OFF, start + 5 * minute))
        assertSame("a level of the user's own keeps it", on, on.after(FocusLevel.ALARMS, start + 5 * minute))
    }

    @Test
    fun thirtyMoreMinutesCountFromTheEnd() {
        assertEquals(start + 90 * minute, hour.extended(start + 10 * minute).endsAtMillis)
        // Pressed in the moment the end went by: thirty minutes from then, not less.
        assertEquals(start + 61 * minute + 30 * minute, hour.extended(start + 61 * minute).endsAtMillis)
    }

    @Test
    fun thePillSaysUntilWhenAndItsRingEmptiesFromTheStartToTheEnd() {
        val now = start + 18 * minute + 30_000L
        val elapsed = 5_000_000L
        val content = focusContent(hour.copy(seenOn = true), "15:00", now, elapsed)

        assertEquals(IslandIcon.Glyph(IslandGlyph.MOON), content.icon)
        val ring = content.accessory as IslandAccessory.Ring
        assertEquals("until 15:00", ring.label)
        val timed = ring.progress as IslandProgress.Timed
        assertEquals("starts when it was turned on", elapsed - (18 * minute + 30_000L), timed.startElapsedRealtime)
        assertEquals("ends at 15:00", elapsed + 41 * minute + 30_000L, timed.endElapsedRealtime)
    }

    @Test
    fun theCardSaysWhenItEndsAndHowLongIsLeftWithItsTwoButtons() {
        val content = focusContent(hour.copy(seenOn = true), "15:00", start + 18 * minute + 30_000L, 0L)
        assertEquals("Do Not Disturb", content.title)
        assertEquals("41:30 left is 42 min, as a kitchen timer counts", "Ends at 15:00 \u00B7 42 min left", content.subtitle)
        assertEquals(listOf("+30 min", "End now"), content.actions.map { it.label })
        assertEquals(listOf(FocusSession.ACTION_EXTEND, FocusSession.ACTION_END), content.actions.map { it.id })

        val card = IslandCards.plan(content, IslandPresentation.EXPANDED, bodyWidthDp = 320f)
        assertEquals("Do Not Disturb", card.label)
        assertEquals("Ends at 15:00 \u00B7 42 min left", card.text)
        val value = card.value as IslandAccessory.Ring
        assertNull("the card's text says it, so its ring has no words", value.label)
        assertTrue(card.rows.any { it.kind == dev.luinbytes.dynamicisland.geometry.CardRowKind.ACTIONS })
    }

    @Test
    fun inTheLastMinuteItSaysOneMinute() {
        val content = focusContent(hour.copy(seenOn = true), "15:00", start + 59 * minute + 20_000L, 0L)
        assertEquals("Ends at 15:00 \u00B7 1 min left", content.subtitle)
    }
}
