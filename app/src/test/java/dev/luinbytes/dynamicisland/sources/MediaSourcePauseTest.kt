package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.PlaybackInfoBuilder

/** When a paused player has a place in the Island, from the session it publishes to the engine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MediaSourcePauseTest {
    class Listener : NotificationListenerService()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(MediaSessionManager::class.java)
    private val engine = IslandStateEngine
    private lateinit var controller: MediaController

    @Before
    fun setUp() {
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
        controller = MediaController(app, MediaSession(app, "player").sessionToken)
        shadowOf(controller).setPackageName("com.example.player")
        shadowOf(controller).setPlaybackInfo(
            PlaybackInfoBuilder.newBuilder().setVolumeType(MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL).build(),
        )
        // As a player just opened: its session is there before it says anything about playback.
        shadowOf(manager).addController(controller)
        MediaSource.start(app)
        MediaSource.onListenerConnected(Robolectric.setupService(Listener::class.java))
        pass(0)
    }

    @After
    fun tearDown() {
        MediaSource.onListenerDisconnected()
        pass(0)
        engine.reset()
        IslandSettingsStore.setForTest(IslandSettings())
    }

    private fun pass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun report(state: Int) {
        val playback = PlaybackState.Builder().setState(state, 1_000L, 1f, SystemClock.elapsedRealtime()).build()
        shadowOf(controller).setPlaybackState(playback)
        shadowOf(controller).executeOnPlaybackStateChanged(playback)
        pass(1)
    }

    private fun mediaShown(): Int = engine.snapshot.sourcesById.values.count { it.kind == IslandSourceKind.MEDIA }

    @Test
    fun aPlayerThatOnlyEverReportsPausedIsNotShown() {
        report(PlaybackState.STATE_PAUSED)
        assertEquals(0, mediaShown())
    }

    @Test
    fun aSongThatPlayedKeepsItsPlaceForTwoMinutesOfPause() {
        report(PlaybackState.STATE_PLAYING)
        assertEquals(1, mediaShown())
        report(PlaybackState.STATE_PAUSED)
        pass(110)
        assertEquals(1, mediaShown())
        pass(15)
        assertEquals(0, mediaShown())
    }

    @Test
    fun aPlayerFoundPausedIsShownOnceItPlays() {
        report(PlaybackState.STATE_PAUSED)
        report(PlaybackState.STATE_PLAYING)
        assertEquals(1, mediaShown())
        report(PlaybackState.STATE_PAUSED)
        assertEquals(1, mediaShown())
    }

    @Test
    fun aPlayerThatStoppedAndComesBackPausedIsNotShownAgain() {
        report(PlaybackState.STATE_PLAYING)
        report(PlaybackState.STATE_STOPPED)
        report(PlaybackState.STATE_PAUSED)
        assertEquals(0, mediaShown())
    }
}
