package dev.luinbytes.dynamicisland.geometry

import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** The clock of a still Island's pill: what it says, when it changes, and the room it gets. */
class MinuteClockTest {
    private val minute = 60_000L
    private val second = 1_000L

    @Test
    fun timeLeftRoundsUpAsAKitchenTimerCounts() {
        assertEquals("5 min", MinuteClock.left(4 * minute + 30 * second))
        assertEquals("5 min", MinuteClock.left(5 * minute))
        assertEquals("6 min", MinuteClock.left(5 * minute + 1L))
        assertEquals("1 min", MinuteClock.left(1L))
        assertEquals("0 min", MinuteClock.left(0L))
        assertEquals("a timer that ran over says it has run out", "0 min", MinuteClock.left(-3 * second))
        assertEquals("59 min", MinuteClock.left(59 * minute))
        assertEquals("1 h", MinuteClock.left(59 * minute + 30 * second))
        assertEquals("1 h 1 min", MinuteClock.left(60 * minute + 1L))
        assertEquals("1 h 12 min", MinuteClock.left(72 * minute))
        assertEquals("10 h", MinuteClock.left(600 * minute))
    }

    @Test
    fun timeGoneByRoundsDownAndTheFirstMinuteIsUnderAMinute() {
        assertEquals("<1 min", MinuteClock.since(0L))
        assertEquals("<1 min", MinuteClock.since(59 * second + 999L))
        assertEquals("<1 min", MinuteClock.since(-5 * second))
        assertEquals("1 min", MinuteClock.since(minute))
        assertEquals("5 min", MinuteClock.since(5 * minute + 59 * second))
        assertEquals("1 h", MinuteClock.since(60 * minute))
        assertEquals("1 h 12 min", MinuteClock.since(72 * minute + 59 * second))
        assertEquals("25 h 3 min", MinuteClock.since((25 * 60 + 3) * minute))
    }

    @Test
    fun eachReadingHoldsUntilTheMomentItChangesAndNoLonger() {
        val random = Random(7)
        repeat(2_000) {
            val ms = random.nextInt(24 * 60 * 60 * 1000).toLong() + 1L
            val left = MinuteClock.leftHoldsMs(ms)
            assertTrue(left in 1L..minute)
            assertEquals("still the same just before", MinuteClock.left(ms), MinuteClock.left(ms - left + 1L))
            assertNotEquals("changed once it has gone", MinuteClock.left(ms), MinuteClock.left(ms - left))

            val since = MinuteClock.sinceHoldsMs(ms)
            assertTrue(since in 1L..minute)
            assertEquals(MinuteClock.since(ms), MinuteClock.since(ms + since - 1L))
            assertNotEquals(MinuteClock.since(ms), MinuteClock.since(ms + since))
        }
        assertEquals("a timer that has run out changes no more", 0L, MinuteClock.leftHoldsMs(0L))
    }

    private fun textDp(text: String) = IslandSizing.textWidthDp(text, IslandSizing.COMPACT_SP, medium = true)

    @Test
    fun aCountdownGetsRoomForEveryReadingUntilItEnds() {
        val now = 1_000_000L
        for (leftMinutes in listOf(0L, 1L, 9L, 10L, 59L, 60L, 61L, 72L, 599L, 600L, 1_234L)) {
            for (extra in listOf(0L, 1L, 30 * second)) {
                val remaining = leftMinutes * minute + extra
                val room = IslandSizing.accessoryWidthDp(IslandAccessory.Countdown(now + remaining), nowElapsedRealtime = now, minutes = true)
                var later = remaining
                while (later >= 0L) {
                    val reading = MinuteClock.left(later)
                    assertTrue("$reading fits the room taken with ${MinuteClock.left(remaining)} left", textDp(reading) <= room)
                    later -= minute
                }
            }
        }
    }

    @Test
    fun aStopwatchGetsRoomForTenMinutesFromTheStartAndAMinuteAhead() {
        val start = 1_000_000L
        for (goneMinutes in listOf(0L, 1L, 8L, 9L, 30L, 58L, 59L, 60L, 119L, 599L, 600L)) {
            val now = start + goneMinutes * minute + 20 * second
            val room = IslandSizing.accessoryWidthDp(IslandAccessory.Stopwatch(start), nowElapsedRealtime = now, minutes = true)
            val until = maxOf(10L, goneMinutes + 1L)
            for (m in 0L..until) {
                val reading = MinuteClock.since(m * minute + 59 * second)
                assertTrue("$reading fits the room taken at $goneMinutes min", textDp(reading) <= room)
            }
        }
    }

    @Test
    fun thePillOfAStillIslandHasRoomForItsReadingWhereSecondsWouldHaveLess() {
        val now = 1_000_000L
        val timer = IslandContent(
            template = IslandTemplate.TIMER,
            icon = IslandIcon.Glyph(IslandGlyph.TIMER),
            accent = IslandPalette.TIMER,
            title = "Timer",
            accessory = IslandAccessory.Countdown(now + 72 * minute),
        )
        fun trailing(minutes: Boolean) = IslandSizing.request(
            IslandPresentation.COMPACT,
            timer,
            bubbleCount = 0,
            nowElapsedRealtime = now,
            minutes = minutes,
        ).trailingDp
        assertTrue(textDp("1 h 12 min") <= trailing(minutes = true))
        assertTrue("seconds need less: 1:12:00", trailing(minutes = false) < trailing(minutes = true))
        // A card is opened, and drawn, only for a while, so it keeps the seconds.
        val card = IslandSizing.request(IslandPresentation.EXPANDED, timer, bubbleCount = 0, nowElapsedRealtime = now, minutes = true)
        assertEquals(IslandSizing.request(IslandPresentation.EXPANDED, timer, bubbleCount = 0, nowElapsedRealtime = now), card)
    }
}
