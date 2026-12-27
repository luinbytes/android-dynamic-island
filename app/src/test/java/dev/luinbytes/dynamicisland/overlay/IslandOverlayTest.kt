package dev.luinbytes.dynamicisland.overlay

import android.app.Application
import android.graphics.Rect
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlance
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLayer
import dev.luinbytes.dynamicisland.core.IslandLog
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.geometry.DisplayProbe
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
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

    // region Android's own shade, seen by the accessibility service

    private val display get() = DisplayProbe.read(RuntimeEnvironment.getApplication())

    private fun window(type: Int, height: Int, title: String? = null): AccessibilityWindowInfo {
        val info = AccessibilityWindowInfo.obtain()
        shadowOf(info).run {
            setType(type)
            setBoundsInScreen(Rect(0, 0, display.widthPx, height))
            setTitle(title)
        }
        return info
    }

    private val overApp get() = listOf(
        window(AccessibilityWindowInfo.TYPE_SYSTEM, 80),
        window(AccessibilityWindowInfo.TYPE_APPLICATION, display.heightPx, title = "An app"),
    )
    private val overShade get() = listOf(window(AccessibilityWindowInfo.TYPE_SYSTEM, display.heightPx))

    private fun IslandAccessibilityService.see(windows: List<AccessibilityWindowInfo>) {
        shadowOf(this).setWindows(windows)
        onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED))
        pass()
    }

    private fun onSystemLayer(test: (IslandAccessibilityService) -> Unit) {
        IslandSettingsStore.setForTest(IslandSettings(enabled = true, showIdlePill = true, layer = IslandLayer.ACCESSIBILITY))
        val service = Robolectric.buildService(IslandAccessibilityService::class.java).create().get()
        IslandOverlay.onAccessibilityService(service)
        try {
            service.see(overApp)
            assertTrue(IslandOverlay.status.showing)
            test(service)
        } finally {
            IslandOverlay.onAccessibilityService(null)
        }
    }

    @Test
    fun thePillGoesUnderAndroidsShadeAndComesBack() = onSystemLayer { service ->
        service.see(overShade)
        assertFalse(IslandOverlay.status.showing)
        assertEquals(IslandOverlay.SHADE_OPEN, IslandOverlay.status.reason)
        assertFalse(windowUp)

        service.see(overApp)
        assertTrue(IslandOverlay.status.showing)
        assertEquals("Showing", IslandOverlay.status.reason)
    }

    @Test
    fun onlyAnUrgentPopUpShowsOverTheShade() = onSystemLayer { service ->
        service.see(overShade)
        assertFalse(IslandStateEngine.postAlert(alert("message", urgent = false)))
        assertTrue(IslandStateEngine.postAlert(alert("call", urgent = true)))
        pass()
        assertTrue(IslandOverlay.status.showing)
    }

    @Test
    fun aLostServiceBringsThePillBackOnTheStandardLayer() = onSystemLayer { service ->
        service.see(overShade)
        IslandOverlay.onAccessibilityService(null)
        pass()
        assertTrue(IslandOverlay.status.showing)
        assertEquals(0, IslandStateEngine.priorityFloor)
    }

    @Test
    fun onTheStandardLayerTheWindowsAreNotLookedAt() = onSystemLayer { service ->
        IslandSettingsStore.setForTest(IslandSettings(enabled = true, showIdlePill = true, layer = IslandLayer.OVERLAY))
        service.see(overShade)
        assertTrue(IslandOverlay.status.showing)
    }

    @Test
    fun theLogSaysWhatShapeTheWindowsHaveAndNotWhoseTheyAre() = onSystemLayer { service ->
        service.see(overShade)
        val lines = IslandLog.lines().filter { "[shade]" in it }
        assertTrue(lines.toString(), lines.any { "open=true" in it })
        assertFalse(lines.toString(), lines.any { "An app" in it })
    }

    private fun content(title: String) = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.BELL),
        accent = IslandPalette.WHITE,
        title = title,
    )

    private fun alert(id: String, urgent: Boolean) =
        IslandAlert(id = id, content = content(id), durationMillis = 60_000L, urgent = urgent)

    // endregion
}
