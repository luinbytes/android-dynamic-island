package dev.luinbytes.dynamicisland.sources.media

import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.sources.MediaCustomAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which buttons the music card shows, and where: only what the player offers, in the phone's own order. */
class MediaButtonsTest {
    private fun own(name: String, icon: Int = 7) = MediaCustomAction(action = "player.$name", name = name, iconResource = icon)

    private val c0 = own("c0")
    private val c1 = own("c1")
    private val c2 = own("c2")
    private val c3 = own("c3")

    private fun layout(
        previous: Boolean = false,
        next: Boolean = false,
        rewind: Boolean = false,
        forward: Boolean = false,
        custom: List<MediaCustomAction> = emptyList(),
        reservePrevious: Boolean = false,
        reserveNext: Boolean = false,
        toggle: Boolean = true,
        extras: Boolean = true,
    ) = MediaButtons.layout(previous, next, rewind, forward, custom, reservePrevious, reserveNext, toggle, extras)

    private fun c(action: MediaCustomAction) = MediaButton.Custom(action)

    @Test
    fun aPlayerWithNothingOfItsOwnKeepsTheThreeButtonsItAlwaysHad() {
        assertEquals(
            listOf(MediaButton.Previous, MediaButton.Toggle, MediaButton.Next),
            layout(previous = true, next = true),
        )
    }

    @Test
    fun twoOwnButtonsGoToTheFarRightAndThenTheFarLeft() {
        assertEquals(
            listOf(c(c1), MediaButton.Previous, MediaButton.Toggle, MediaButton.Next, c(c0)),
            layout(previous = true, next = true, custom = listOf(c0, c1)),
        )
    }

    @Test
    fun oneOwnButtonGoesToTheFarRight() {
        assertEquals(
            listOf(MediaButton.Previous, MediaButton.Toggle, MediaButton.Next, c(c0)),
            layout(previous = true, next = true, custom = listOf(c0)),
        )
    }

    @Test
    fun withoutPreviousTheFirstOwnButtonTakesItsPlace() {
        assertEquals(
            listOf(c(c0), MediaButton.Toggle, MediaButton.Next, c(c1)),
            layout(next = true, custom = listOf(c0, c1)),
        )
    }

    @Test
    fun aPodcastPlayerGetsItsSkipButtonsWherePreviousAndNextWouldBe() {
        assertEquals(
            listOf(c(c0), MediaButton.Toggle, c(c1)),
            layout(custom = listOf(c0, c1)),
        )
    }

    @Test
    fun aReservedPreviousPlaceStaysEmptyAndPushesTheOwnButtonToTheFarRight() {
        assertEquals(
            listOf(MediaButton.Toggle, MediaButton.Next, c(c0)),
            layout(next = true, custom = listOf(c0), reservePrevious = true),
        )
    }

    @Test
    fun aReservedNextPlaceStaysEmpty() {
        assertEquals(
            listOf(MediaButton.Previous, MediaButton.Toggle, c(c0)),
            layout(previous = true, custom = listOf(c0), reserveNext = true),
        )
    }

    @Test
    fun fourOwnButtonsAndNeitherPreviousNorNextFillAllFivePlaces() {
        val row = layout(custom = listOf(c0, c1, c2, c3))
        assertEquals(listOf(c(c3), c(c0), MediaButton.Toggle, c(c1), c(c2)), row)
        assertEquals(MediaButtons.MAX, row.size)
    }

    @Test
    fun thereAreNeverMoreThanFiveButtons() {
        val many = (0 until 9).map { own("m$it") }
        for (previous in listOf(false, true)) for (next in listOf(false, true)) {
            val row = layout(previous = previous, next = next, rewind = true, forward = true, custom = many)
            assertEquals(MediaButtons.MAX, row.size)
            assertEquals("play stays in the middle", MediaButton.Toggle, row[2])
        }
    }

    @Test
    fun anOwnButtonWithNoPictureIsSkipped() {
        assertEquals(
            listOf(MediaButton.Previous, MediaButton.Toggle, MediaButton.Next, c(c1)),
            layout(previous = true, next = true, custom = listOf(own("blank", icon = 0), c1)),
        )
    }

    @Test
    fun theSameOwnActionPublishedTwiceIsShownOnce() {
        assertEquals(
            listOf(MediaButton.Previous, MediaButton.Toggle, MediaButton.Next, c(c0)),
            layout(previous = true, next = true, custom = listOf(c0, c0.copy(name = "again"))),
        )
    }

    @Test
    fun withoutPlayOrPauseTheOrderIsStillStable() {
        assertEquals(
            listOf(c(c1), MediaButton.Previous, MediaButton.Next, c(c0)),
            layout(previous = true, next = true, custom = listOf(c0, c1), toggle = false),
        )
        assertEquals(emptyList<MediaButton>(), layout(toggle = false))
    }

    @Test
    fun rewindAndFastForwardFillTheSidesOnlyWhenThePlayerHasNothingElseForThem() {
        assertEquals(
            listOf(MediaButton.Rewind, MediaButton.Toggle, MediaButton.FastForward),
            layout(rewind = true, forward = true),
        )
        assertEquals(listOf(MediaButton.Toggle, MediaButton.FastForward), layout(forward = true))
    }

    @Test
    fun previousWinsOverRewind() {
        assertEquals(
            listOf(MediaButton.Previous, MediaButton.Toggle, MediaButton.Next),
            layout(previous = true, next = true, rewind = true, forward = true),
        )
        assertEquals(
            listOf(MediaButton.Previous, MediaButton.Toggle, MediaButton.FastForward),
            layout(previous = true, rewind = true, forward = true),
        )
    }

    @Test
    fun aPlayerWithItsOwnSkipButtonsGetsNoRewindAsWell() {
        val row = layout(rewind = true, forward = true, custom = listOf(c0, c1))
        assertEquals(listOf(c(c0), MediaButton.Toggle, c(c1)), row)
        // Even one own button means the player has said what it wants shown.
        assertEquals(listOf(c(c0), MediaButton.Toggle), layout(rewind = true, forward = true, custom = listOf(c0)))
    }

    @Test
    fun anOwnButtonWithNoPictureDoesNotCountAsHavingOwnButtons() {
        assertEquals(
            listOf(MediaButton.Rewind, MediaButton.Toggle, MediaButton.FastForward),
            layout(rewind = true, forward = true, custom = listOf(own("blank", icon = 0))),
        )
    }

    @Test
    fun aReservedPlaceIsNotGivenToRewindEither() {
        assertEquals(
            listOf(MediaButton.Toggle, MediaButton.FastForward),
            layout(rewind = true, forward = true, reservePrevious = true),
        )
    }

    @Test
    fun withExtraButtonsOffOnlyTheStandardThreeAreLeft() {
        assertEquals(
            listOf(MediaButton.Previous, MediaButton.Toggle, MediaButton.Next),
            layout(previous = true, next = true, rewind = true, forward = true, custom = listOf(c0, c1), extras = false),
        )
        assertEquals(listOf(MediaButton.Toggle), layout(rewind = true, forward = true, custom = listOf(c0), extras = false))
    }

    @Test
    fun buttonsBecomeActionsWithPlayOrPauseAsTheMainOne() {
        val row = listOf(MediaButton.Rewind, MediaButton.Previous, MediaButton.Toggle, MediaButton.Next, MediaButton.FastForward)
        val playing = MediaButtons.actions(row, playing = true) { null }
        assertEquals(listOf("rewind", "previous", "toggle", "next", "forward"), playing.map { it.id })
        assertEquals(
            listOf(IslandGlyph.REWIND, IslandGlyph.PREVIOUS, IslandGlyph.PAUSE, IslandGlyph.NEXT, IslandGlyph.FAST_FORWARD),
            playing.map { it.glyph },
        )
        assertEquals(listOf(2), playing.indices.filter { playing[it].role == IslandActionRole.PRIMARY })
        val paused = MediaButtons.actions(row, playing = false) { null }
        assertEquals("Play", paused[2].label)
        assertEquals(IslandGlyph.PLAY, paused[2].glyph)
    }

    @Test
    fun anOwnButtonCarriesThePlayersPictureItsNameAndNoRole() {
        val picture = IslandIcon.Glyph(IslandGlyph.CHECK)
        val actions = MediaButtons.actions(listOf(MediaButton.Toggle, c(c0), c(own("  "))), playing = true) { "custom:${it.name}" to picture }
        assertEquals(listOf("toggle", "custom:c0", "custom:  "), actions.map { it.id })
        assertEquals("c0", actions[1].label)
        assertEquals("a button with no name still has something to say to a screen reader", "More", actions[2].label)
        assertNull("the player's picture is drawn, not a built in one", actions[1].glyph)
        assertEquals(picture, actions[1].icon)
        assertEquals(IslandActionRole.NORMAL, actions[1].role)
        assertTrue(MediaButtons.isCustom(actions[1].id))
        assertFalse(MediaButtons.isCustom("toggle"))
    }

    @Test
    fun anOwnButtonWhosePictureCannotBeMadeIsLeftOut() {
        val actions = MediaButtons.actions(listOf(MediaButton.Previous, MediaButton.Toggle, c(c0)), playing = true) { null }
        assertEquals(listOf("previous", "toggle"), actions.map { it.id })
    }
}
