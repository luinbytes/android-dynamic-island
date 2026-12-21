package dev.luinbytes.dynamicisland.sources

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import android.text.format.DateFormat
import dev.luinbytes.dynamicisland.IslandRuntime
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.calendar.CalendarEvent
import dev.luinbytes.dynamicisland.sources.calendar.CalendarProvider
import dev.luinbytes.dynamicisland.sources.calendar.NextUp
import dev.luinbytes.dynamicisland.sources.notification.LockScreenFacts
import java.util.Date
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Next up: the next event in the phone's calendar, for the minutes around its start. [NextUp]
 * decides what shows; this reads the calendar and publishes it.
 *
 * The calendar is read again whenever something may have changed: the calendar itself, a
 * setting, the clock or the time zone, the screen coming on, the app coming forward. Between
 * those, one handler on the main thread looks again at the next moment the pill can change.
 * Each read runs on a thread of its own, because a calendar app that is syncing, or a long run
 * of repeating events, can keep the provider busy for a while. There is no alarm and nothing
 * wakes the phone: Island has no timers of its own, so while the screen is off nothing moves,
 * and it is put right the moment the screen comes on. Titles, places and links stay in memory
 * and never reach the debug log.
 */
object CalendarSource : IslandAdapter {
    override val idPrefix = "calendar"

    /** Snooze changes the activity here and now; Join goes to another app and expects no answer. */
    override val actionsSettleInstantly = true

    /** How far ahead the calendar is read. It is read again 15 minutes before that runs out. */
    internal const val READ_AHEAD_MS = 24 * 60 * 60_000L

    /** A calendar app writes many rows while it syncs: one read for the whole burst. */
    internal const val SETTLE_MS = 1_000L
    private const val PUBLISHER = "dev.luinbytes.dynamicisland"

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var watching = false
    private var events: List<CalendarEvent> = emptyList()

    /** The end of the stretch [events] was read for. */
    private var readUntil = 0L

    /** Counts the reads started. A read that lands after a newer one started, or after Next up stopped, is dropped. */
    private var reads = 0L

    /** Snoozed occurrences, by [CalendarEvent.key], to when they may show again. */
    private val snoozedUntil = HashMap<String, Long>()
    private var published: Published? = null

    /** The next event the pull down glance last heard of, so it hears again only when that changes. */
    private var toldGlance: CalendarEvent? = null

    private class Published(val id: String, var event: CalendarEvent, val startedAt: Long, var revision: Long, var content: IslandContent)

    /** Stands in for the wall clock in unit tests. */
    @Volatile
    internal var clockForTest: (() -> Long)? = null

    private fun now(): Long = clockForTest?.invoke() ?: System.currentTimeMillis()

    /** Stands in for the thread that reads the calendar, in unit tests. */
    @Volatile
    internal var ioForTest: Executor? = null

    private val io: Executor by lazy {
        Executors.newSingleThreadExecutor { task -> Thread(task, "island-calendar").apply { isDaemon = true } }
    }

    private val tick = Runnable {
        if (now() >= readUntil - NextUp.LEAD_MS) refresh("day ahead") else show("time")
    }
    private val reread = Runnable { refresh("calendar changed") }
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            handler.removeCallbacks(reread)
            handler.postDelayed(reread, SETTLE_MS)
        }
    }

    /** The handler counts uptime, so a clock set by hand or by the network leaves it out of step. */
    private val clockChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh("clock changed")
    }

    override fun start(context: Context) {
        appContext = context.applicationContext
        refresh("start")
    }

    override fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        if (previous.nextUp != current.nextUp || previous.nextUpSkippedCalendars != current.nextUpSkippedCalendars) {
            refresh("settings")
        }
    }

    /** The Calendar permission may have been given or taken back in the Settings app. */
    override fun onForeground() = refresh("app opened")

    /** The handler did not count while the phone slept, so whatever is due is put right now. */
    override fun onScreenOn() = refresh("screen on")

    /**
     * Reads the calendar, then shows what is due once the read is back on the main thread. With
     * the switch off or no permission, stops and forgets, and drops any read still out.
     */
    internal fun refresh(why: String) {
        val context = appContext ?: return
        val on = IslandSettingsStore.settings.nextUp && CalendarProvider.permitted(context)
        watch(context, on)
        GlanceSource.nextEvent = if (on) ::nextForGlance else null
        val read = ++reads
        if (!on) {
            handler.removeCallbacks(tick)
            handler.removeCallbacks(reread)
            events = emptyList()
            snoozedUntil.clear()
            publish(null, 0L)
            tellGlance(now())
            return
        }
        val now = now()
        val until = now + READ_AHEAD_MS
        (ioForTest ?: io).execute {
            val found = CalendarProvider.events(context, now - NextUp.STAYS_MS, until)
            handler.post { onRead(read, found, until, why) }
        }
    }

    private fun onRead(read: Long, found: List<CalendarEvent>, until: Long, why: String) {
        if (read != reads) return
        events = found
        readUntil = until
        IslandLog.log("calendar", "read ${found.size} events for the day ahead ($why)")
        show(why)
    }

    /** Shows what is due now among the events last read, and looks again when that changes. */
    private fun show(why: String) {
        val settings = IslandSettingsStore.settings
        val now = now()
        snoozedUntil.values.removeAll { it <= now }
        val plan = NextUp.plan(events, now, settings.nextUpSkippedCalendars, snoozedUntil)
        publish(plan.shown, now)
        tellGlance(now)
        handler.removeCallbacks(tick)
        // The calendar is read again before an event past the day read could be due.
        val next = minOf(plan.nextChangeAt ?: Long.MAX_VALUE, readUntil - NextUp.LEAD_MS)
        handler.postDelayed(tick, (next - now).coerceAtLeast(1L))
        if (why != "time") IslandLog.log("calendar", "next up ${plan.shown?.phase ?: "none"}, looks again in ${(next - now) / 1_000L}s")
    }

    private fun watch(context: Context, wanted: Boolean) {
        if (wanted == watching) return
        try {
            if (wanted) {
                context.contentResolver.registerContentObserver(CalendarProvider.changes, true, observer)
                // A new time zone moves no event, but the start time the card shows.
                val clock = IntentFilter(Intent.ACTION_TIME_CHANGED).apply { addAction(Intent.ACTION_TIMEZONE_CHANGED) }
                // Sent by the system only, so nothing needs to be exported.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(clockChanged, clock, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(clockChanged, clock)
                }
            } else {
                context.contentResolver.unregisterContentObserver(observer)
                context.unregisterReceiver(clockChanged)
            }
            watching = wanted
            IslandLog.log("calendar", "watching the calendar=$wanted")
        } catch (error: RuntimeException) {
            IslandLog.log("calendar", "the calendar could not be watched: ${error.javaClass.simpleName}")
        }
    }

    /** Publishes [shown], or ends what showed. Another occurrence is another activity. */
    private fun publish(shown: NextUp.Shown?, now: Long) {
        val id = shown?.let { "$idPrefix:${it.event.key}" }
        val current = published
        if (current != null && current.id != id) {
            published = null
            // Discarded, not removed: a snoozed event comes back under the same ID.
            IslandStateEngine.discard(current.id)
            IslandLog.log("calendar", "next up ${current.id} ended")
        }
        if (shown == null || id == null) return
        val context = appContext ?: return
        val content = NextUp.content(shown, now, { time(context, it) }, sensitive = hidesPrivate(context))
        val elapsed = SystemClock.elapsedRealtime()
        val showing = published
        if (showing != null) showing.event = shown.event
        if (showing != null && showing.content == content) return
        if (showing == null) IslandLog.log("calendar", "next up $id started ${shown.phase} join=${shown.event.link?.service ?: "none"}")
        val record = showing?.also {
            it.revision += 1L
            it.content = content
        } ?: Published(id, shown.event, elapsed, 1L, content).also { published = it }
        IslandStateEngine.upsert(
            IslandSource(
                id = id,
                kind = IslandSourceKind.OTHER,
                lifecycle = IslandLifecycle.ACTIVE,
                revision = record.revision,
                publisherId = PUBLISHER,
                startedAtMillis = record.startedAt,
                updatedAtMillis = elapsed,
                content = content,
                priority = IslandPriority.NEXT_UP,
            ),
        )
    }

    /**
     * The next event of the calendar for the pull down glance, as Next up counts them. It may
     * be days away: the glance keeps only one that starts today.
     */
    private fun nextForGlance(now: Long): GlanceSource.NextEvent? {
        val context = appContext ?: return null
        val event = NextUp.upcoming(events, now, IslandSettingsStore.settings.nextUpSkippedCalendars) ?: return null
        return GlanceSource.NextEvent(event.title.trim().ifEmpty { NextUp.UNTITLED }, event.begin, private = hidesPrivate(context))
    }

    /**
     * Has the glance read [nextForGlance] again when the next event is another one: after a
     * read, once an event starts (the tick is due then anyway) and when Next up stops.
     */
    private fun tellGlance(now: Long) {
        val next = NextUp.upcoming(events, now, IslandSettingsStore.settings.nextUpSkippedCalendars)
        if (next == toldGlance) return
        toldGlance = next
        GlanceSource.refresh()
    }

    /** True when the lock screen keeps what notifications say to itself, and so what an event is called. */
    private fun hidesPrivate(context: Context): Boolean =
        LockScreenFacts.read(context).let { !it.showNotifications || it.hidesPrivateContent }

    /** A time of day as the phone writes it, "10:30" or "10:30 AM". */
    private fun time(context: Context, wall: Long): String = DateFormat.getTimeFormat(context).format(Date(wall))

    override fun performAction(sourceId: String, actionId: String): Boolean {
        val shown = published?.takeIf { it.id == sourceId } ?: return false
        return when (actionId) {
            NextUp.ACTION_SNOOZE -> {
                snoozedUntil[shown.event.key] = now() + NextUp.SNOOZE_MS
                IslandLog.log("calendar", "next up $sourceId snoozed for ${NextUp.SNOOZE_MS / 60_000L} min")
                show("snoozed")
                true
            }
            NextUp.ACTION_JOIN -> {
                val link = shown.event.link ?: return false
                IslandRuntime.unlockThen("join $sourceId") {
                    val opened = view(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)))
                    IslandLog.log("calendar", "join ${link.service} opened=$opened")
                    if (opened) IslandStateEngine.collapse()
                }
            }
            else -> false
        }
    }

    /** Opens the event in the calendar app, at this occurrence. */
    override fun open(sourceId: String): Boolean {
        val event = published?.takeIf { it.id == sourceId }?.event ?: return false
        return view(
            Intent(Intent.ACTION_VIEW, CalendarProvider.eventUri(event.eventId))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end),
        )
    }

    private fun view(intent: Intent): Boolean {
        val context = appContext ?: return false
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun diagnostics(): List<DiagnosticLine> {
        val context = appContext ?: return emptyList()
        val settings = IslandSettingsStore.settings
        val value = when {
            !settings.nextUp -> "off"
            !CalendarProvider.permitted(context) -> "on, Calendar not allowed"
            published != null -> "showing an event"
            else -> "${events.size} events in the day ahead"
        }
        return listOf(DiagnosticLine("Next up", value, if (settings.nextUp) CalendarProvider.permitted(context) else null))
    }

    /** Test hook: forget everything, as a fresh process would. */
    internal fun resetForTest() {
        appContext?.let { watch(it, false) }
        handler.removeCallbacks(tick)
        handler.removeCallbacks(reread)
        appContext = null
        events = emptyList()
        readUntil = 0L
        snoozedUntil.clear()
        published = null
        toldGlance = null
        GlanceSource.nextEvent = null
        clockForTest = null
        ioForTest = null
    }
}
