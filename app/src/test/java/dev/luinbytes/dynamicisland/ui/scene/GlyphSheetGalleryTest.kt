package dev.luinbytes.dynamicisland.ui.scene

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.luinbytes.dynamicisland.core.IslandGlyph
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws every built-in glyph on one sheet, large and at the sizes the Island uses, for looking
 * at rather than asserting on. Off by default; run with `-Pisland.gallery` and open
 * `build/island-glyphs/glyphs.png`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = WINDOW_QUALIFIERS, application = Application::class)
class GlyphSheetGalleryTest {
    private val compose = sceneRule()

    @get:Rule
    val chain: RuleChain = compose.registered()

    @Test
    fun renderGlyphSheet() {
        assumeTrue("Pass -Pisland.gallery to render the glyph sheet", System.getProperty("island.gallery") == "true")
        val out = File("build/island-glyphs")
        out.mkdirs()
        val perRow = 10
        val rows = IslandGlyph.entries.chunked(perRow)
        compose.setContent {
            Column(Modifier.background(Color.Black).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (row in rows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        for (glyph in row) GlyphImage(glyph, Color.White, 96.dp)
                    }
                    // The sizes in use: a wing or pill icon, a round button, a small label mark.
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        for (glyph in row) {
                            Row(Modifier.size(96.dp, 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                GlyphImage(glyph, Color.White, 20.dp)
                                Box(Modifier.size(36.dp).background(Color(0xFF2C2C2E), CircleShape), contentAlignment = Alignment.Center) {
                                    GlyphImage(glyph, Color.White, 18.dp)
                                }
                                GlyphImage(glyph, Color(0xFF8E8E93), 14.dp)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val width = 32 + perRow * 96 + (perRow - 1) * 16
        val height = 32 + rows.size * (96 + 12 + 40) + (rows.size - 1) * 12
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PixelCopy.request(compose.activity.window, Rect(0, 0, width, height), bitmap, { }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        File(out, "glyphs.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
