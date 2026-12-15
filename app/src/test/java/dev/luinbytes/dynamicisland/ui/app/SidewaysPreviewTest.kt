package dev.luinbytes.dynamicisland.ui.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.DisplaySpec
import dev.luinbytes.dynamicisland.ui.scene.IslandSamples
import dev.luinbytes.dynamicisland.ui.scene.SampleState
import dev.luinbytes.dynamicisland.ui.scene.WINDOW_QUALIFIERS
import dev.luinbytes.dynamicisland.ui.scene.registered
import dev.luinbytes.dynamicisland.ui.scene.sceneRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The small picture of the slim capsule under "In landscape" on the Look tab. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class SidewaysPreviewTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    private val slim = IslandSettings(landscapeMode = LandscapeMode.SLIM)
    private val label = "Preview of the slim Island beside the camera, with this phone turned sideways."

    private var shown by mutableStateOf<DisplaySpec?>(null)
    private var started = false

    private fun show(display: DisplaySpec) {
        shown = display
        if (!started) {
            started = true
            compose.mainClock.autoAdvance = false
            compose.setContent {
                val display = shown ?: return@setContent
                Box(Modifier.width(360.dp).background(Color.Black).padding(20.dp)) {
                    key(display) { SidewaysPreview(display, IslandSamples.snapshot(SampleState.COMPACT_TIMER), slim) }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2_400L)
    }

    @Test
    fun itShowsTheWholeShortEdgeForACameraOnEitherSide() {
        for (display in listOf(sideways(DevicePresets.pixel9ProXl), DevicePresets.landscapeReversed(DevicePresets.compactPhone))) {
            show(display)
            val bounds = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            // 240 dp wide at most, and as tall as the short edge is at that scale: 1.1 of the edge fits across.
            assertEquals(display.name, 240f, bounds.width, 1f)
            assertEquals(display.name, 240f / 1.1f, bounds.height, 2f)
        }
    }

    /** Written for looking at, with the rest of the gallery: `-Pisland.gallery`. */
    @Test
    fun renderForTheGallery() {
        org.junit.Assume.assumeTrue(System.getProperty("island.gallery") == "true")
        val out = File((System.getProperty("island.gallery.dir") ?: "build/island-gallery") + "-app").apply { mkdirs() }
        for ((name, display) in listOf(
            "pixel9ProXl" to sideways(DevicePresets.pixel9ProXl),
            "compactPhone" to sideways(DevicePresets.compactPhone),
            "centerHole-camera-right" to DevicePresets.landscapeReversed(DevicePresets.centerHole),
        )) {
            show(display)
            val bitmap = Bitmap.createBitmap(360, 280, Bitmap.Config.ARGB_8888)
            PixelCopy.request(compose.activity.window, Rect(0, 0, 360, 280), bitmap, { }, Handler(Looper.getMainLooper()))
            shadowOf(Looper.getMainLooper()).idle()
            File(out, "sideways-preview--$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        assertTrue(out.listFiles().orEmpty().isNotEmpty())
    }
}
