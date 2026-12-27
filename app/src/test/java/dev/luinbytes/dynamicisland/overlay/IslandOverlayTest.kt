package dev.luinbytes.dynamicisland.overlay

import android.app.Application
import android.os.Looper
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.time.Duration

/** The window the Island adds over the phone, and when it takes it away again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class IslandOverlayTest {
    @Before
    fun setUp() {
        IslandStateEngine.threadGuard = {}
        IslandStateEngine.reset()
        IslandSettingsStore.setForTest(IslandSettings(enabled = true, showIdlePill = false))
        ShadowSettings.setCanDrawOverlays(true)
        // The overlay outlives a test, and an earlier one's looper may have thrown away a pass it
        // had posted, after which it would post no other.
        for ((name, value) in listOf("appContext" to null, "overlayHost" to null, "window" to null, "passPosted" to false)) {
            IslandOverlay::class.java.getDeclaredField(name).apply { isAccessible = true }.set(IslandOverlay, value)
        }
        IslandOverlay.initialize(RuntimeEnvironment.getApplication())
    }

    @After
    fun tearDown() {
        IslandStateEngine.reset()
        IslandSettingsStore.setForTest(IslandSettings(enabled = false))
        pass()
        IslandSettingsStore.resetForTest()
    }

    /** Runs the posted pass, and waits out the scene's report that the body has come to rest. */
    private fun pass() {
        IslandOverlay.sync()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
    }

    private val windowUp: Boolean get() = IslandOverlay.debugLines().any { it.startsWith("window on ") }

    @Test
    fun theWindowThatWaitedForAPullGoesWithTheGlance() {
        IslandStateEngine.setGlance(IslandGlance("Sun 27 Dec", batteries = emptyList()).source(1L))
        pass()
        assertTrue("an unseen window waits for the pull", windowUp)
        assertFalse(IslandOverlay.status.showing)

        IslandStateEngine.setGlance(null)
        pass()
        assertFalse("nothing to draw and nothing to answer, yet a window is up", windowUp)
    }
}
