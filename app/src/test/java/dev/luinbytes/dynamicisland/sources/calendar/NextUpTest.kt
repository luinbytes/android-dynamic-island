package dev.luinbytes.dynamicisland.sources.calendar

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.PRIVATE_TITLE
import dev.luinbytes.dynamicisland.core.forDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The next calendar event in the Island: when it shows, what it says and when that changes. */
class NextUpTest {
    private val minute = 60_000L

    /** 10:30, as wall clock milliseconds. */
    private val at1030 = 1_800_000_000_000L

    private val standup = CalendarEvent(
        eventId = 7L,
        calendarId = 1L,
        begin = at1030,
        end = at1030 + 15 * minute,
        title = "Design standup",
        link = MeetingLink("https://meet.google.com/abc-defg-hij", MeetingService.MEET),
    )

    private fun shownAt(now: Long, vararg events: CalendarEvent, snoozed: Map<String, Long> = emptyMap()) =
        NextUp.plan(events.toList(), now, snoozedUntil = snoozed).shown

    private fun label(now: Long, event: CalendarEvent = standup): String {
        val shown = NextUp.plan(listOf(event), now).shown ?: error("nothing shows at $now")
        return (NextUp.content(shown, now, ::clock, sensitive = false).accessory as IslandAccessory.Label).text
    }

    /** Minutes past 10:30 as "10:mm", enough for these tests. */
    private fun clock(wall: Long): String = "10:${30 + (wall - at1030) / minute}"

    @Test
    fun itShowsForTheFifteenMinutesBeforeItStartsAndFiveAfter() {
        assertNull(shownAt(at1030 - 15 * minute - 1, standup))
        assertEquals(NextUp.Phase.SOON, shownAt(at1030 - 15 * minute, standup)?.phase)
        assertEquals(NextUp.Phase.SOON, shownAt(at1030 - 1, standup)?.phase)
        assertEquals(NextUp.Phase.NOW, shownAt(at1030, standup)?.phase)
        assertEquals(NextUp.Phase.NOW, shownAt(at1030 + 5 * minute - 1, standup)?.phase)
        assertNull(shownAt(at1030 + 5 * minute, standup))
    }

    @Test
    fun anEventShorterThanFiveMinutesGoesWhenItEnds() {
        val quick = standup.copy(end = at1030 + 2 * minute)
        assertEquals(NextUp.Phase.NOW, shownAt(at1030 + 2 * minute - 1, quick)?.phase)
        assertNull(shownAt(at1030 + 2 * minute, quick))
        // An event with no length still has its five minutes.
        val point = standup.copy(end = at1030)
        assertEquals(NextUp.Phase.NOW, shownAt(at1030 + 4 * minute, point)?.phase)
    }

    @Test
    fun theCountdownReadsWholeMinutesRoundedUpThenNow() {
        assertEquals("15 min", label(at1030 - 15 * minute))
        assertEquals("8 min", label(at1030 - 7 * minute - 30_000L))
        assertEquals("1 min", label(at1030 - 1))
        assertEquals("Now", label(at1030))
        assertEquals("Now", label(at1030 + 4 * minute))
    }

    @Test
    fun allDayDeclinedCancelledAndLeftOutCalendarsNeverShow() {
        val now = at1030 - 5 * minute
        assertNull(shownAt(now, standup.copy(allDay = true)))
        assertNull(shownAt(now, standup.copy(declined = true)))
        assertNull(shownAt(now, standup.copy(cancelled = true)))
        assertNull(NextUp.plan(listOf(standup), now, skippedCalendars = setOf(1L)).shown)
        assertEquals(standup, NextUp.plan(listOf(standup), now, skippedCalendars = setOf(2L)).shown?.event)
    }

    @Test
    fun theGlanceNamesTheNextCountedEventToStartHoweverFarOff() {
        val lunch = standup.copy(eventId = 9L, begin = at1030 + 120 * minute, end = at1030 + 180 * minute, title = "Lunch")
        val early = at1030 - 90 * minute
        assertEquals(standup, NextUp.upcoming(listOf(lunch, standup), early))
        // Once it has started it is no longer next, though the pill still shows it.
        assertEquals(lunch, NextUp.upcoming(listOf(lunch, standup), at1030))
        assertNull(NextUp.upcoming(listOf(lunch, standup), lunch.begin))
        for (skipped in listOf(standup.copy(allDay = true), standup.copy(declined = true), standup.copy(cancelled = true))) {
            assertEquals(lunch, NextUp.upcoming(listOf(skipped, lunch), early))
        }
        val elsewhere = lunch.copy(calendarId = 2L)
        assertEquals(elsewhere, NextUp.upcoming(listOf(standup, elsewhere), early, skippedCalendars = setOf(1L)))
    }

    @Test
    fun theOneThatStartsFirstWinsAndTheNextFollowsWhenItGoes() {
        val after = standup.copy(eventId = 8L, begin = at1030 + 5 * minute, end = at1030 + 30 * minute, title = "Review")
        assertEquals(standup, shownAt(at1030 - minute, after, standup)?.event)
        assertEquals(standup, shownAt(at1030 + 4 * minute, after, standup)?.event)
        assertEquals(after, shownAt(at1030 + 5 * minute, after, standup)?.event)
        // A declined event never stands in the way of the one after it.
        assertEquals(after, shownAt(at1030 - minute, after, standup.copy(declined = true))?.event)
    }

    @Test
    fun aSnoozedEventStaysAwayForItsFiveMinutesThenComesBack() {
        val pressed = at1030 - 10 * minute
        val snoozed = mapOf(standup.key to pressed + NextUp.SNOOZE_MS)
        assertNull(shownAt(pressed, standup, snoozed = snoozed))
        assertNull(shownAt(pressed + NextUp.SNOOZE_MS - 1, standup, snoozed = snoozed))
        assertEquals(standup, shownAt(pressed + NextUp.SNOOZE_MS, standup, snoozed = snoozed)?.event)
        // Snoozing one meeting of a series leaves the next one alone.
        val tomorrow = standup.copy(begin = standup.begin + 86_400_000L, end = standup.end + 86_400_000L)
        assertEquals(tomorrow, shownAt(tomorrow.begin - minute, tomorrow, snoozed = snoozed)?.event)
    }

    @Test
    fun itLooksAgainWhenTheMinuteTicksOverAndAtEveryEdge() {
        fun next(now: Long, vararg events: CalendarEvent) = NextUp.plan(events.toList(), now).nextChangeAt
        // Before the window: when it opens.
        assertEquals(at1030 - 15 * minute, next(at1030 - 2 * 60 * minute, standup))
        // Counting down: when the minute it reads ends.
        assertEquals(at1030 - 7 * minute, next(at1030 - 7 * minute - 30_000L, standup))
        assertEquals(at1030, next(at1030 - 1, standup))
        // Started: when it goes.
        assertEquals(at1030 + 5 * minute, next(at1030, standup))
        // Gone, with nothing after it.
        assertNull(next(at1030 + 5 * minute, standup))
        // A snooze that ends is an edge too.
        val pressed = at1030 - 10 * minute
        val plan = NextUp.plan(listOf(standup), pressed, snoozedUntil = mapOf(standup.key to pressed + NextUp.SNOOZE_MS))
        assertEquals(pressed + NextUp.SNOOZE_MS, plan.nextChangeAt)
    }

    @Test
    fun theCardSaysWhenAndWhereAndOffersJoinOnlyWithALink() {
        val now = at1030 - 8 * minute
        val content = NextUp.content(NextUp.Shown(standup, NextUp.Phase.SOON), now, ::clock, sensitive = false)
        assertEquals("Design standup", content.title)
        assertEquals("Design standup", content.pillLabel)
        assertEquals("10:30 to 10:45 \u00B7 Meet", content.subtitle)
        assertEquals(IslandPalette.CALENDAR, content.accent)
        assertEquals(listOf(NextUp.ACTION_JOIN, NextUp.ACTION_SNOOZE), content.actions.map { it.id })
        assertEquals(IslandActionRole.PRIMARY, content.actions.first().role)
        assertEquals("Snooze 5 min", content.actions.last().label)
        assertTrue(content.canOpen)

        val inRoom = standup.copy(link = null, place = "Room 4")
        val plain = NextUp.content(NextUp.Shown(inRoom, NextUp.Phase.SOON), now, ::clock, sensitive = false)
        assertEquals("10:30 to 10:45 \u00B7 Room 4", plain.subtitle)
        assertEquals(listOf(NextUp.ACTION_SNOOZE), plain.actions.map { it.id })

        val nowContent = NextUp.content(NextUp.Shown(standup, NextUp.Phase.NOW), at1030, ::clock, sensitive = false)
        assertEquals(IslandPalette.CALENDAR_NOW, nowContent.accent)
        assertNotEquals(content.accent, nowContent.accent)
        assertEquals(NextUp.UNTITLED, NextUp.content(NextUp.Shown(standup.copy(title = " "), NextUp.Phase.NOW), at1030, ::clock, false).title)
    }

    @Test
    fun aLockedPhoneThatHidesPrivateContentShowsNeitherTitleNorPlace() {
        val content = NextUp.content(NextUp.Shown(standup.copy(place = "Room 4"), NextUp.Phase.SOON), at1030 - minute, ::clock, sensitive = true)
        val locked = content.forDisplay(locked = true)
        assertEquals("Calendar", locked.title)
        assertNotEquals(PRIVATE_TITLE, locked.title)
        assertNull(locked.subtitle)
        assertNull(locked.pillLabel)
        assertTrue(locked.actions.isEmpty())
        assertFalse(locked.toString().contains("standup"))
        assertFalse(locked.toString().contains("Room 4"))

        // Where the lock screen shows private content, the event stays, without Join.
        val public = NextUp.content(NextUp.Shown(standup, NextUp.Phase.SOON), at1030 - minute, ::clock, sensitive = false)
        val shown = public.forDisplay(locked = true)
        assertEquals("Design standup", shown.pillLabel)
        assertEquals(listOf(NextUp.ACTION_SNOOZE), shown.actions.map { it.id })
    }
}
