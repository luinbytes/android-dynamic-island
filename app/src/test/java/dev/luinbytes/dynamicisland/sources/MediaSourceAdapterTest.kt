package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.content.ComponentName
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.PlaybackInfoBuilder

/**
 * What the adapter reads from a session about its buttons, and that a press is refused when the
 * session no longer offers what the card showed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MediaSourceAdapterTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private var latest: List<MediaSessionFacts> = emptyList()
    private var snapshots = 0
    private lateinit var adapter: MediaSourceAdapter
    private lateinit var session: MediaSession
    private lateinit var controller: MediaController

    private fun state(actions: Long, vararg custom: Pair<String, Int>): PlaybackState {
        val builder = PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, 1_000L, 1f)
            .setActions(actions)
        custom.forEach { (action, icon) -> builder.addCustomAction(PlaybackState.CustomAction.Builder(action, "name of $action", icon).build()) }
        return builder.build()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Before
    fun setUp() {
        session = MediaSession(context, "test")
        controller = MediaController(context, session.sessionToken)
        shadowOf(controller).setPackageName("com.example.player")
        shadowOf(controller).setPlaybackInfo(
            PlaybackInfoBuilder.newBuilder().setVolumeType(MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL).build(),
        )
        shadowOf(controller).setPlaybackState(state(PlaybackState.ACTION_PLAY_PAUSE, "player.LIKE" to 11, "player.SHUFFLE" to 12))
        shadowOf(manager).addController(controller)
        adapter = MediaSourceAdapter(
            context,
            ComponentName(context, "Listener"),
            object : MediaSourceAdapter.Listener {
                override fun onSnapshot(sessions: List<MediaSessionFacts>, access: MediaAccessState) {
                    latest = sessions
                    snapshots++
                }
            },
        )
        adapter.start()
        idle()
    }

    private fun publish(state: PlaybackState) {
        shadowOf(controller).setPlaybackState(state)
        shadowOf(controller).executeOnPlaybackStateChanged(state)
        idle()
    }

    @Test
    fun theSessionsOwnButtonsAreReadAsItPublishesThem() {
        val facts = latest.single()
        assertEquals(
            listOf(MediaCustomAction("player.LIKE", "name of player.LIKE", 11), MediaCustomAction("player.SHUFFLE", "name of player.SHUFFLE", 12)),
            facts.customActions,
        )
        assertFalse(facts.reservePrevious)
        assertFalse(facts.reserveNext)
    }

    @Test
    fun rewindAndFastForwardAreReadFromWhatTheSessionAdvertises() {
        assertFalse(MediaTransportAction.REWIND in latest.single().playbackActions)
        publish(state(PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD))
        assertTrue(MediaTransportAction.REWIND in latest.single().playbackActions)
        assertTrue(MediaTransportAction.FAST_FORWARD in latest.single().playbackActions)
    }

    @Test
    fun aSessionCanAskForThePreviousAndNextPlacesToStayFree() {
        val extras = Bundle().apply {
            putBoolean("android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_PREVIOUS", true)
            putString("something.else", "ignored")
        }
        shadowOf(controller).setExtras(extras)
        // The session says its extras changed; nothing else did.
        shadowOf(controller).callbacks.forEach { it.onExtrasChanged(extras) }
        idle()
        assertTrue(latest.single().reservePrevious)
        assertFalse(latest.single().reserveNext)

        val both = Bundle(extras).apply { putBoolean("android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_NEXT", true) }
        shadowOf(controller).setExtras(both)
        shadowOf(controller).callbacks.forEach { it.onExtrasChanged(both) }
        idle()
        assertTrue(latest.single().reservePrevious)
        assertTrue(latest.single().reserveNext)

        shadowOf(controller).setExtras(null)
        shadowOf(controller).callbacks.forEach { it.onExtrasChanged(null) }
        idle()
        assertFalse(latest.single().reservePrevious)
        assertFalse(latest.single().reserveNext)
    }

    @Test
    fun aReservationOfTheWrongTypeCountsAsNone() {
        val extras = Bundle().apply { putString("android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_NEXT", "yes") }
        shadowOf(controller).setExtras(extras)
        shadowOf(controller).callbacks.forEach { it.onExtrasChanged(extras) }
        idle()
        assertFalse(latest.single().reserveNext)
    }

    @Test
    fun aPressOnAButtonTheSessionNoLongerPublishesIsRefusedAndTheCardIsBroughtUpToDate() {
        val token = latest.single().token
        // The player dropped its button, and the report of that has not arrived yet.
        shadowOf(controller).setPlaybackState(state(PlaybackState.ACTION_PLAY_PAUSE))
        val before = snapshots
        assertFalse(adapter.sendCustom(token, "player.LIKE"))
        assertTrue("the stale card is replaced", snapshots > before)
        assertEquals(emptyList<MediaCustomAction>(), latest.single().customActions)
    }

    @Test
    fun aPressOnAButtonTheSessionStillPublishesIsSent() {
        val before = snapshots
        assertTrue(adapter.sendCustom(latest.single().token, "player.LIKE"))
        assertEquals("nothing was out of date", before, snapshots)
    }

    @Test
    fun aPressOnAnActionThatWasNeverPublishedIsRefused() {
        assertFalse(adapter.sendCustom(latest.single().token, "player.SOMETHING_ELSE"))
        assertFalse(adapter.sendCustom(latest.single().token, ""))
    }

    @Test
    fun rewindIsRefusedWhenTheSessionNoLongerAdvertisesIt() {
        publish(state(PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD))
        val token = latest.single().token
        shadowOf(controller).setPlaybackState(state(PlaybackState.ACTION_PLAY_PAUSE))
        assertFalse(adapter.send(token, MediaTransportAction.REWIND))
        assertFalse(adapter.send(token, MediaTransportAction.FAST_FORWARD))
        assertFalse(MediaTransportAction.REWIND in latest.single().playbackActions)
    }

    @Test
    fun nothingIsSentToASessionThatIsGoneOrOnceWatchingStopped() {
        val token = latest.single().token
        shadowOf(manager).clearControllers()
        assertFalse(adapter.sendCustom(token, "player.LIKE"))
        assertEquals(emptyList<MediaSessionFacts>(), latest)

        shadowOf(manager).addController(controller)
        adapter.reconcile()
        idle()
        assertEquals(1, latest.size)
        adapter.stop()
        idle()
        assertFalse(adapter.sendCustom(token, "player.LIKE"))
        assertFalse(adapter.send(token, MediaTransportAction.REWIND))
    }
}
