package dev.luinbytes.dynamicisland.sources.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import dev.luinbytes.dynamicisland.core.IslandLog

/** A calendar the user may leave out of Next up. Shown on the Activities tab only, never logged. */
data class CalendarChoice(val id: Long, val name: String, val account: String?)

/**
 * The phone's calendar, read through Android's calendar provider and turned into plain values at
 * once. Read only: Island never writes to a calendar. Every read answers empty without the
 * Calendar permission, and a provider that fails is logged by the kind of failure alone.
 */
object CalendarProvider {
    /** The whole calendar provider. Everything under it says when an event or a calendar changes. */
    val changes = CalendarContract.CONTENT_URI

    fun permitted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private val instanceColumns = arrayOf(
        Instances.EVENT_ID,
        Instances.CALENDAR_ID,
        Instances.BEGIN,
        Instances.END,
        Instances.TITLE,
        Instances.EVENT_LOCATION,
        Instances.DESCRIPTION,
        Instances.ALL_DAY,
        Instances.SELF_ATTENDEE_STATUS,
        Instances.STATUS,
    )

    /**
     * Every occurrence that overlaps [from] to [to], wall clock times, in the calendars the
     * calendar app shows, earliest first. A repeating event has one per time it happens.
     */
    fun events(context: Context, from: Long, to: Long): List<CalendarEvent> {
        if (!permitted(context)) return emptyList()
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, to)
        }.build()
        return read("events", {
            context.contentResolver.query(uri, instanceColumns, "${Instances.VISIBLE} = 1", null, "${Instances.BEGIN} ASC")
        }) { cursor ->
            val out = ArrayList<CalendarEvent>(cursor.count)
            while (cursor.moveToNext()) out += event(cursor)
            out
        }
    }

    private fun event(c: Cursor): CalendarEvent {
        val location = c.string(Instances.EVENT_LOCATION)
        return CalendarEvent(
            eventId = c.long(Instances.EVENT_ID),
            calendarId = c.long(Instances.CALENDAR_ID),
            begin = c.long(Instances.BEGIN),
            end = c.long(Instances.END),
            title = c.string(Instances.TITLE).orEmpty(),
            place = MeetingLinks.place(location),
            // The description is looked through for the link and then let go of.
            link = MeetingLinks.find(location, c.string(Instances.DESCRIPTION)),
            allDay = c.long(Instances.ALL_DAY) != 0L,
            declined = c.long(Instances.SELF_ATTENDEE_STATUS) == Attendees.ATTENDEE_STATUS_DECLINED.toLong(),
            cancelled = c.long(Instances.STATUS) == Events.STATUS_CANCELED.toLong(),
        )
    }

    /** The calendars the calendar app shows, by name, for the user to pick from. */
    fun calendars(context: Context): List<CalendarChoice> {
        if (!permitted(context)) return emptyList()
        val columns = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME)
        return read("calendars", {
            context.contentResolver.query(Calendars.CONTENT_URI, columns, "${Calendars.VISIBLE} = 1", null, null)
        }) { cursor ->
            val out = ArrayList<CalendarChoice>(cursor.count)
            while (cursor.moveToNext()) {
                val account = cursor.string(Calendars.ACCOUNT_NAME)
                val name = cursor.string(Calendars.CALENDAR_DISPLAY_NAME)?.takeIf { it.isNotBlank() } ?: account ?: "Calendar"
                out += CalendarChoice(cursor.long(Calendars._ID), name, account?.takeIf { it != name })
            }
            out.sortedWith(compareBy({ it.account.orEmpty().lowercase() }, { it.name.lowercase() }))
        }
    }

    /** Where the calendar app opens one event. */
    fun eventUri(eventId: Long) = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)

    /**
     * Queries and reads the rows in one guard: a later window of a cursor can fail to load after
     * the query itself answered. Any failure answers empty.
     */
    private inline fun <T> read(what: String, query: () -> Cursor?, rows: (Cursor) -> List<T>): List<T> = try {
        query()?.use(rows).orEmpty()
    } catch (error: RuntimeException) {
        IslandLog.log("calendar", "reading $what failed: ${error.javaClass.simpleName}")
        emptyList()
    }

    private fun Cursor.string(column: String): String? = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getString)

    private fun Cursor.long(column: String): Long = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong) ?: 0L
}
