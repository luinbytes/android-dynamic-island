package dev.luinbytes.dynamicisland.sources

import android.app.Application
import android.content.ComponentName
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TmpDbgTest {
    @Test
    fun dbg() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = context.getSystemService(MediaSessionManager::class.java)
        val session = MediaSession(context, "test")
        val controller = MediaController(context, session.sessionToken)
        shadowOf(manager).addController(controller)
        val out = StringBuilder()
        val state = android.media.session.PlaybackState.Builder().setState(3, 1000L, 1f).setActions(4L)
            .addCustomAction(android.media.session.PlaybackState.CustomAction.Builder("a", "n", 11).build()).build()
        shadowOf(controller).setPlaybackState(state)
        out.append(runCatching { controller.playbackState?.customActions?.map { it.action + it.name + it.icon } }).append('\n')
        out.append(runCatching { controller.registerCallback(object : MediaController.Callback() {}, android.os.Handler(android.os.Looper.getMainLooper())) }).append('\n')
        val adapter = MediaSourceAdapter(context, ComponentName(context, "L"), object : MediaSourceAdapter.Listener {
            override fun onSnapshot(sessions: List<MediaSessionFacts>, access: MediaAccessState) { out.append("snap ${sessions.size} $access\n") }
        })
        adapter.start()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        out.append(dev.luinbytes.dynamicisland.core.IslandLog.lines().joinToString("\n"))
        throw AssertionError(out.toString())
    }
}
