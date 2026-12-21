package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import dev.luinbytes.dynamicisland.sources.notification.NavigationCues.TurnMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationCuesTest {
    private val maps = NotificationFacts(
        key = "0|com.google.android.apps.maps|1|null|10001",
        packageName = "com.google.android.apps.maps",
        isOngoing = true,
        channelId = "navigation_notification_channel",
    )

    private fun parse(
        title: String?,
        text: String?,
        subText: String? = null,
        critical: String? = null,
    ) = NavigationCues.parse(maps.copy(title = title, text = text, subText = subText, shortCriticalText = critical))

    // region Reading the notification

    @Test
    fun aDistanceInTheTitleLeavesTheTextAsTheInstruction() {
        assertEquals(
            NavigationCue(instruction = "Turn left onto Main St", distance = "200 m", meters = 200.0, eta = "12 min · 10:42"),
            parse("200 m", "Turn left onto Main St", subText = "12 min · 10:42"),
        )
    }

    @Test
    fun aDistanceInTheTextLeavesTheTitleAsTheInstruction() {
        assertEquals(
            NavigationCue(instruction = "Turn right onto Elm Rd", distance = "0.3 mi", meters = 0.3 * 1609.344, eta = "ETA 9:15"),
            parse("Turn right onto Elm Rd", "0.3 mi", subText = "ETA 9:15"),
        )
    }

    @Test
    fun metricAndImperialDistancesAreReadInMetres() {
        assertEquals(1200.0, NavigationCues.meters("1.2 km")!!, 1e-6)
        assertEquals(350.0, NavigationCues.meters("350 m")!!, 1e-6)
        assertEquals(500 * 0.3048, NavigationCues.meters("500 ft")!!, 1e-6)
        assertEquals(1200 * 0.3048, NavigationCues.meters("1,200 ft")!!, 1e-6)
        assertEquals(80 * 0.9144, NavigationCues.meters("80 yd")!!, 1e-6)
        assertEquals(1609.344, NavigationCues.meters("1 mi")!!, 1e-6)
        assertEquals(1500.0, NavigationCues.meters("1.5KM")!!, 1e-6)
    }

    @Test
    fun aCommaCanBeTheDecimalPoint() {
        assertEquals(1500.0, NavigationCues.meters("1,5 km")!!, 1e-6)
        assertEquals(0.2 * 1609.344, NavigationCues.meters("0,2 mi")!!, 1e-6)
        assertEquals(1200.0, parse("1,2 km", "Links abbiegen").meters!!, 1e-6)
    }

    @Test
    fun aNoBreakSpaceBetweenNumberAndUnitIsStillADistance() {
        assertEquals(200.0, NavigationCues.meters("200\u00A0m")!!, 1e-6)
        assertEquals(1500.0, NavigationCues.meters("1,5\u202Fkm")!!, 1e-6)
        assertEquals("Tourner à gauche", parse("200\u00A0m", "Tourner à gauche").instruction)
    }

    @Test
    fun theShortCriticalTextIsTheDistanceWhenThereIsOne() {
        val cue = parse("Head north", "Toward Main St", subText = "5 min", critical = "150 m")
        assertEquals("150 m", cue.distance)
        assertEquals(150.0, cue.meters!!, 1e-6)
        assertEquals("Head north", cue.instruction)
        assertEquals("5 min", cue.eta)
        // It wins over a distance in the title too.
        assertEquals("90 m", parse("100 m", "Turn left", critical = "90 m").distance)
    }

    @Test
    fun wordsThatOnlyLookLikeDistancesAreNot() {
        for (line in listOf("5 min", "12 mins", "Main St", "Turn left onto A40", "10:42 arrival", "3 miles of traffic", "Exit 12", null)) {
            assertNull(line, NavigationCues.meters(line))
        }
        // Neither line is a distance: the title leads, and the text stands in for the time of arrival.
        assertEquals(
            NavigationCue(instruction = "Rerouting", distance = null, meters = null, eta = "Finding a faster route"),
            parse("Rerouting", "Finding a faster route"),
        )
    }

    @Test
    fun aSentenceThatMentionsADistanceIsTheInstructionNotTheDistance() {
        val cue = parse("Continue on the A40 for 3 km", "500 m")
        assertEquals("Continue on the A40 for 3 km", cue.instruction)
        assertEquals("500 m", cue.distance)
    }

    @Test
    fun anInstructionThatEndsInADistanceIsStillTheInstruction() {
        val cue = parse("Turn left in 100 m", "50 m")
        assertEquals("Turn left in 100 m", cue.instruction)
        assertEquals("50 m", cue.distance)
        assertEquals(50.0, cue.meters!!, 1e-6)
    }

    @Test
    fun thousandsGroupedWithSpacesAreReadWhole() {
        assertEquals(1200.0, NavigationCues.meters("1 200 m")!!, 1e-6)
        assertEquals(1200.0, NavigationCues.meters("1\u202F200 m")!!, 1e-6)
        assertEquals(12_500.0, NavigationCues.meters("12\u00A0500\u00A0m")!!, 1e-6)
        assertEquals(1200.0, parse("1 200 m", "Turn right").meters!!, 1e-6)
    }

    // endregion

    // region Recognising directions

    @Test
    fun theNavigationCategoryIsDirections() {
        assertTrue(NavigationCues.isNavigation(maps.copy(channelId = "other", category = Notification.CATEGORY_NAVIGATION)))
    }

    @Test
    fun anOngoingPostOnAChannelNamedForNavigationIsDirections() {
        for (channel in listOf("navigation_notification_channel", "primary_navigation_channel_v1", "primary_navigation_channel_v2", "TurnByTurnNavigation")) {
            assertTrue(channel, NavigationCues.isNavigation(maps.copy(channelId = channel)))
        }
    }

    @Test
    fun aPostOnANavigationChannelThatIsNotOngoingIsNotDirections() {
        assertFalse(NavigationCues.isNavigation(maps.copy(isOngoing = false)))
        assertFalse(NavigationCues.isNavigation(maps.copy(channelId = "downloads")))
        assertFalse(NavigationCues.isNavigation(maps.copy(channelId = null)))
    }

    // endregion

    // region Opening before a turn

    private fun cue(instruction: String, meters: Double) =
        NavigationCue(instruction = instruction, distance = "${meters.toInt()} m", meters = meters, eta = null)

    /** Feeds [ticks] through one memory, the way posts under one key arrive, and says which opened. */
    private fun drive(vararg ticks: NavigationCue): List<Boolean> {
        var memory: TurnMemory? = null
        return ticks.map { tick ->
            val step = NavigationCues.approach(memory, tick)
            memory = step.memory
            step.open
        }
    }

    @Test
    fun itOpensOnceWhenTheTurnComesWithinTheThreshold() {
        assertEquals(
            listOf(false, false, true, false, false),
            drive(cue("Turn left", 800.0), cue("Turn left", 400.0), cue("Turn left", 200.0), cue("Turn left", 150.0), cue("Turn left", 20.0)),
        )
    }

    @Test
    fun theFirstPostAlreadyCloseToTheTurnOpens() {
        assertEquals(listOf(true, false), drive(cue("Head north", 60.0), cue("Head north", 40.0)))
    }

    @Test
    fun aNewInstructionIsANewTurn() {
        assertEquals(
            listOf(true, false, true, false),
            drive(cue("Turn left", 180.0), cue("Turn left", 50.0), cue("Turn right", 120.0), cue("Turn right", 60.0)),
        )
    }

    @Test
    fun theSameInstructionFromWellBeforeTheTurnOpensAgain() {
        assertEquals(
            listOf(true, false, false, true),
            drive(cue("Turn right", 190.0), cue("Turn right", 250.0), cue("Turn right", 400.0), cue("Turn right", 190.0)),
        )
    }

    @Test
    fun nothingOpensWithoutADistance() {
        assertEquals(listOf(false, false), drive(NavigationCue("Rerouting", null, null, null), NavigationCue("Rerouting", null, null, null)))
    }

    // endregion
}
