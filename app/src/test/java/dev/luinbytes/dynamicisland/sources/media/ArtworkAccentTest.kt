package dev.luinbytes.dynamicisland.sources.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkAccentTest {
    private fun red(c: Int) = c shr 16 and 0xFF
    private fun green(c: Int) = c shr 8 and 0xFF
    private fun blue(c: Int) = c and 0xFF

    @Test
    fun greyDarkAndTransparentArtworkHasNoAccent() {
        assertNull(ArtworkAccent.pick(IntArray(64) { 0xFF808080.toInt() }))
        assertNull(ArtworkAccent.pick(IntArray(64) { 0xFF000000.toInt() }))
        assertNull(ArtworkAccent.pick(IntArray(64) { 0xFFFFFFFF.toInt() }))
        assertNull(ArtworkAccent.pick(IntArray(64) { 0x00FF0000 }))
        assertNull(ArtworkAccent.pick(IntArray(0)))
    }

    @Test
    fun dominantHueWinsOverAMinority() {
        val pixels = IntArray(100) { if (it < 70) 0xFF1E50D8.toInt() else 0xFFD8301E.toInt() }
        val accent = ArtworkAccent.pick(pixels)!!
        assertTrue(blue(accent) > red(accent) && blue(accent) > green(accent))
    }

    @Test
    fun vividColourBeatsALargerMuddyArea() {
        val pixels = IntArray(100) { if (it < 70) 0xFF5A4A40.toInt() else 0xFF10C040.toInt() }
        val accent = ArtworkAccent.pick(pixels)!!
        assertTrue(green(accent) > red(accent) && green(accent) > blue(accent))
    }

    @Test
    fun darkColoursAreLiftedToStayReadableOnBlack() {
        val accent = ArtworkAccent.pick(IntArray(64) { 0xFF400808.toInt() })
        assertNotNull(accent)
        assertEquals(0xFF, accent!! ushr 24)
        assertTrue(maxOf(red(accent), green(accent), blue(accent)) >= 220)
        assertTrue(red(accent) > green(accent) && red(accent) > blue(accent))
    }

    @Test
    fun pureColoursAreSoftenedRatherThanNeon() {
        val accent = ArtworkAccent.pick(IntArray(64) { 0xFF0000FF.toInt() })!!
        // Fully saturated blue is hard to read on black; some white is mixed in.
        assertTrue(red(accent) > 20 && green(accent) > 20)
    }

    @Test
    fun aFewStrayColouredPixelsOnGreyAreIgnored() {
        val pixels = IntArray(576) { 0xFF909090.toInt() }
        pixels[10] = 0xFFFF0000.toInt()
        assertNull(ArtworkAccent.pick(pixels))
    }

    @Test
    fun redsOnBothSidesOfTheHueWheelAverageToRed() {
        val pixels = IntArray(64) { if (it % 2 == 0) 0xFFE01030.toInt() else 0xFFE02810.toInt() }
        val accent = ArtworkAccent.pick(pixels)!!
        assertTrue(red(accent) > green(accent) + 60 && red(accent) > blue(accent) + 60)
    }
}
