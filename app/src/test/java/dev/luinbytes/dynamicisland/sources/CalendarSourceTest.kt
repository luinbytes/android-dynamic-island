package dev.luinbytes.dynamicisland.sources

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import android.provider.Settings
import android.text.format.DateFormat
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.sources.calendar.NextUp
import java.time.Duration
import java.util.Date
import java.util.TimeZone
import java.util.concurrent.Executor
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Next up end to end, against a calendar provider that holds what each test puts in it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CalendarSourceTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val engine = IslandStateEngine
    private val minute = 60_000L

    /** The wall clock the source reads. It moves with the main looper's clock, as on a phone that is awake. */
    private val start = 1_800_000_000_000L
    private var looperAtStart = 0L

    /** How far the wall clock was set, by hand or by the network. The main looper's clock does not move with it. */
    private var clockSet = 0L
    private val zone: TimeZone = TimeZone.getDefault()
    private val begin = start + 8 * minute

    private val standup = mapOf<String, Any?>(
        Instances.EVENT_ID to 7L,
        Instances.CALENDAR_ID to 1L,
        Instances.BEGIN to begin,
        Instances.END to begin + 15 * minute,
        Instances.TITLE to "Design standup",
        Instances.EVENT_LOCATION to "Room 4",
        Instances.DESCRIPTION to "Agenda first. Join with Google Meet: https://meet.google.com/abc-defg-hij",
        Instances.ALL_DAY to 0,
        Instances.SELF_ATTENDEE_STATUS to CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED,
        Instances.STATUS to CalendarContract.Events.STATUS_CONFIRMED,
    )

    /** A calendar provider with the rows of [FakeCalendar.rows]. It counts what it is asked, and where. */
    class FakeCalendar : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
            queries++
            if (Looper.myLooper() == Looper.getMainLooper()) mainThreadQueries++
            val columns = projection ?: emptyArray()
            val cursor = MatrixCursor(columns)
            val path = uri.pathSegments
            if (path.firstOrNull() == "instances") {
                val from = path[2].toLong()
                val to = path[3].toLong()
                rows.filter { (it[Instances.END] as Long) >= from && (it[Instances.BEGIN] as Long) <= to }
                    .forEach { row -> cursor.addRow(columns.map { row[it] }) }
            }
            if (!failWhileReading) return cursor
            // A later window of rows that will not load, after the query itself answered.
            return object : android.database.CursorWrapper(cursor) {
                override fun moveToNext(): Boolean = throw IllegalStateException("window could not be loaded")
            }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

        companion object {
            val rows = mutableListOf<Map<String, Any?>>()
            var queries = 0
            var mainThreadQueries = 0
            var failWhileReading = false
        }
    }

    @Before
    fun setUp() {
        engine.threadGuard = { check(Looper.myLooper() == Looper.getMainLooper()) { "published off the main thread" } }
        engine.reset()
        IslandLog.clear()
        FakeCalendar.rows.clear()
        FakeCalendar.queries = 0
        FakeCalendar.mainThreadQueries = 0
        FakeCalendar.failWhileReading = false
        Robolectric.setupContentProvider(FakeCalendar::class.java, CalendarContract.AUTHORITY)
        CalendarSource.resetForTest()
        // A thread of its own, waited for, so every read has finished before the test goes on.
        CalendarSource.ioForTest = Executor { read -> thread(name = "calendar-read") { read.run() }.join() }
        looperAtStart = SystemClock.uptimeMillis()
        CalendarSource.clockForTest = { start + clockSet + SystemClock.uptimeMillis() - looperAtStart }
        IslandSettingsStore.setForTest(IslandSettings(nextUp = true))
    }

    @After
    fun tearDown() {
        CalendarSource.resetForTest()
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
        TimeZone.setDefault(zone)
    }

    private fun allow() = shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)

    private fun shown(): IslandSource? = engine.snapshot.sourcesById.values.singleOrNull { it.id.startsWith("calendar:") }

    private fun label(): String? = (shown()?.content?.accessory as? IslandAccessory.Label)?.text

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Runs what the main thread has been handed, and nothing timed for later. */
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** When [begin] is, as the phone writes a time of day in its time zone now. */
    private fun startsAt(): String = DateFormat.getTimeFormat(app).format(Date(begin))

    @Test
    fun withoutTheSwitchOrThePermissionTheCalendarIsNotEvenRead() {
        FakeCalendar.rows += standup
        IslandSettingsStore.setForTest(IslandSettings(nextUp = false))
        allow()
        CalendarSource.start(app)
        idle()
        assertNull(shown())

        IslandSettingsStore.setForTest(IslandSettings(nextUp = true))
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        CalendarSource.onForeground()
        idle()
        assertNull(shown())
        assertEquals(0, FakeCalendar.queries)
    }

    @Test
    fun theCalendarIsReadAwayFromTheMainThread() {
        FakeCalendar.rows += standup
        allow()
        CalendarSource.start(app)
        idle()
        assertEquals("8 min", label())
        assertEquals(1, FakeCalendar.queries)
        assertEquals("reads on the main thread", 0, FakeCalendar.mainThreadQueries)
    }

    @Test
    fun aReadThatLandsAfterTheSwitchWentOffShowsNothing() {
        FakeCalendar.rows += standup
        allow()
        // The read is done, and its answer waits for the main thread.
        CalendarSource.start(app)
        val before = IslandSettingsStore.settings
        IslandSettingsStore.setForTest(before.copy(nextUp = false))
        CalendarSource.onSettingsChanged(before, IslandSettingsStore.settings)
        idle()
        assertNull(shown())
        pass(minute)
        assertNull(shown())
    }

    @Test
    fun aReadOvertakenByANewerOneNeverShows() {
        FakeCalendar.rows += standup
        allow()
        CalendarSource.start(app)
        FakeCalendar.rows.clear()
        CalendarSource.onScreenOn()
        var flashed = false
        val stop = engine.addListener { snapshot -> if (snapshot.sourcesById.keys.any { it.startsWith("calendar:") }) flashed = true }
        idle()
        stop()
        assertFalse("the event the newer read no longer finds showed for a moment", flashed)
    }

    @Test
    fun anEventInEightMinutesShowsByNameAndNothingItSaysIsLogged() {
        FakeCalendar.rows += standup
        allow()
        CalendarSource.start(app)
        idle()

        val content = shown()!!.content
        assertEquals("Design standup", content.pillLabel)
        assertEquals("8 min", label())
        assertTrue(content.subtitle!!.endsWith(" \u00B7 Room 4"))
        assertEquals(listOf(NextUp.ACTION_JOIN, NextUp.ACTION_SNOOZE), content.actions.map { it.id })

        val log = IslandLog.lines().joinToString("\n")
        for (secret in listOf("Design", "standup", "Room 4", "meet.google.com", "abc-defg-hij", "Agenda")) {
            assertFalse("the log holds \"$secret\"", log.contains(secret))
        }
    }

    @Test
    fun itCountsDownByItselfSaysNowAndGoesFiveMinutesAfterTheStart() {
        FakeCalendar.rows += standup
        allow()
        CalendarSource.start(app)
        idle()
        assertEquals("8 min", label())
        pass(minute)
        assertEquals("7 min", label())
        pass(7 * minute)
        assertEquals("Now", label())
        pass(5 * minute - 1)
        assertEquals("Now", label())
        pass(1)
        assertNull(shown())
    }

    @Test
    fun anEventBeyondTheDayReadStillShowsWithNothingElseToWakeIt() {
        val later = begin + 30 * 60 * minute
        FakeCalendar.rows += standup + mapOf(Instances.BEGIN to later, Instances.END to later + 15 * minute)
        allow()
        CalendarSource.start(app)
        idle()
        assertNull(shown())

        pass(30 * 60 * minute)
        assertEquals("8 min", label())
    }

    @Test
    fun aClockSetForwardShowsWhatIsDueThenAtOnce() {
        val later = begin + 30 * 60 * minute
        FakeCalendar.rows += standup + mapOf(Instances.BEGIN to later, Instances.END to later + 15 * minute)
        allow()
        CalendarSource.start(app)
        idle()
        assertNull(shown())

        clockSet = 30 * 60 * minute
        app.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        idle()
        assertEquals("8 min", label())
    }

    @Test
    fun aNewTimeZoneShowsTheStartInItsTimeAtOnce() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        FakeCalendar.rows += standup
        allow()
        CalendarSource.start(app)
        idle()
        assertTrue(shown()!!.content.subtitle!!.startsWith(startsAt()))

        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        app.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        idle()
        assertTrue(shown()!!.content.subtitle!!.startsWith(startsAt()))
    }

    @Test
    fun snoozeHidesItForFiveMinutesAndThenItIsBack() {
        FakeCalendar.rows += standup
        allow()
        CalendarSource.start(app)
        idle()
        val id = shown()!!.id

        assertTrue(CalendarSource.performAction(id, NextUp.ACTION_SNOOZE))
        assertNull(shown())
        pass(NextUp.SNOOZE_MS - 1)
        assertNull(shown())
        pass(1)
        assertEquals(id, shown()?.id)
        assertEquals("3 min", label())
    }

    @Test
    fun aChangeInTheCalendarIsReadOnceItSettles() {
        allow()
        CalendarSource.start(app)
        idle()
        assertNull(shown())

        FakeCalendar.rows += standup
        app.contentResolver.notifyChange(CalendarContract.Events.CONTENT_URI, null)
        app.contentResolver.notifyChange(CalendarContract.Events.CONTENT_URI, null)
        val before = FakeCalendar.queries
        pass(CalendarSource.SETTLE_MS)
        assertEquals("one read for the burst", before + 1, FakeCalendar.queries)
        assertEquals("8 min", label())

        FakeCalendar.rows.clear()
        app.contentResolver.notifyChange(CalendarContract.Events.CONTENT_URI, null)
        pass(CalendarSource.SETTLE_MS)
        assertNull(shown())
    }

    @Test
    fun declinedAllDayAndLeftOutEventsStayAway() {
        allow()
        FakeCalendar.rows += standup + (Instances.SELF_ATTENDEE_STATUS to CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED)
        FakeCalendar.rows += standup + mapOf(Instances.EVENT_ID to 8L, Instances.ALL_DAY to 1)
        CalendarSource.start(app)
        idle()
        assertNull(shown())

        FakeCalendar.rows.clear()
        FakeCalendar.rows += standup
        CalendarSource.onScreenOn()
        idle()
        assertEquals("8 min", label())

        val before = IslandSettingsStore.settings
        IslandSettingsStore.setForTest(before.copy(nextUpSkippedCalendars = setOf(1L)))
        CalendarSource.onSettingsChanged(before, IslandSettingsStore.settings)
        idle()
        assertNull(shown())
    }

    @Test
    fun switchingItOffEndsWhatShows() {
        FakeCalendar.rows += standup
        allow()
        CalendarSource.start(app)
        idle()
        assertEquals("8 min", label())

        val before = IslandSettingsStore.settings
        IslandSettingsStore.setForTest(before.copy(nextUp = false))
        CalendarSource.onSettingsChanged(before, IslandSettingsStore.settings)
        idle()
        assertNull(shown())
        // And nothing comes back on its own.
        pass(minute)
        assertNull(shown())
    }

    @Test
    fun joinOpensTheMeetingAndATapOpensTheEventInTheCalendar() {
        FakeCalendar.rows += standup
        allow()
        CalendarSource.start(app)
        idle()
        val id = shown()!!.id

        assertTrue(CalendarSource.performAction(id, NextUp.ACTION_JOIN))
        val join = shadowOf(app).nextStartedActivity
        assertEquals(Uri.parse("https://meet.google.com/abc-defg-hij"), join.data)

        assertTrue(CalendarSource.open(id))
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(CalendarContract.Events.CONTENT_URI.buildUpon().appendPath("7").build(), opened.data)
        assertEquals(begin, opened.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0L))

        assertFalse(CalendarSource.open("calendar:other"))
    }

    @Test
    fun itIsPrivateOnTheLockScreenWhereThePhoneHidesSensitiveContent() {
        FakeCalendar.rows += standup
        allow()
        Settings.Secure.putInt(app.contentResolver, "lock_screen_allow_private_notifications", 0)
        CalendarSource.start(app)
        idle()
        assertTrue(shown()!!.content.sensitive)

        Settings.Secure.putInt(app.contentResolver, "lock_screen_allow_private_notifications", 1)
        CalendarSource.onScreenOn()
        idle()
        assertFalse(shown()!!.content.sensitive)
    }

    @Test
    fun rowsThatFailToLoadAfterTheQueryReadAsNothing() {
        allow()
        FakeCalendar.rows += standup
        FakeCalendar.failWhileReading = true
        assertTrue(dev.luinbytes.dynamicisland.sources.calendar.CalendarProvider.events(app, 0L, Long.MAX_VALUE).isEmpty())
        assertTrue(dev.luinbytes.dynamicisland.sources.calendar.CalendarProvider.calendars(app).isEmpty())
    }
}
