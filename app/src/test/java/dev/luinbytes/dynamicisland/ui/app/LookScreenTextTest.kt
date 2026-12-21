package dev.luinbytes.dynamicisland.ui.app

import dev.luinbytes.dynamicisland.core.FullscreenMode
import dev.luinbytes.dynamicisland.core.IslandMotion
import dev.luinbytes.dynamicisland.core.LandscapeMode
import dev.luinbytes.dynamicisland.geometry.DevicePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words under "In fullscreen apps" on the Look tab. */
class LookScreenTextTest {
    @Test
    fun importantOnlySaysWhatItKeepsAndWhatWaits() {
        val text = fullscreenDescription(FullscreenMode.IMPORTANT, sideways = false)
        assertTrue(text.startsWith("Important only keeps calls, finished timers and directions."))
        assertTrue(text.contains("Music, downloads, charging and ordinary pop ups wait"))
    }

    @Test
    fun aPhoneThatHidesInLandscapeIsToldThatComesFirst() {
        val note = "In landscape is set to Hide and still hides everything"
        assertTrue(fullscreenDescription(FullscreenMode.IMPORTANT, sideways = true).contains(note))
        assertTrue(fullscreenDescription(FullscreenMode.SHOW, sideways = true).contains(note))
        // Hide already hides everything, and a tablet or a phone with the switch off has no such rule.
        assertFalse(fullscreenDescription(FullscreenMode.HIDE, sideways = true).contains(note))
        for (mode in FullscreenMode.entries) assertFalse(fullscreenDescription(mode, sideways = false).contains(note))
    }

    @Test
    fun everyModeHasItsOwnWordsWithoutDashes() {
        val texts = FullscreenMode.entries.flatMap { mode -> listOf(true, false).map { fullscreenDescription(mode, it) } }
        assertEquals(FullscreenMode.entries.size, texts.map { it.substringBefore('.') }.toSet().size)
        for (text in texts) {
            assertFalse(text, text.contains(" - ") || text.contains('–') || text.contains('—'))
            assertTrue(text, text.endsWith("."))
        }
    }

    @Test
    fun everyLandscapeChoiceSaysWhatItDoesOnThisPhone() {
        val hide = landscapeDescription(LandscapeMode.HIDE, phone = true, slimFits = true)
        val full = landscapeDescription(LandscapeMode.FULL, phone = true, slimFits = true)
        val slim = landscapeDescription(LandscapeMode.SLIM, phone = true, slimFits = true)
        val noHole = landscapeDescription(LandscapeMode.SLIM, phone = true, slimFits = false)
        assertEquals(4, setOf(hide, full, slim, noHole).size)
        assertTrue(hide.startsWith("Nothing shows"))
        assertTrue(slim.contains("Tap it to open the app"))
        assertTrue(slim.contains("No text, cards or bubbles"))
        // A phone that Slim cannot serve is told so, not left wondering why nothing shows.
        assertTrue(noHole.contains("needs a punch hole camera"))
        assertTrue(noHole.contains("nothing shows"))
        for (text in listOf(hide, full, slim, noHole)) {
            assertFalse(text, text.contains(" - ") || text.contains('–') || text.contains('—'))
            assertTrue(text, text.endsWith("."))
        }
    }

    @Test
    fun aLargeScreenIsToldTheLandscapeChoiceIsNotForIt() {
        val texts = LandscapeMode.entries.flatMap { mode -> listOf(true, false).map { landscapeDescription(mode, phone = false, slimFits = it) } }
        assertEquals(setOf("Only for phones turned sideways. On a screen this large the Island stays."), texts.toSet())
    }

    @Test
    fun thePreviewTurnsAnUprightPhoneAndLeavesATurnedOneAlone() {
        val upright = DevicePresets.pixel9ProXl
        val turned = sideways(upright)
        assertTrue(turned.isLandscape)
        assertEquals(upright.heightPx, turned.widthPx)
        assertEquals(turned, sideways(turned))
        val reversed = DevicePresets.landscapeReversed(upright)
        assertEquals(reversed, sideways(reversed))
    }


    @Test
    fun aPositionSliderSaysWhichWayAndNeverAUnitOrASign() {
        assertEquals("12 right", moved(12, "right", "left"))
        assertEquals("8 left", moved(-8, "right", "left"))
        assertEquals("3 down", moved(3, "down", "up"))
        assertEquals("1 up", moved(-1, "down", "up"))
        assertEquals("0", moved(0, "right", "left"))
        for (value in -40..40) {
            val said = moved(value, "right", "left")
            assertFalse(said, said.contains('+') || said.contains('-') || said.contains("dp"))
        }
    }

    @Test
    fun everyMotionLevelSaysWhatItDoesWithoutDashes() {
        val texts = IslandMotion.entries.map(::motionDescription)
        assertEquals(IslandMotion.entries.size, texts.toSet().size)
        for (text in texts) {
            assertFalse(text, text.contains(" - ") || text.contains('–') || text.contains('—'))
            assertTrue(text, text.endsWith("."))
        }
        val still = motionDescription(IslandMotion.STILL)
        assertTrue("Still says why anyone would want it", still.startsWith("Saves battery."))
        assertTrue("and where the seconds went", still.contains("Open a card to see the seconds"))
    }
}
