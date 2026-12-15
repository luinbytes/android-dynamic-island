package dev.luinbytes.dynamicisland.sources.media

import android.app.Application
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLevel
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.forDisplay
import dev.luinbytes.dynamicisland.sources.MediaSessionFacts
import dev.luinbytes.dynamicisland.sources.MediaSource
import dev.luinbytes.dynamicisland.sources.castVolume
import dev.luinbytes.dynamicisland.sources.mediaOutputParts
import dev.luinbytes.dynamicisland.sources.media.MediaOutputSwitcher.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the music card says about where the sound goes, and when it offers a volume. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MediaOutputPartsTest {
    private val wave = IslandAccessory.Waveform(animating = true)
    private val base = IslandContent(
        template = IslandTemplate.MEDIA,
        icon = IslandIcon.Glyph(IslandGlyph.MUSIC),
        accent = IslandPalette.MEDIA,
        title = "Song",
        subtitle = "Artist",
        appLabel = "Music",
        accessory = wave,
    )
    private val buds = OutputRoute(OutputKind.HEADPHONES, "Pixel Buds Pro")

    private fun facts(type: Int?, control: Int?, max: Int?, volume: Int?) = MediaSessionFacts(
        token = MediaSession(ApplicationProvider.getApplicationContext<Application>(), "test").sessionToken,
        packageName = "com.example.player",
        title = null, displayTitle = null, artist = null, album = null, displaySubtitle = null, displayDescription = null,
        durationMs = null, artworkUri = null, artwork = null, hasSessionActivity = false, playbackState = null,
        playbackPositionMs = null, playbackSpeed = null, playbackPositionUpdatedAtRealtimeMs = null,
        playbackType = type, playbackActions = emptySet(), customActions = emptyList(),
        volumeControl = control, volumeMax = max, volume = volume, revision = 1L,
    )

    @Test
    fun thePhonesOwnSpeakerGetsTheButtonAndNoWords() {
        val card = mediaOutputParts(base, OutputRoute.Phone, Route.DIALOG, volume = null)
        assertNull(card.details)
        assertEquals(wave, card.accessory)
        assertEquals(MediaSource.ACTION_OUTPUT, card.output?.id)
        assertEquals("Sound output", card.output?.label)
        assertEquals(IslandGlyph.PHONE_SPEAKER, card.output?.glyph)
        assertNull(card.level)
    }

    @Test
    fun headphonesAreNamedInTheCameraRowAndOnTheButton() {
        val card = mediaOutputParts(base, buds, Route.DIALOG, volume = null)
        assertEquals("Pixel Buds Pro", card.details?.headerText)
        assertEquals("Sound output, Pixel Buds Pro", card.output?.label)
        assertEquals(IslandGlyph.HEADPHONES, card.output?.glyph)
        assertEquals("the bars stay: the phone itself plays", wave, card.accessory)
    }

    @Test
    fun anOutputWithNoNameShowsItsDrawingOnly() {
        val card = mediaOutputParts(base, OutputRoute(OutputKind.SPEAKER, null), Route.DIALOG, volume = null)
        assertNull(card.details)
        assertEquals("Sound output", card.output?.label)
        assertEquals(IslandGlyph.SPEAKER, card.output?.glyph)
    }

    @Test
    fun castingSwapsTheBarsForTheCastDrawingAndOffersTheVolume() {
        val card = mediaOutputParts(base, OutputRoute.Casting, Route.DIALOG, volume = IslandLevel(12, 20))
        assertEquals(IslandAccessory.Glyph(IslandGlyph.CAST), card.accessory)
        assertEquals("Casting", card.details?.headerText)
        assertEquals(IslandGlyph.CAST, card.output?.glyph)
        assertEquals(IslandLevel(12, 20), card.level)
    }

    @Test
    fun aVolumeIsNeverShownForSoundThatPlaysOnThePhone() {
        assertNull(mediaOutputParts(base, buds, Route.DIALOG, volume = IslandLevel(3, 15)).level)
    }

    @Test
    fun withTheButtonOffOrNoWayInThereIsNoButtonButTheNameStays() {
        val card = mediaOutputParts(base, buds, Route.NONE, volume = null)
        assertNull(card.output)
        assertEquals("Pixel Buds Pro", card.details?.headerText)
    }

    @Test
    fun onlyTheSheetThatOpensOverTheLockScreenIsOfferedOnALockedPhone() {
        val sheet = mediaOutputParts(base, buds, Route.DIALOG, volume = null)
        assertFalse(sheet.output!!.needsUnlock)
        assertEquals(sheet.output, sheet.forDisplay(locked = true).output)
        for (route in listOf(Route.PANEL, Route.VOLUME_PANEL)) {
            val panel = mediaOutputParts(base, buds, route, volume = null)
            assertTrue(panel.output!!.needsUnlock)
            assertNull("$route opens behind the lock screen", panel.forDisplay(locked = true).output)
            assertEquals(panel.output, panel.forDisplay(locked = false).output)
        }
    }

    @Test
    fun theVolumeOfATelevisionCannotBeSetFromALockedPhone() {
        val card = mediaOutputParts(base, OutputRoute.Casting, Route.DIALOG, volume = IslandLevel(12, 20))
        assertNull(card.forDisplay(locked = true).level)
    }

    @Test
    fun aVolumeIsOfferedOnlyWhereAnotherDeviceTakesASetValue() {
        val remote = MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE
        val local = MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
        val absolute = VolumeProvider.VOLUME_CONTROL_ABSOLUTE
        assertEquals(IslandLevel(7, 25), castVolume(facts(remote, absolute, 25, 7)))
        assertEquals("a value past the top is held to it", IslandLevel(25, 25), castVolume(facts(remote, absolute, 25, 40)))
        assertNull("the phone's own volume", castVolume(facts(local, absolute, 25, 7)))
        assertNull("louder and quieter only", castVolume(facts(remote, VolumeProvider.VOLUME_CONTROL_RELATIVE, 25, 7)))
        assertNull("a fixed volume", castVolume(facts(remote, VolumeProvider.VOLUME_CONTROL_FIXED, 25, 7)))
        assertNull("no range", castVolume(facts(remote, absolute, 0, 0)))
        assertNull("nothing known", castVolume(facts(remote, null, null, null)))
        assertNull(castVolume(facts(null, absolute, 25, 7)))
    }
}
