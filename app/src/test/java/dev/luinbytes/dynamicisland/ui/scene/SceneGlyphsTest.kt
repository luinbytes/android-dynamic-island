package dev.luinbytes.dynamicisland.ui.scene

import dev.luinbytes.dynamicisland.core.IslandGlyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every built-in glyph has a drawing of its own on the shared 24 unit grid. */
class SceneGlyphsTest {
    @Test
    fun everyGlyphHasADrawingOnTheSharedGrid() {
        for (glyph in IslandGlyph.entries) {
            val vector = SceneGlyphs.vector(glyph)
            assertEquals(glyph.name, vector.name)
            assertEquals(glyph.name, 24f, vector.viewportWidth, 0f)
            assertEquals(glyph.name, 24f, vector.viewportHeight, 0f)
            assertTrue("${glyph.name} draws something", vector.root.size > 0)
            // Kept by position: asking again gives the same drawing, never a neighbour's.
            assertSame(glyph.name, vector, SceneGlyphs.vector(glyph))
        }
        assertEquals(IslandGlyph.entries.size, IslandGlyph.entries.map { SceneGlyphs.vector(it) }.toSet().size)
    }
}
