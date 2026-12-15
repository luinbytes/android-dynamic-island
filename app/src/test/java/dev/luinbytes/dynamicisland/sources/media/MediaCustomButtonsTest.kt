package dev.luinbytes.dynamicisland.sources.media

import android.app.Application
import android.graphics.drawable.Icon
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.sources.MediaCustomAction
import dev.luinbytes.dynamicisland.sources.mediaWaveform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The ids and pictures of a player's own buttons, and what the music card publishes with them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MediaCustomButtonsTest {
    private val like = MediaCustomAction("com.example.player.SECRET_LIKE", "Like", 101)
    private val shuffle = MediaCustomAction("com.example.player.SECRET_SHUFFLE", "Shuffle", 102)

    private fun actions(buttons: MediaCustomButtons) = MediaButtons.actions(
        MediaButtons.layout(
            hasPrevious = true,
            hasNext = true,
            hasRewind = false,
            hasFastForward = false,
            custom = listOf(like, shuffle),
            reservePrevious = false,
            reserveNext = false,
            toggle = true,
        ),
        playing = true,
        own = buttons::button,
    )

    @Test
    fun platformIconsHaveNoEqualsWhichIsWhyTheyAreKept() {
        // If this ever starts to hold, the cache is no longer needed; until then it is.
        assertNotEquals(
            IslandIcon.Platform(Icon.createWithResource("com.example.player", 101), "com.example.player"),
            IslandIcon.Platform(Icon.createWithResource("com.example.player", 101), "com.example.player"),
        )
    }

    @Test
    fun unchangedFactsGiveEqualButtonsSoTheCardIsNotPublishedOnEveryPositionReport() {
        val buttons = MediaCustomButtons("com.example.player")
        val first = actions(buttons)
        val second = actions(buttons)
        assertEquals(5, first.size)
        assertEquals(first, second)
        assertSame(first.first { it.label == "Like" }.icon, second.first { it.label == "Like" }.icon)
    }

    @Test
    fun aButtonIdNeverHoldsThePlayersOwnActionString() {
        val buttons = MediaCustomButtons("com.example.player")
        val published = actions(buttons)
        val custom = published.filter { MediaButtons.isCustom(it.id) }
        assertEquals(2, custom.size)
        // Ids are written to the debug log; the player's strings are not Island's to write down.
        custom.forEach { assertFalse(it.id, it.id.contains("SECRET") || it.id.contains("example")) }
        assertEquals(custom.size, custom.map { it.id }.toSet().size)
    }

    @Test
    fun anIdLeadsBackToTheActionItWasMadeFor() {
        val buttons = MediaCustomButtons("com.example.player")
        val published = actions(buttons)
        assertEquals(like.action, buttons.actionFor(published.first { it.label == "Like" }.id))
        assertEquals(shuffle.action, buttons.actionFor(published.first { it.label == "Shuffle" }.id))
        assertNull(buttons.actionFor("custom:999"))
        assertNull(buttons.actionFor("toggle"))
        assertNull("another session's ids mean nothing here", MediaCustomButtons("com.example.other").actionFor(published.last().id))
    }

    @Test
    fun aChangedPictureForTheSameActionKeepsItsIdAndGetsANewIcon() {
        val buttons = MediaCustomButtons("com.example.player")
        val (idOff, iconOff) = buttons.button(like)!!
        val (idOn, iconOn) = buttons.button(like.copy(iconResource = 555))!!
        assertEquals("liking a song must not look like a different button", idOff, idOn)
        assertNotEquals(iconOff, iconOn)
    }

    @Test
    fun aButtonWithNoPictureIsNotPublished() {
        assertNull(MediaCustomButtons("com.example.player").button(like.copy(iconResource = 0)))
    }

    @Test
    fun aPlayerThatRenamesItsActionsForEverDoesNotGrowTheBookWithoutEnd() {
        val buttons = MediaCustomButtons("com.example.player")
        val firstId = buttons.button(like)!!.first
        val seen = HashSet<String>()
        repeat(200) { i ->
            val (id, _) = buttons.button(MediaCustomAction("renamed.$i", "n", 1000 + i))!!
            assertTrue("ids are never handed out twice", seen.add(id))
            assertEquals("renamed.$i", buttons.actionFor(id))
        }
        assertNull("an id from before the book was emptied matches nothing", buttons.actionFor(firstId))
        assertNotNull(buttons.button(like))
    }

    @Test
    fun theWaveformSaysOnlyWhatTheSessionReports() {
        assertEquals(IslandAccessory.Waveform(animating = true, tempo = 1f, seed = "Song".hashCode()), mediaWaveform(MediaPhase.PLAYING, 1f, "Song"))
        assertEquals(IslandAccessory.Waveform(animating = false, busy = true, seed = "Song".hashCode()), mediaWaveform(MediaPhase.BUSY, 1f, "Song"))
        assertEquals(IslandAccessory.Waveform(animating = false, seed = "Song".hashCode()), mediaWaveform(MediaPhase.PAUSED, 0f, "Song"))
        assertEquals(0, mediaWaveform(MediaPhase.PLAYING, 1f, null).seed)
    }

    @Test
    fun aSpeedThatIsAHairOffPublishesTheSameWaveform() {
        val exact = mediaWaveform(MediaPhase.PLAYING, 1f, "Song")
        assertEquals(exact, mediaWaveform(MediaPhase.PLAYING, 1.0001f, "Song"))
        assertEquals(exact, mediaWaveform(MediaPhase.PLAYING, 0.9999f, "Song"))
        // Players that report no speed, zero or nonsense while playing are taken to play normally.
        assertEquals(exact, mediaWaveform(MediaPhase.PLAYING, null, "Song"))
        assertEquals(exact, mediaWaveform(MediaPhase.PLAYING, 0f, "Song"))
        assertEquals(exact, mediaWaveform(MediaPhase.PLAYING, Float.NaN, "Song"))
    }

    @Test
    fun theTempoFollowsThePlaybackSpeedInQuarterStepsWithinBounds() {
        assertEquals(1.5f, mediaWaveform(MediaPhase.PLAYING, 1.5f, "Song").tempo)
        assertEquals(1.25f, mediaWaveform(MediaPhase.PLAYING, 1.2f, "Song").tempo)
        assertEquals(2f, mediaWaveform(MediaPhase.PLAYING, 3f, "Song").tempo)
        assertEquals(0.5f, mediaWaveform(MediaPhase.PLAYING, 0.1f, "Song").tempo)
        assertEquals("a player rewinding at speed is as lively as one going forwards", 2f, mediaWaveform(MediaPhase.PLAYING, -2f, "Song").tempo)
        assertEquals("a paused or waiting player has no tempo to show", 1f, mediaWaveform(MediaPhase.BUSY, 2f, "Song").tempo)
    }

    @Test
    fun eachTrackHasItsOwnPatternAndTheSameTrackAlwaysTheSame() {
        assertNotEquals(mediaWaveform(MediaPhase.PLAYING, 1f, "One").seed, mediaWaveform(MediaPhase.PLAYING, 1f, "Two").seed)
        assertEquals(mediaWaveform(MediaPhase.PLAYING, 1f, "One"), mediaWaveform(MediaPhase.PLAYING, 1f, "One"))
    }
}
