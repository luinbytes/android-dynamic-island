package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPresentation
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSnapshot
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import dev.luinbytes.dynamicisland.geometry.IslandLayouts
import dev.luinbytes.dynamicisland.geometry.IslandSizing
import dev.luinbytes.dynamicisland.sources.media.SongPeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the song peek looks like: the music pill widened, the cover leading, the title over the artist. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class SongPeekSceneTest {
    private val cover = Cases.picture(0xFF7C3A8C.toInt(), 0xFFFFD166.toInt())
    private val song = IslandSamples.media().copy(
        icon = IslandIcon.Image(cover),
        artwork = cover,
        title = "Midnight City",
        subtitle = "M83",
    )

    private fun pill(content: IslandContent = song) = Cases.snapshot(IslandPresentation.COMPACT, listOf(content))

    private fun peek(content: IslandContent = song): IslandSnapshot =
        Cases.snapshot(IslandPresentation.ALERT, listOf(content), alert = SongPeek.alert("case:0", content))

    @Test
    fun thePillWidensToNameTheTrackAndNothingDropsBelowTheCamera() {
        for (display in DevicePresets.all) {
            val pillLayout = IslandLayouts.target(pill(), display, IslandSettings())
            val layout = IslandLayouts.target(peek(), display, IslandSettings())
            if (!layout.visible) continue
            val stage = resolveStage(peek(), layout, locked = false)!!
            val where = display.name
            assertTrue(where, stage.isWing)
            assertTrue(where, layout.body.isEmpty)
            assertEquals(where, "Midnight City", stage.plan?.title)
            assertEquals(where, "M83", stage.plan?.text)
            // The cover the pill showed stays at its head, and nothing on it can be pressed.
            assertSame(where, cover, (stage.plan?.icon as? IslandIcon.Image)?.bitmap)
            assertTrue(where, stage.content.actions.isEmpty())
            // More room for the words than the bars had. Under a wide notch the row hangs below it, as wide as the notch.
            assertTrue(where, layout.trailing.width > pillLayout.trailing.width)
            // Read out as the song and who it is by.
            assertEquals(where, "Midnight City, M83", stageLabel(stage))
        }
    }

    @Test
    fun onThePixelThePeekKeepsThePillsHeightAndItsCameraInTheMiddle() {
        val display = DevicePresets.pixel9ProXl
        val pillLayout = IslandLayouts.target(pill(), display, IslandSettings())
        val layout = IslandLayouts.target(peek(), display, IslandSettings())
        assertEquals(pillLayout.pill.height, layout.pill.height, 0.5f)
        assertTrue(layout.pill.width > pillLayout.pill.width)
        assertEquals(layout.sensor!!.centerX, layout.pill.centerX, 1f)
        // The two lines stand beside the camera, each as tall as it needs.
        val lines = (IslandSizing.PEEK_TITLE_LINE_SP + IslandSizing.PEEK_TEXT_LINE_SP) * display.density
        assertTrue(layout.trailing.height >= lines)
    }

    @Test
    fun aLongTitleIsCutShortAndTheArtistLeftOutWhenItRepeatsTheTitle() {
        val display = DevicePresets.pixel9ProXl
        val long = song.copy(title = "A Very Long Song Title That Will Not Fit On One Line", subtitle = "a very long song title that will not fit on one line")
        val layout = IslandLayouts.target(peek(long), display, IslandSettings())
        val stage = resolveStage(peek(long), layout, locked = false)!!
        assertNull(stage.plan?.text)
        assertTrue(layout.trailing.width <= (IslandSizing.MAX_PEEK_TEXT_DP + 0.5f) * display.density)
    }

    @Test
    fun withoutACoverThePeekLeadsWithWhatThePillLeadsWith() {
        val plain = IslandSamples.media().copy(title = "Midnight City", subtitle = "M83")
        val layout = IslandLayouts.target(peek(plain), DevicePresets.pixel9ProXl, IslandSettings())
        val stage = resolveStage(peek(plain), layout, locked = false)
        assertNotNull(stage)
        assertEquals(plain.icon, stage!!.plan?.icon)
    }
}
