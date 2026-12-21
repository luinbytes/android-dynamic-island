package dev.luinbytes.dynamicisland.sources

import android.Manifest
import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import android.provider.Settings
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.geometry.IslandCards
import dev.luinbytes.dynamicisland.sources.CalendarSourceTest.FakeCalendar
import java.time.Duration
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executor
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** The glance's event line, read from the calendar Next up reads, end to end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GlanceCalendarTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val engine = IslandStateEngine
    private val minute = 60_000L
    private val locale: Locale = Locale.getDefault()
    private val zone: TimeZone = TimeZone.getDefault()
    private var looperAtStart = 0L

    /** Monday 21 December 2026 at [hour]:[min] in London, the time zone each test runs in. */
    private fun at(hour: Int, min: Int): Long =
        Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 21, hour, min) }.timeInMillis

    private fun event(id: Long, title: String, hour: Int, min: Int, calendar: Long = 1L) = mapOf<String, Any?>(
        Instances.EVENT_ID to id,
        Instances.CALENDAR_ID to calendar,
        Instances.BEGIN to at(hour, min),
        Instances.END to at(hour, min) + 15 * minute,
        Instances.TITLE to title,
        Instances.ALL_DAY to 0,
        Instances.SELF_ATTENDEE_STATUS to CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED,
        Instances.STATUS to CalendarContract.Events.STATUS_CONFIRMED,
    )

    @Before
    fun setUp() {
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        Settings.Secure.putInt(app.contentResolver, "lock_screen_allow_private_notifications", 1)
        engine.threadGuard = { check(Looper.myLooper() == Looper.getMainLooper()) { "published off the main thread" } }
        engine.reset()
        IslandLog.clear()
        FakeCalendar.rows.clear()
        Robolectric.setupContentProvider(FakeCalendar::class.java, CalendarContract.AUTHORITY)
        CalendarSource.resetForTest()
        CalendarSource.ioForTest = Executor { read -> thread(name = "calendar-read") { read.run() }.join() }
        // Both read one wall clock, 09:00 at the start, that moves with the main looper.
        looperAtStart = SystemClock.uptimeMillis()
        val nine = at(9, 0)
        val clock = { nine + SystemClock.uptimeMillis() - looperAtStart }
        CalendarSource.clockForTest = clock
        GlanceSource.clock = clock
        IslandSettingsStore.setForTest(IslandSettings(nextUp = true))
    }

    @After
    fun tearDown() {
        CalendarSource.resetForTest()
        GlanceSource.clock = System::currentTimeMillis
        IslandSettingsStore.setForTest(IslandSettings())
        engine.reset()
        Locale.setDefault(locale)
        TimeZone.setDefault(zone)
    }

    private fun allow() = shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)

    /** Both start, in the order the app starts them, and what they posted runs. */
    private fun start() {
        CalendarSource.start(app)
        GlanceSource.start(app)
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Hands a new setting to both, as the app does. */
    private fun change(to: IslandSettings) {
        val before = IslandSettingsStore.settings
        IslandSettingsStore.setForTest(to)
        CalendarSource.onSettingsChanged(before, to)
        GlanceSource.onSettingsChanged(before, to)
        idle()
    }

    /** The event line of the glance kept ready, as its card writes it. Null when it has none. */
    private fun line(locked: Boolean = false): String? =
        engine.snapshot.glance?.content?.forDisplay(locked)?.glance?.event?.let(IslandCards::eventLine)

    @Test
    fun withNextUpOnAndAllowedItNamesTheNextEventAndTheLogNeverDoes() {
        FakeCalendar.rows += event(7L, "Standup", 10, 30)
        allow()
        start()
        assertEquals("Standup at 10:30", line())

        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("ready event=true"))
        assertFalse(log.contains("Standup"))
        assertFalse(log.contains("10:30"))
    }

    @Test
    fun withNextUpOffOrNotAllowedItHasNoEventAndSwitchingFollowsAtOnce() {
        FakeCalendar.rows += event(7L, "Standup", 10, 30)
        allow()
        IslandSettingsStore.setForTest(IslandSettings(nextUp = false))
        start()
        assertNotNull("the glance itself is there", engine.snapshot.glance)
        assertNull(line())
        assertTrue(GlanceSource.diagnostics().single().value.contains("calendar not read"))

        change(IslandSettings(nextUp = true))
        assertEquals("Standup at 10:30", line())

        change(IslandSettings(nextUp = false))
        assertNull(line())

        IslandSettingsStore.setForTest(IslandSettings(nextUp = true))
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        CalendarSource.onForeground()
        idle()
        assertNull(line())
    }

    @Test
    fun onALockedPhoneThatHidesPrivateContentOnlyTheTimeShows() {
        FakeCalendar.rows += event(7L, "Standup", 10, 30)
        allow()
        Settings.Secure.putInt(app.contentResolver, "lock_screen_allow_private_notifications", 0)
        start()
        assertEquals("Event at 10:30", line(locked = true))
        assertEquals("Standup at 10:30", line(locked = false))
    }

    @Test
    fun itCountsWhatNextUpCountsInTheCalendarsChosen() {
        FakeCalendar.rows += event(6L, "Declined", 10, 0, calendar = 2L) +
            (Instances.SELF_ATTENDEE_STATUS to CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED)
        FakeCalendar.rows += event(8L, "Away day", 10, 15, calendar = 2L) + (Instances.ALL_DAY to 1)
        FakeCalendar.rows += event(7L, "Standup", 10, 30, calendar = 1L)
        FakeCalendar.rows += event(9L, "Lunch", 12, 30, calendar = 2L)
        allow()
        start()
        assertEquals("Standup at 10:30", line())

        change(IslandSettings(nextUp = true, nextUpSkippedCalendars = setOf(1L)))
        assertEquals("Lunch at 12:30", line())
    }

    @Test
    fun aChangeInTheCalendarReachesIt() {
        allow()
        start()
        assertNull(line())

        FakeCalendar.rows += event(7L, "Standup", 10, 30)
        app.contentResolver.notifyChange(CalendarContract.Events.CONTENT_URI, null)
        pass(CalendarSource.SETTLE_MS)
        assertEquals("Standup at 10:30", line())
    }

    @Test
    fun onceAnEventStartsItMovesOnToTheNextByItself() {
        FakeCalendar.rows += event(7L, "Standup", 10, 30)
        FakeCalendar.rows += event(9L, "Lunch", 12, 30)
        allow()
        start()
        assertEquals("Standup at 10:30", line())

        pass(90 * minute - 1)
        assertEquals("Standup at 10:30", line())
        pass(1)
        assertEquals("Lunch at 12:30", line())

        pass(3 * 60 * minute)
        assertNull("no event left today", line())
    }
}
