package dev.luinbytes.dynamicisland.sources.media

import android.app.Application
import android.graphics.Bitmap
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.test.core.app.ApplicationProvider
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandHaptic
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandPriority
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.MediaSessionFacts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When a new track gets the song peek, and what the peek is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SongPeekTest {
    private val token = MediaSession(ApplicationProvider.getApplicationContext<Application>(), "test").sessionToken
    private val engine = IslandStateEngine
    private val cover: Bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)

    @Before
    fun setUp() {
        engine.threadGuard = {}
        engine.reset()
    }

    @After
    fun tearDown() = engine.reset()

    private fun report(
        title: String? = "Midnight City",
        artist: String? = "M83",
        mediaId: String? = "track-1",
        state: Int = PlaybackState.STATE_PLAYING,
        position: Long = 1_000L,
        artwork: Bitmap? = null,
        displayTitle: String? = null,
    ) = MediaSessionFacts(
        token = token,
        packageName = "com.example.player",
        title = title, displayTitle = displayTitle, artist = artist, album = null, displaySubtitle = null, displayDescription = null,
        mediaId = mediaId, durationMs = 240_000L, artworkUri = null, artwork = artwork, hasSessionActivity = true,
        playbackState = state, playbackPositionMs = position, playbackSpeed = 1f, playbackPositionUpdatedAtRealtimeMs = 1L,
        playbackType = null, playbackActions = emptySet(), customActions = emptyList(), revision = position,
    )

    /** Which of [reports], heard in order by one appearance of a session, are news. */
    private fun news(vararg reports: MediaSessionFacts): List<Boolean> {
        val changes = TrackChanges()
        return reports.map(changes::isNewTrack)
    }

    @Test
    fun theFirstTrackOfAnAppearanceIsNotNewsTheArrivalShowsIt() {
        assertEquals(listOf(false), news(report()))
        assertEquals(listOf(false), news(report(state = PlaybackState.STATE_PAUSED)))
    }

    @Test
    fun aNewTrackWhilePlayingIsNews() {
        assertEquals(listOf(false, true), news(report(), report(title = "Wait", mediaId = "track-2")))
        // Skipping counts as playing: the next track often arrives while the player is still busy.
        assertEquals(
            listOf(false, true),
            news(report(), report(title = "Wait", mediaId = "track-2", state = PlaybackState.STATE_SKIPPING_TO_NEXT)),
        )
    }

    @Test
    fun anyOfTitleArtistOrMediaIdTellsTheTracksApart() {
        assertEquals(listOf(false, true), news(report(), report(artist = "Someone Else")))
        // Two recordings with one name: only the player's own name for them differs.
        assertEquals(listOf(false, true), news(report(), report(mediaId = "track-2")))
        assertEquals(listOf(false, true), news(report(mediaId = null), report(mediaId = null, title = "Wait")))
    }

    @Test
    fun theSameTrackReportedAgainIsNotNews() {
        assertEquals(listOf(false, false, false), news(report(), report(position = 1_000L), report(position = 2_000L)))
    }

    @Test
    fun pauseAndPlayAreNotNews() {
        assertEquals(
            listOf(false, false, false),
            news(report(), report(state = PlaybackState.STATE_PAUSED), report()),
        )
    }

    @Test
    fun aSeekIsNotNews() {
        assertEquals(listOf(false, false), news(report(position = 1_000L), report(position = 180_000L)))
    }

    @Test
    fun aCoverThatArrivesLateIsNotNews() {
        assertEquals(listOf(false, false), news(report(artwork = null), report(artwork = cover)))
    }

    @Test
    fun theTitleThePlayerAsksToShowCountsAsTheTitle() {
        assertEquals(
            listOf(false, false, true),
            news(report(), report(displayTitle = " Midnight City "), report(displayTitle = "Wait")),
        )
    }

    @Test
    fun aTrackPickedWhilePausedIsNewsOnceItPlays() {
        assertEquals(
            listOf(false, false, true),
            news(report(), report(title = "Wait", mediaId = "track-2", state = PlaybackState.STATE_PAUSED), report(title = "Wait", mediaId = "track-2")),
        )
    }

    @Test
    fun aTrackThePlayerHasNotNamedYetIsNeverNews() {
        // Arriving without a title and naming it a moment later is still the arrival.
        assertEquals(listOf(false, false), news(report(title = null, mediaId = null), report()))
        // Between two tracks the player may say nothing for a moment. What counts is what comes after.
        assertEquals(listOf(false, false, false), news(report(), report(title = null, artist = null, mediaId = null), report()))
        assertEquals(
            listOf(false, false, true),
            news(report(), report(title = null, artist = null, mediaId = null), report(title = "Wait", mediaId = "track-2")),
        )
    }

    private val mediaId = "media:1"

    private fun music(title: String = "Midnight City", artwork: Bitmap? = null) = IslandContent(
        template = IslandTemplate.MEDIA,
        icon = artwork?.let { IslandIcon.Image(it) } ?: IslandIcon.App("com.example.player"),
        accent = IslandPalette.MEDIA,
        title = title,
        subtitle = "M83",
        appLabel = "Player",
        artwork = artwork,
        actions = listOf(IslandAction("toggle", "Pause", IslandGlyph.PAUSE)),
        canOpen = true,
    )

    private fun play(content: IslandContent = music(), id: String = mediaId, kind: IslandSourceKind = IslandSourceKind.MEDIA, revision: Long = 1L) {
        engine.upsert(
            IslandSource(
                id = id,
                kind = kind,
                lifecycle = IslandLifecycle.ACTIVE,
                revision = revision,
                publisherId = "com.example.player",
                startedAtMillis = revision,
                updatedAtMillis = revision,
                content = content,
                priority = IslandPriority.forKind(kind),
            ),
        )
    }

    @Test
    fun thePeekIsAPopUpOfThePlayingSourceWithNothingToPressAndNoBuzz() {
        play()
        IslandLog.clear()

        assertNull(SongPeek.show(mediaId, music(title = "Wait"), enabled = true))

        val snapshot = engine.snapshot
        assertEquals(IslandPresentation.ALERT, snapshot.presentation)
        val peek = snapshot.alert!!
        assertEquals(mediaId, peek.sourceId)
        assertEquals("Wait", peek.content.title)
        assertEquals("M83", peek.content.subtitle)
        assertTrue(peek.content.actions.isEmpty())
        assertEquals(IslandHaptic.NONE, peek.haptic)
        assertFalse(peek.urgent)
        // Pulled down, it opens the music card it stands for.
        assertEquals(mediaId, snapshot.pulledOpen(locked = false)?.expandedSourceId)
        // What the debug log says about it names the source and never the track.
        val log = IslandLog.lines().joinToString("\n")
        assertFalse(log, log.contains("Wait") || log.contains("M83"))
    }

    @Test
    fun switchedOffThereIsNoPeek() {
        play()
        assertNotNull(SongPeek.show(mediaId, music(title = "Wait"), enabled = false))
        assertNull(engine.snapshot.alert)
    }

    @Test
    fun anOpenCardGetsNoPeek() {
        play()
        engine.setExpanded(mediaId, true)

        assertNotNull(SongPeek.show(mediaId, music(title = "Wait"), enabled = true))
        assertEquals(IslandPresentation.EXPANDED, engine.snapshot.presentation)
        assertTrue(engine.alerts.isEmpty())
    }

    @Test
    fun noPeekWhileSomethingElseHasThePill() {
        play()
        play(id = "call:1", kind = IslandSourceKind.CALL, revision = 2L)
        assertEquals("call:1", engine.snapshot.selectedId)

        assertNotNull(SongPeek.show(mediaId, music(title = "Wait"), enabled = true))
        assertTrue(engine.alerts.isEmpty())
    }

    @Test
    fun noPeekOverOrAheadOfAnotherPopUp() {
        play()
        val message = IslandAlert("notif-alert:1", music(title = "A message").copy(template = IslandTemplate.MESSAGE))
        engine.postAlert(message)

        assertNotNull(SongPeek.show(mediaId, music(title = "Wait"), enabled = true))
        assertEquals(listOf(message), engine.alerts)
    }

    @Test
    fun noPeekUnderAFingerOrWhileTheFullscreenRuleHoldsPopUpsBack() {
        play()
        engine.setHeld(true)
        assertNotNull(SongPeek.show(mediaId, music(title = "Wait"), enabled = true))
        engine.setHeld(false)

        engine.setFloor(IslandPriority.MEDIA_PLAYING)
        assertEquals(mediaId, engine.snapshot.selectedId)
        assertNotNull(SongPeek.show(mediaId, music(title = "Wait"), enabled = true))
        assertTrue(engine.alerts.isEmpty())
    }

    @Test
    fun aQuickRunOfSkipsShowsTheLatestTrackInOnePeek() {
        play()
        assertNull(SongPeek.show(mediaId, music(title = "Wait"), enabled = true))
        assertNull(SongPeek.show(mediaId, music(title = "Outro"), enabled = true))

        assertEquals(1, engine.alerts.size)
        assertEquals("Outro", engine.snapshot.alert?.content?.title)
    }

    @Test
    fun aCoverThatArrivesDuringThePeekIsShownInIt() {
        play()
        SongPeek.show(mediaId, music(title = "Wait"), enabled = true)

        SongPeek.refresh(mediaId, music(title = "Wait", artwork = cover))

        assertEquals(1, engine.alerts.size)
        assertSame(cover, engine.snapshot.alert?.content?.artwork)
    }

    @Test
    fun aCoverThatArrivesWithNoPeekUpShowsNothing() {
        play()
        SongPeek.refresh(mediaId, music(artwork = cover))
        assertTrue(engine.alerts.isEmpty())
    }
}
