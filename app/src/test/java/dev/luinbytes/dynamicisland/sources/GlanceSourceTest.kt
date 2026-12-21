package dev.luinbytes.dynamicisland.sources

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the glance's owner hands the engine, and when. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GlanceSourceTest {
    private val engine = IslandStateEngine
    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var locale: Locale
    private lateinit var zone: TimeZone

    /** Monday 21 December 2026, 09:00 local time. */
    private val monday = at(21, 9, 0)

    private fun at(day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, day, hour, minute) }.timeInMillis

    @Before
    fun setUp() {
        locale = Locale.getDefault()
        zone = TimeZone.getDefault()
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
        engine.threadGuard = {}
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
        GlanceSource.clock = { monday }
        GlanceSource.nextEvent = null
    }

    @After
    fun tearDown() {
        GlanceSource.nextEvent = null
        GlanceSource.clock = System::currentTimeMillis
        IslandSettingsStore.setForTest(IslandSettings())
        engine.reset()
        Locale.setDefault(locale)
        TimeZone.setDefault(zone)
    }

    private val ready: IslandGlance? get() = engine.snapshot.glance?.content?.glance

    /** The short day the phone's locale writes, such as "Mon, 21 Dec" here or "Mon, Dec 21" in the US. */
    private fun shortDay(millis: Long): String =
        java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.UK, "EEEdMMM"), Locale.UK)
            .format(java.util.Date(millis))

    @Test
    fun itIsReadyFromTheStartWithTheDateAsThePhoneWritesIt() {
        GlanceSource.start(context)
        val date = ready?.date.orEmpty()
        assertEquals(shortDay(monday), date)
        assertTrue(date, date.contains("Mon") && date.contains("21") && date.contains("Dec") && !date.contains("2026"))
        assertNull("nothing reads the calendar", ready?.event)
    }

    @Test
    fun theSwitchTakesItAwayAndGivesItBack() {
        GlanceSource.start(context)
        val off = IslandSettings(pullDownGlance = false)
        IslandSettingsStore.setForTest(off)
        GlanceSource.onSettingsChanged(IslandSettings(), off)
        assertNull(engine.snapshot.glance)
        IslandSettingsStore.setForTest(IslandSettings())
        GlanceSource.onSettingsChanged(off, IslandSettings())
        assertNotNull(engine.snapshot.glance)
    }

    @Test
    fun theNextEventOfTheDayShowsAtItsTime() {
        GlanceSource.nextEvent = { GlanceSource.NextEvent(" Standup ", at(21, 10, 30), private = false) }
        GlanceSource.start(context)
        assertEquals("Standup", ready?.event?.title)
        assertTrue("as the phone's clock writes it", ready?.event?.time.orEmpty().startsWith("10:30"))
    }

    @Test
    fun anEventOfAnotherDayIsLeftOut() {
        GlanceSource.nextEvent = { GlanceSource.NextEvent("Dentist", at(22, 8, 0), private = false) }
        GlanceSource.start(context)
        assertNull(ready?.event)
    }

    @Test
    fun aPrivateEventIsMarkedSoTheLockScreenHidesItsTitle() {
        GlanceSource.nextEvent = { GlanceSource.NextEvent("Doctor", at(21, 16, 0), private = true) }
        GlanceSource.start(context)
        assertTrue(ready?.event?.private == true)
    }

    @Test
    fun theDayTurningIsCaughtAtTheNextLook() {
        GlanceSource.start(context)
        GlanceSource.clock = { at(22, 0, 1) }
        GlanceSource.onScreenOn()
        assertEquals(shortDay(at(22, 0, 1)), ready?.date)
    }

    @Test
    fun nothingNewPublishesNothing() {
        GlanceSource.start(context)
        val version = engine.snapshot.version
        GlanceSource.refresh()
        assertEquals(version, engine.snapshot.version)
    }

    @Test
    fun theLogSaysWhichPartsItHasAndNeverWhatTheySay() {
        GlanceSource.nextEvent = { GlanceSource.NextEvent("Standup", at(21, 10, 30), private = false) }
        GlanceSource.start(context)
        val log = IslandLog.lines().joinToString("\n")
        assertTrue(log, log.contains("ready event=true"))
        assertFalse(log.contains("Standup"))
        assertFalse(log.contains(shortDay(monday)))
        assertFalse(log.contains("10:30"))
    }

    @Test
    fun theBatteriesAreThePhonesFirstAndLowOnlyWhenNotCharging() {
        val low = DeviceSource.glanceBatteries(DeviceSignalSnapshot(batteryPercent = 18, charging = false, plugType = 0))
        assertEquals(listOf(IslandGlance.Battery(IslandGlance.Device.PHONE, 18)), low)
        assertTrue(low.single().low)
        val plugged = DeviceSource.glanceBatteries(DeviceSignalSnapshot(batteryPercent = 18, charging = true, plugType = 1))
        assertFalse(plugged.single().low)
        assertTrue("an unknown level is not shown", DeviceSource.glanceBatteries(DeviceSignalSnapshot()).isEmpty())
    }

    @Test
    fun aTapOpensThisApp() {
        GlanceSource.start(context)
        assertTrue(GlanceSource.open(IslandGlance.ID))
        assertFalse(GlanceSource.open("glance:other"))
    }
}
