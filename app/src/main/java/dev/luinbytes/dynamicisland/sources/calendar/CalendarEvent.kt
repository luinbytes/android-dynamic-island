package dev.luinbytes.dynamicisland.sources.calendar

/**
 * One occurrence of an event from the phone's calendar: a single meeting of a series has its own.
 * Read from the calendar provider and held in memory only, never stored or logged. The event's
 * description is not kept: only the meeting link found in it.
 *
 * @param begin when it starts, as wall clock time
 * @param end when it ends, as wall clock time. Can equal [begin] for an event with no length.
 * @param place where it is, as the event says, or null when it names no place or only a link
 * @param declined true when the user said they will not go
 * @param cancelled true when the organiser called it off but it is still in the calendar
 */
data class CalendarEvent(
    val eventId: Long,
    val calendarId: Long,
    val begin: Long,
    val end: Long,
    val title: String,
    val place: String? = null,
    val link: MeetingLink? = null,
    val allDay: Boolean = false,
    val declined: Boolean = false,
    val cancelled: Boolean = false,
) {
    /** Names this occurrence: an event that repeats has the same [eventId] every time. */
    val key: String get() = "$eventId-$begin"
}

/** The video call services whose links Join opens, and the name the card gives each. */
enum class MeetingService(val label: String, private val hosts: List<String>) {
    MEET("Meet", listOf("meet.google.com")),
    ZOOM("Zoom", listOf("zoom.us", "zoomgov.com")),
    TEAMS("Teams", listOf("teams.microsoft.com", "teams.live.com")),
    WEBEX("Webex", listOf("webex.com"));

    /** True for one of the service's hosts or a host under it, such as "us02web.zoom.us". */
    fun serves(host: String): Boolean = hosts.any { host == it || host.endsWith(".$it") }
}

/** A link that joins a call. [url] always starts with "https://". */
data class MeetingLink(val url: String, val service: MeetingService)

/** Finds the link to join a call in what an event says about itself. */
object MeetingLinks {
    /**
     * A web address with or without its scheme. The path stops at white space, quotes and angle
     * brackets, so a link inside an HTML description is found without its markup.
     */
    private val address = Regex("""(?i)\b(https?://)?((?:[a-z0-9-]+\.)+[a-z]{2,})(/[^\s<>"'\]]*)?""")

    /** Ends a sentence or a list rather than the link: "Join at zoom.us/j/1." */
    private const val TRAILING = ".,;:!?)"

    /**
     * The first link to a [MeetingService] meeting in [texts], looked through in order, such as
     * the location before the description. A service's home page is no meeting: a link needs a
     * path. Null when there is none.
     */
    fun find(vararg texts: String?): MeetingLink? {
        for (text in texts) {
            if (text.isNullOrBlank()) continue
            for (match in address.findAll(text)) {
                val host = match.groupValues[2].lowercase()
                val service = MeetingService.entries.firstOrNull { it.serves(host) } ?: continue
                val path = match.groupValues[3].trimEnd { it in TRAILING }
                if (path.length <= 1) continue
                return MeetingLink("https://$host$path", service)
            }
        }
        return null
    }

    /**
     * Where an event with this location is, for the card. A location that holds a web link is
     * where to join, not where to go, and is left to the Join button and the service's name.
     */
    fun place(location: String?): String? =
        location?.trim()?.takeIf { it.isNotEmpty() && "://" !in it && find(it) == null }
}
