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
        val steps = listOf<Pair<String, () -> Any?>>(
            "active" to { manager.getActiveSessions(ComponentName(context, "L")).size },
            "token" to { controller.sessionToken },
            "meta" to { controller.metadata },
            "state" to { controller.playbackState },
            "info" to { controller.playbackInfo },
            "pkg" to { controller.packageName },
            "activity" to { controller.sessionActivity },
            "extras" to { controller.extras },
            "controls" to { controller.transportControls },
            "rewind" to { controller.transportControls.rewind() },
        )
        val out = StringBuilder()
        for ((name, step) in steps) out.append(name).append(" -> ").append(runCatching(step).fold({ "ok $it" }, { "THROWS $it" })).append('\n')
        throw AssertionError(out.toString())
    }
}
