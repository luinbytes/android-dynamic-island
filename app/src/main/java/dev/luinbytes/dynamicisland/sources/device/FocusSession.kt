package dev.luinbytes.dynamicisland.sources.device

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.MinuteClock

/**
 * A Do Not Disturb that Island turned on for a set time and turns off again at [endsAtMillis].
 * Android does not tell another app when the user's own Do Not Disturb or a mode ends, so this
 * is the only one Island can count down. Wall clock times, like the "until 15:00" it shows, so
 * it outlives a restart of the app or the phone.
 *
 * @property seenOn true once Android has said Do Not Disturb is on since this started. Until
 * then a reading that says it is off is older than the request, not an answer to it.
 */
internal data class FocusSession(
    val startedAtMillis: Long,
    val endsAtMillis: Long,
    val seenOn: Boolean = false,
) {
    fun remainingMs(nowMillis: Long): Long = (endsAtMillis - nowMillis).coerceAtLeast(0L)

    /** [EXTEND_MS] more, counted from the end, or from now when the end has already gone by. */
    fun extended(nowMillis: Long): FocusSession = copy(endsAtMillis = maxOf(endsAtMillis, nowMillis) + EXTEND_MS)

    /**
     * The session after one reading of how much Android lets through, or null once it is over:
     * its time is up, or Do Not Disturb went off after it had come on, because the user or
     * another app turned it off. A reading that says nothing changes nothing.
     */
    fun after(focus: FocusLevel?, nowMillis: Long): FocusSession? = when {
        nowMillis >= endsAtMillis -> null
        focus == null -> this
        focus != FocusLevel.OFF -> if (seenOn) this else copy(seenOn = true)
        seenOn -> null
        else -> this
    }

    /**
     * Whether the Island shows it now: only while Android says Do Not Disturb is on and some of
     * its time is left. One whose time is up but would not turn off has nothing to count down.
     */
    fun showsWith(focus: FocusLevel?, nowMillis: Long): Boolean =
        seenOn && nowMillis < endsAtMillis && focus != null && focus != FocusLevel.OFF

    companion object {
        /** What "+30 min" adds. */
        const val EXTEND_MS = 30L * MinuteClock.MINUTE_MS

        /** What the slider on the Home tab goes up by, its longest time and where it starts, in minutes. */
        const val STEP_MIN = 15L
        const val LONGEST_MIN = 240L
        const val USUAL_MIN = 60L

        const val ACTION_EXTEND = "extend"
        const val ACTION_END = "end"
    }
}

/**
 * The pill and the card of a [FocusSession]: the moon, and a ring that empties with "until
 * 15:00" beside it; opened, "Ends at 15:00 · 42 min left" with "+30 min" and "End now".
 *
 * The minutes left are words, so the caller publishes this again each time [MinuteClock.left]
 * changes. The ring moves by itself.
 *
 * @param endsAt the end as the phone's own clock writes a time, such as "15:00" or "3:00 PM"
 * @param nowElapsedRealtime the same moment as [nowMillis] on the clock the ring runs on
 */
internal fun focusContent(session: FocusSession, endsAt: String, nowMillis: Long, nowElapsedRealtime: Long): IslandContent {
    val left = session.remainingMs(nowMillis)
    return IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.MOON),
        accent = IslandPalette.FOCUS,
        title = FOCUS_TITLE,
        subtitle = "Ends at $endsAt \u00B7 ${MinuteClock.left(left)} left",
        accessory = IslandAccessory.Ring(
            IslandProgress.Timed(
                startElapsedRealtime = nowElapsedRealtime - (nowMillis - session.startedAtMillis).coerceAtLeast(0L),
                endElapsedRealtime = nowElapsedRealtime + left,
            ),
            label = "until $endsAt",
        ),
        actions = listOf(
            IslandAction(FocusSession.ACTION_EXTEND, "+30 min"),
            IslandAction(FocusSession.ACTION_END, "End now", role = IslandActionRole.PRIMARY),
        ),
    )
}

internal const val FOCUS_TITLE = "Do Not Disturb"
