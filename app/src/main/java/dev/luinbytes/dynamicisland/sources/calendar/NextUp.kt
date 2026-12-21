package dev.luinbytes.dynamicisland.sources.calendar

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.MinuteClock

/**
 * Which calendar event the Island shows at a given moment, and until when that holds. Pure: the
 * time and the events are handed in, so every rule can be tried at any moment.
 *
 * An event shows from [LEAD_MS] before it starts, counting down in whole minutes, says "Now"
 * once it has started and goes [STAYS_MS] after that, or when it ends if that is sooner. All day
 * events, declined and cancelled ones and those in a calendar the user left out never show.
 */
object NextUp {
    const val LEAD_MS = 15 * MinuteClock.MINUTE_MS
    const val STAYS_MS = 5 * MinuteClock.MINUTE_MS
    const val SNOOZE_MS = 5 * MinuteClock.MINUTE_MS

    const val ACTION_JOIN = "join"
    const val ACTION_SNOOZE = "snooze"

    /** What the card calls an event that has no title. */
    const val UNTITLED = "Untitled event"

    enum class Phase { SOON, NOW }

    data class Shown(val event: CalendarEvent, val phase: Phase)

    /**
     * @param shown the event the Island shows, or null for none
     * @param nextChangeAt the first moment after this one at which the answer can differ: the
     * minute ticks over, an event starts or goes, a snooze ends. Null when nothing known changes.
     */
    data class Plan(val shown: Shown?, val nextChangeAt: Long?)

    /** True when [event] may ever show, whatever the time. */
    fun counts(event: CalendarEvent, skippedCalendars: Set<Long>): Boolean =
        !event.allDay && !event.declined && !event.cancelled && event.calendarId !in skippedCalendars

    /** When [event] stops showing: [STAYS_MS] after it starts, or when it ends if that is sooner. */
    fun until(event: CalendarEvent): Long {
        val stays = event.begin + STAYS_MS
        return if (event.end > event.begin) minOf(stays, event.end) else stays
    }

    /**
     * What shows at [now]. Where two events are due, the one that starts first wins; it shows
     * until it goes, and the other one after it. A snoozed event is left out until its time in
     * [snoozedUntil], by [CalendarEvent.key], has passed.
     */
    fun plan(
        events: List<CalendarEvent>,
        now: Long,
        skippedCalendars: Set<Long> = emptySet(),
        snoozedUntil: Map<String, Long> = emptyMap(),
    ): Plan {
        val counted = events.filter { counts(it, skippedCalendars) }
        fun snooze(event: CalendarEvent): Long? = snoozedUntil[event.key]?.takeIf { it > now }
        val event = counted
            .filter { now >= it.begin - LEAD_MS && now < until(it) && snooze(it) == null }
            .minWithOrNull(compareBy<CalendarEvent>({ it.begin }, { it.eventId }))
        val shown = event?.let { Shown(it, if (now < it.begin) Phase.SOON else Phase.NOW) }
        val minute = shown?.takeIf { it.phase == Phase.SOON }?.let { now + MinuteClock.leftHoldsMs(it.event.begin - now) }
        val next = counted
            .flatMap { listOfNotNull(it.begin - LEAD_MS, it.begin, until(it), snooze(it)) }
            .plus(listOfNotNull(minute))
            .filter { it > now }
            .minOrNull()
        return Plan(shown, next)
    }

    /**
     * The first event that starts after [now] among those that count, however far off: the one
     * the pull down glance names. A snooze leaves it in, since it quiets the pill and not the
     * calendar. Two at the same time give the one [plan] would show first.
     */
    fun upcoming(events: List<CalendarEvent>, now: Long, skippedCalendars: Set<Long> = emptySet()): CalendarEvent? =
        events
            .filter { it.begin > now && counts(it, skippedCalendars) }
            .minWithOrNull(compareBy<CalendarEvent>({ it.begin }, { it.eventId }))

    /**
     * The pill and the card for [shown] at [now]. [time] writes a time of day the way the phone
     * does, "10:30" or "10:30 AM". [sensitive] is true when the lock screen hides private content,
     * so a locked phone shows "Calendar" and not what the event is called.
     */
    fun content(shown: Shown, now: Long, time: (Long) -> String, sensitive: Boolean): IslandContent {
        val event = shown.event
        val title = event.title.trim().ifEmpty { UNTITLED }
        val soon = shown.phase == Phase.SOON
        val span = if (event.end > event.begin) "${time(event.begin)} to ${time(event.end)}" else time(event.begin)
        val where = event.place ?: event.link?.service?.label
        val join = event.link?.let {
            // Opening a call app behind the lock screen helps nobody.
            IslandAction(ACTION_JOIN, "Join", IslandGlyph.VIDEO, IslandActionRole.PRIMARY, needsUnlock = true)
        }
        return IslandContent(
            template = IslandTemplate.STATUS,
            icon = IslandIcon.Glyph(IslandGlyph.CALENDAR),
            accent = if (soon) IslandPalette.CALENDAR else IslandPalette.CALENDAR_NOW,
            title = title,
            subtitle = listOfNotNull(span, where).joinToString(" \u00B7 "),
            appLabel = "Calendar",
            accessory = IslandAccessory.Label(if (soon) MinuteClock.left(event.begin - now) else "Now"),
            actions = listOfNotNull(join, IslandAction(ACTION_SNOOZE, "Snooze 5 min", IslandGlyph.SNOOZE)),
            sensitive = sensitive,
            canOpen = true,
            pillLabel = title,
        )
    }
}
